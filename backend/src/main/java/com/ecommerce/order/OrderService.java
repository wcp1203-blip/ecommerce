package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.cart.CartCheckout;
import com.ecommerce.cart.CartCheckout.CheckoutLine;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.invoice.Invoice;
import com.ecommerce.invoice.InvoiceRepository;
import com.ecommerce.invoice.Invoices;
import com.ecommerce.product.ProductStock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 訂單的規則：建立（#17、#20）、查詢與取消（#68）、逾時取消（#21）。
 *
 * <p>
 * 狀態只會這樣變：PENDING_PAYMENT → PAID（付款通知，{@link OrderPaymentsImpl}）或 → CANCELLED（會員取消、逾時）。
 * 改狀態前一定先確認現在的狀態，而且鎖住訂單或把條件寫進 UPDATE，避免付款和取消同時發生時兩個都成功。
 */
@Service
@EnableConfigurationProperties(OrderProperties.class)
class OrderService {

	private static final Logger log = LoggerFactory.getLogger(OrderService.class);

	private final OrderRepository orders;

	private final ShipmentRepository shipments;

	private final CartCheckout cart;

	private final ProductStock stock;

	private final OrderProperties properties;

	private final Invoices invoices;

	private final InvoiceRepository invoiceRepository;

	private final AuditLogger audit;

	OrderService(OrderRepository orders, ShipmentRepository shipments, CartCheckout cart, ProductStock stock,
			OrderProperties properties, Invoices invoices, InvoiceRepository invoiceRepository, AuditLogger audit) {
		this.orders = orders;
		this.shipments = shipments;
		this.cart = cart;
		this.stock = stock;
		this.properties = properties;
		this.invoices = invoices;
		this.invoiceRepository = invoiceRepository;
		this.audit = audit;
	}

	/**
	 * 從購物車建立訂單。全部在同一個 transaction：任何一步失敗（例如某個品項扣庫存失敗），
	 * 前面已經扣掉的庫存、已經存的訂單全部復原（rollback），不會只扣了一半。
	 */
	@Transactional
	OrderResponse create(long userId, CreateOrderRequest request) {
		// 1. 鎖住購物車再讀：同一個人連按兩次下單，第二次會等第一次做完，看到空的購物車
		List<CheckoutLine> lines = cart.lockForCheckout(userId);
		if (lines.isEmpty()) {
			throw new ApiException(ErrorCode.CART_EMPTY, "購物車是空的");
		}

		// 待付款訂單上限（#137）。購物車鎖住了，同一個人同時送出的下單請求會排隊，不會兩個都通過這個檢查
		long pending = orders.countByUserIdAndStatus(userId, OrderStatus.PENDING_PAYMENT);
		if (pending >= properties.maxPendingPerUser()) {
			throw new ApiException(ErrorCode.TOO_MANY_PENDING_ORDERS,
					"你有 " + pending + " 筆訂單還沒付款，請先付款或取消後再下單")
				.with("limit", properties.maxPendingPerUser());
		}

		// 2. 先檢查一次：已下架、停用、庫存不夠的品項一次全部列出來，前端可以一起提示
		List<Map<String, Object>> shortages = new ArrayList<>();
		for (CheckoutLine line : lines) {
			int available = line.purchasable() ? line.stock() : 0;
			if (line.quantity() > available) {
				shortages.add(Map.of("variantId", line.variantId(), "available", available));
			}
		}
		if (!shortages.isEmpty()) {
			throw outOfStock(shortages);
		}

		// 3. 用資料庫的價格算金額（不信任前端）
		int subtotal = lines.stream().mapToInt(line -> line.unitPrice() * line.quantity()).sum();
		if (subtotal > properties.maxSubtotal()) {
			throw new ApiException(ErrorCode.ORDER_TOO_LARGE,
					"超商取貨的商品金額上限是 " + properties.maxSubtotal() + " 元，請分成多筆訂單")
				.with("limit", properties.maxSubtotal());
		}
		int shippingFee = properties.shippingFeeFor(subtotal);
		if (request.expectedTotal() != null && request.expectedTotal() != subtotal + shippingFee) {
			throw new ApiException(ErrorCode.TOTAL_CHANGED, "價格或運費有變動，請重新確認訂單金額")
				.with("total", subtotal + shippingFee);
		}

		// 4. 扣庫存。依規格 id 順序扣：兩張訂單同時扣同樣幾個規格時，鎖的順序一樣，不會互相等對方（死結 deadlock）
		List<CheckoutLine> byVariant = lines.stream().sorted(Comparator.comparingLong(CheckoutLine::variantId)).toList();
		for (CheckoutLine line : byVariant) {
			if (!stock.decrease(line.variantId(), line.quantity())) {
				// 第 2 步檢查完到這裡之間被別人買走了。丟出例外 → 整個 transaction rollback，前面扣的也復原
				throw outOfStock(List.of(Map.of("variantId", line.variantId(), "available",
						stock.available(line.variantId()))));
			}
		}

		// 5. 存訂單、品項（cascade 一起存）、物流資料，然後清空購物車
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		CreateOrderRequest.Recipient recipient = request.recipient();
		Order order = new Order(OrderNumbers.next(), userId, shippingFee, recipient.name(), recipient.phone(),
				recipient.email(), now.plus(properties.paymentTimeout()));
		for (CheckoutLine line : lines) {
			order.addItem(line.variantId(), line.productName(), line.variantName(), line.sku(), line.unitPrice(),
					line.quantity());
		}
		orders.save(order);
		CreateOrderRequest.Store store = request.shipping().store();
		Shipment shipment = shipments
			.save(new Shipment(order.getId(), request.shipping().method(), store.id(), store.name(), store.address()));
		Invoice invoice = invoices.createPending(order.getId(), order.getOrderNo(), request.invoiceOrDefault());
		cart.clear(userId);
		return OrderResponse.from(order, shipment, invoice);
	}

	@Transactional(readOnly = true)
	Page<OrderSummaryResponse> list(long userId, int page, int size) {
		return orders.findSummaries(userId, PageRequest.of(page, size));
	}

	@Transactional(readOnly = true)
	OrderResponse get(long userId, String orderNo) {
		Order order = orders.findByOrderNoAndUserId(orderNo, userId).orElseThrow(OrderService::notFound);
		return toResponse(order);
	}

	/** 會員取消自己還沒付款的訂單，回補庫存 */
	@Transactional
	OrderResponse cancel(long userId, String orderNo) {
		Order order = orders.lockByOrderNoAndUserId(orderNo, userId).orElseThrow(OrderService::notFound);
		if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "只有待付款的訂單可以取消");
		}
		cancelAndRestock(order, userId, "ORDER_CANCELLED_BY_CUSTOMER");
		return toResponse(order);
	}

	/**
	 * 取消一張逾時的訂單（#21，排程呼叫）。每張訂單自己一個 transaction：一張失敗不影響其他張。
	 *
	 * @return true = 取消了；false = 已經不是待付款（剛好付款了或被會員取消）或還沒逾時
	 */
	@Transactional
	boolean cancelIfOverdue(long orderId, Instant before) {
		Order order = orders.lockById(orderId).orElse(null);
		if (order == null || order.getStatus() != OrderStatus.PENDING_PAYMENT || !order.getExpiresAt().isBefore(before)) {
			return false;
		}
		cancelAndRestock(order, AuditLogger.SYSTEM, "ORDER_EXPIRED");
		log.info("逾時未付款，自動取消訂單 {}", order.getOrderNo());
		return true;
	}

	/** 到期超過寬限時間的待付款訂單 id，一次最多 limit 筆 */
	@Transactional(readOnly = true)
	List<Long> findOverdue(Instant before, int limit) {
		return orders.findOverdueIds(before, PageRequest.of(0, limit));
	}

	/**
	 * 呼叫前要先鎖住訂單、確認是 PENDING_PAYMENT。後台取消（#27）也用這個。
	 *
	 * @param actorId 誰取消的（稽核紀錄用）；系統自動取消傳 {@link AuditLogger#SYSTEM}
	 */
	void cancelAndRestock(Order order, Long actorId, String action) {
		audit.record(actorId, action, "ORDER", order.getOrderNo(), Map.of("status", order.getStatus()),
				Map.of("status", OrderStatus.CANCELLED));
		order.cancel(Instant.now().truncatedTo(ChronoUnit.MICROS));
		order.getItems()
			.stream()
			.filter(item -> item.getVariantId() != null) // 規格已被刪除就不用補
			.sorted(Comparator.comparingLong(OrderItem::getVariantId))
			.forEach(item -> stock.increase(item.getVariantId(), item.getQuantity()));
	}

	OrderResponse toResponse(Order order) {
		Shipment shipment = shipments.findFirstByOrderIdOrderByIdAsc(order.getId())
			.orElseThrow(() -> new IllegalStateException("訂單 " + order.getOrderNo() + " 沒有物流資料"));
		return OrderResponse.from(order, shipment, invoiceRepository.findByOrderId(order.getId()).orElse(null));
	}

	private static ApiException outOfStock(List<Map<String, Object>> items) {
		return new ApiException(ErrorCode.OUT_OF_STOCK, "有商品庫存不足，請調整購物車").with("items", items);
	}

	private static ApiException notFound() {
		return new ApiException(ErrorCode.NOT_FOUND, "找不到這張訂單");
	}

}
