package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.product.ProductStock;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 退貨（#28）和退款完成（#30）。
 *
 * <p>
 * 授權：客人只能對自己的訂單申請、查詢（別人的訂單回 404）；審核限 ADMIN（/admin/** 由 SecurityConfig 檢查）。
 */
@Service
class ReturnService implements OrderRefunds {

	/** 這些狀態的訂單可以申請退貨（已付款以後）。待付款的直接取消就好 */
	private static final Set<OrderStatus> RETURNABLE = EnumSet.of(OrderStatus.PAID, OrderStatus.SHIPPED,
			OrderStatus.COMPLETED);

	/** 這些狀態的退貨算「進行中或已完成」，有的話不能再申請 */
	private static final Set<ReturnStatus> ACTIVE = EnumSet.of(ReturnStatus.REQUESTED, ReturnStatus.APPROVED,
			ReturnStatus.REFUNDED);

	private final ReturnRequestRepository returns;

	private final OrderRepository orders;

	private final ProductStock stock;

	private final AuditLogger audit;

	ReturnService(ReturnRequestRepository returns, OrderRepository orders, ProductStock stock, AuditLogger audit) {
		this.returns = returns;
		this.orders = orders;
		this.stock = stock;
		this.audit = audit;
	}

	// ───────────── 客人 ─────────────

	@Transactional
	ReturnResponse request(long userId, String orderNo, String reason) {
		// 鎖住訂單：同一張訂單同時送出兩次申請時，第二次會等第一次做完，然後看到已經有申請
		Order order = orders.lockByOrderNoAndUserId(orderNo, userId).orElseThrow(ReturnService::orderNotFound);
		if (!RETURNABLE.contains(order.getStatus())) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "只有已付款的訂單可以申請退貨，待付款的訂單請直接取消");
		}
		if (returns.existsByOrderIdAndStatusIn(order.getId(), ACTIVE)) {
			throw new ApiException(ErrorCode.RETURN_ALREADY_REQUESTED, "這張訂單已經申請過退貨");
		}
		ReturnRequest created = returns.save(new ReturnRequest(order.getId(), userId, reason.strip()));
		audit.record(userId, "RETURN_REQUESTED", "RETURN", created.getId(), null,
				Map.of("orderNo", orderNo, "status", created.getStatus()));
		return ReturnResponse.forCustomer(created, orderNo);
	}

	@Transactional(readOnly = true)
	List<ReturnResponse> listForOrder(long userId, String orderNo) {
		Order order = orders.findByOrderNoAndUserId(orderNo, userId).orElseThrow(ReturnService::orderNotFound);
		return returns.findByOrderIdOrderByIdDesc(order.getId())
			.stream()
			.map(r -> ReturnResponse.forCustomer(r, orderNo))
			.toList();
	}

	// ───────────── 後台 ─────────────

	@Transactional(readOnly = true)
	Page<ReturnResponse> adminList(ReturnStatus status, int page, int size) {
		Set<ReturnStatus> statuses = status == null ? EnumSet.allOf(ReturnStatus.class) : EnumSet.of(status);
		return returns.findByStatusInOrderByCreatedAtAscIdAsc(statuses, PageRequest.of(page, size))
			.map(r -> ReturnResponse.forAdmin(r, orders.findOrderNo(r.getOrderId()).orElseThrow()));
	}

	/** 核准或駁回。只有 REQUESTED 可以審核 */
	@Transactional
	ReturnResponse review(long adminId, long returnId, boolean approve, String note) {
		ReturnRequest request = returns.lockById(returnId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "找不到這筆退貨申請"));
		if (request.getStatus() != ReturnStatus.REQUESTED) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "這筆退貨已經審核過了（" + request.getStatus() + "）");
		}
		ReturnStatus before = request.getStatus();
		request.review(adminId, approve, note, now());
		audit.record(adminId, approve ? "RETURN_APPROVED" : "RETURN_REJECTED", "RETURN", returnId,
				Map.of("status", before), note == null ? Map.of("status", request.getStatus())
						: Map.of("status", request.getStatus(), "note", note));
		return ReturnResponse.forAdmin(request, orders.findOrderNo(request.getOrderId()).orElseThrow());
	}

	// ───────────── 給張的退款（#30） ─────────────

	@Override
	@Transactional(readOnly = true)
	public Optional<RefundableReturn> findForRefund(long returnId) {
		return returns.findById(returnId).flatMap(r -> orders.findById(r.getOrderId())
			.map(o -> new RefundableReturn(r.getId(), o.getId(), o.getOrderNo(), r.getStatus(), o.getTotal())));
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public RefundResult markRefunded(long returnId, Instant refundedAt) {
		ReturnRequest request = returns.lockById(returnId).orElse(null);
		if (request == null) {
			return RefundResult.NOT_REFUNDABLE;
		}
		if (request.getStatus() == ReturnStatus.REFUNDED) {
			return RefundResult.ALREADY_REFUNDED; // 重複呼叫：什麼都不改，不會回補兩次
		}
		if (request.getStatus() != ReturnStatus.APPROVED) {
			return RefundResult.NOT_REFUNDABLE;
		}
		Order order = orders.lockById(request.getOrderId()).orElseThrow();
		OrderStatus before = order.getStatus();
		request.markRefunded(refundedAt.truncatedTo(ChronoUnit.MICROS));
		order.changeStatus(OrderStatus.REFUNDED);
		order.getItems()
			.stream()
			.filter(item -> item.getVariantId() != null)
			.sorted(Comparator.comparingLong(OrderItem::getVariantId))
			.forEach(item -> stock.increase(item.getVariantId(), item.getQuantity()));
		audit.record(AuditLogger.SYSTEM, "ORDER_REFUNDED", "ORDER", order.getOrderNo(), Map.of("status", before),
				Map.of("status", OrderStatus.REFUNDED, "returnId", returnId));
		return RefundResult.REFUNDED;
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	private static ApiException orderNotFound() {
		return new ApiException(ErrorCode.NOT_FOUND, "找不到這張訂單");
	}

}
