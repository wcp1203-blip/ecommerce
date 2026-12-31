package com.ecommerce.payment;

import java.time.Instant;

/** 需要人工退款的付款（#22），對應 openapi.yaml 的 PaymentNeedingRefund。 */
record PaymentNeedingRefund(String orderNo, String merchantTradeNo, String tradeNo, int amount, Instant paidAt,
		RefundReason reason) {
}
