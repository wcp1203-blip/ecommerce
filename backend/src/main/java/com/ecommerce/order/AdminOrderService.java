package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Map;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 後台訂單：查詢、手動改狀態（#27）。只有 ADMIN 能呼叫（SecurityConfig 的 /admin/**） */
@Service
class AdminOrderService {

	/** 沒給時間範圍時用：比任何訂單都早、都晚 */
	private static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");

	private static final Instant LATEST = Instant.parse("9999-01-01T00:00:00Z");

	private final OrderRepository orders;

	private final ShipmentRepository shipments;

	private final OrderService orderService;

	private final AuditLogger audit;

	AdminOrderService(OrderRepository orders, ShipmentRepository shipments, OrderService orderService,
			AuditLogger audit) {
		this.orders = orders;
		this.shipments = shipments;
		this.orderService = orderService;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	Page<AdminOrderSummaryResponse> list(String q, OrderStatus status, Instant from, Instant to, int page, int size) {
		return orders.findAdminSummaries(likePattern(q), status == null ? EnumSet.allOf(OrderStatus.class)
				: EnumSet.of(status), from == null ? EARLIEST : from, to == null ? LATEST : to,
				PageRequest.of(page, size));
	}

	@Transactional(readOnly = true)
	AdminOrderResponse get(String orderNo) {
		return toResponse(orders.findByOrderNo(orderNo).orElseThrow(AdminOrderService::notFound));
	}

	/**
	 * 手動改狀態。只允許 openapi.yaml 列的轉換：
	 * <ul>
	 * <li>PAID → SHIPPED：自行出貨（不透過綠界物流），物流狀態也改成 SHIPPED</li>
	 * <li>SHIPPED → COMPLETED</li>
	 * <li>PENDING_PAYMENT → CANCELLED：回補庫存</li>
	 * </ul>
	 * REFUNDED 只能由退款流程設定（#30）。
	 */
	@Transactional
	AdminOrderResponse changeStatus(long actorId, String orderNo, OrderStatus next) {
		// 鎖住訂單：同時有付款通知、自動取消時，等他們做完再判斷
		Order order = orders.lockByOrderNo(orderNo).orElseThrow(AdminOrderService::notFound);
		OrderStatus current = order.getStatus();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		if (current == OrderStatus.PAID && next == OrderStatus.SHIPPED) {
			order.changeStatus(OrderStatus.SHIPPED);
			shipments.findFirstByOrderIdOrderByIdAsc(order.getId()).orElseThrow().markShippedManually(now);
			audit.record(actorId, "ORDER_STATUS_CHANGED", "ORDER", orderNo, Map.of("status", current),
					Map.of("status", next));
		}
		else if (current == OrderStatus.SHIPPED && next == OrderStatus.COMPLETED) {
			order.changeStatus(OrderStatus.COMPLETED);
			audit.record(actorId, "ORDER_STATUS_CHANGED", "ORDER", orderNo, Map.of("status", current),
					Map.of("status", next));
		}
		else if (current == OrderStatus.PENDING_PAYMENT && next == OrderStatus.CANCELLED) {
			orderService.cancelAndRestock(order, actorId, "ORDER_CANCELLED_BY_ADMIN");
		}
		else {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "訂單狀態是 " + current + "，不能改成 " + next);
		}
		return toResponse(order);
	}

	private AdminOrderResponse toResponse(Order order) {
		Shipment shipment = shipments.findFirstByOrderIdOrderByIdAsc(order.getId()).orElseThrow();
		return AdminOrderResponse.from(orderService.toResponse(order), order, shipment,
				orders.findPayments(order.getId()));
	}

	/** 搜尋字串轉成 LIKE 條件：轉小寫，% 和 _ 前面加跳脫字元 !（不然會被當成萬用字元） */
	private static String likePattern(String q) {
		if (q == null || q.isBlank()) {
			return "%";
		}
		String escaped = q.strip().toLowerCase().replace("!", "!!").replace("%", "!%").replace("_", "!_");
		return "%" + escaped + "%";
	}

	private static ApiException notFound() {
		return new ApiException(ErrorCode.NOT_FOUND, "找不到這張訂單");
	}

}
