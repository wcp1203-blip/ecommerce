package com.ecommerce.payment;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface PaymentRepository extends JpaRepository<Payment, Long> {

	/**
	 * 處理付款通知時用：鎖住這筆付款（SELECT … FOR UPDATE）。
	 * 綠界同時重送兩次時，第二個會等第一個處理完，看到已經是 PAID 就不會再處理一次。
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<Payment> findByMerchantTradeNo(String merchantTradeNo);

	/**
	 * 收了錢但要退還的付款（#22）：訂單已取消，或同一張訂單已經有更早的付款。退款後（REFUNDED）就不會再出現。
	 * 直接從付款和訂單的狀態算出來，不用另外存標記，不會有標記和實際狀態不一致的問題。
	 */
	@Query(value = """
			SELECT new com.ecommerce.payment.PaymentNeedingRefund(
			    o.orderNo, p.merchantTradeNo, p.tradeNo, p.amount, p.paidAt,
			    CASE WHEN o.status = com.ecommerce.order.OrderStatus.CANCELLED
			         THEN com.ecommerce.payment.RefundReason.ORDER_CANCELLED
			         ELSE com.ecommerce.payment.RefundReason.DUPLICATE_PAYMENT END)
			FROM Payment p JOIN CustomerOrder o ON o.id = p.orderId
			WHERE p.status = com.ecommerce.payment.Payment.Status.PAID
			  AND (o.status = com.ecommerce.order.OrderStatus.CANCELLED
			       OR EXISTS (SELECT 1 FROM Payment e
			                  WHERE e.orderId = p.orderId
			                    AND e.status IN (com.ecommerce.payment.Payment.Status.PAID,
			                                     com.ecommerce.payment.Payment.Status.REFUNDED)
			                    AND (e.paidAt < p.paidAt OR (e.paidAt = p.paidAt AND e.id < p.id))))
			ORDER BY p.paidAt, p.id
			""", countQuery = """
			SELECT COUNT(p)
			FROM Payment p JOIN CustomerOrder o ON o.id = p.orderId
			WHERE p.status = com.ecommerce.payment.Payment.Status.PAID
			  AND (o.status = com.ecommerce.order.OrderStatus.CANCELLED
			       OR EXISTS (SELECT 1 FROM Payment e
			                  WHERE e.orderId = p.orderId
			                    AND e.status IN (com.ecommerce.payment.Payment.Status.PAID,
			                                     com.ecommerce.payment.Payment.Status.REFUNDED)
			                    AND (e.paidAt < p.paidAt OR (e.paidAt = p.paidAt AND e.id < p.id))))
			""")
	Page<PaymentNeedingRefund> findNeedingRefund(Pageable pageable);

}
