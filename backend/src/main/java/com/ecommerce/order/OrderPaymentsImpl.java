package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.payment.OrderPayments;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 張的付款模組需要的訂單功能（{@link OrderPayments}，#69）。付款模組不直接讀寫 orders 資料表，都從這裡。
 */
@Component
class OrderPaymentsImpl implements OrderPayments {

	private final OrderRepository orders;

	private final AuditLogger audit;

	private final ApplicationEventPublisher events;

	OrderPaymentsImpl(OrderRepository orders, AuditLogger audit, ApplicationEventPublisher events) {
		this.orders = orders;
		this.audit = audit;
		this.events = events;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<PayableOrder> findForPayment(String orderNo, long userId) {
		return orders.findByOrderNoAndUserId(orderNo, userId)
			.map(order -> new PayableOrder(order.getId(), order.getOrderNo(), order.getStatus().name(),
					order.getTotal(), order.getExpiresAt(),
					order.getItems()
						.stream()
						.map(item -> item.getProductName() + " " + item.getVariantName() + " x" + item.getQuantity())
						.toList()));
	}

	/**
	 * {@code MANDATORY}：一定要在付款模組的 transaction 裡，付款紀錄和訂單狀態一起成功或一起失敗。
	 *
	 * <p>
	 * 逾時但還沒被排程取消的訂單（在寬限時間內）也會標成已付款：錢已經收到了，照常出貨比退款好。
	 */
	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public MarkPaidResult markPaid(long orderId, Instant paidAt) {
		if (orders.markPaid(orderId, paidAt, Instant.now().truncatedTo(ChronoUnit.MICROS)) == 1) {
			// 綠界通知觸發的，沒有操作者
			audit.record(AuditLogger.SYSTEM, "ORDER_PAID", "ORDER", orders.findOrderNo(orderId).orElseThrow(),
					Map.of("status", OrderStatus.PENDING_PAYMENT),
					Map.of("status", OrderStatus.PAID, "paidAt", paidAt.toString()));
			// 監聽者用 @TransactionalEventListener(AFTER_COMMIT)：付款的 transaction 真的成功了才會收到
			events.publishEvent(new OrderPaidEvent(orderId));
			return MarkPaidResult.MARKED;
		}
		return orders.findStatus(orderId).filter(status -> status == OrderStatus.PAID).isPresent()
				? MarkPaidResult.ALREADY_PAID : MarkPaidResult.NOT_PAYABLE;
	}

}
