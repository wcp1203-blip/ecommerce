package com.ecommerce.order;

import java.time.Instant;

import com.ecommerce.payment.Payment;

/** openapi.yaml 的 Payment（後台訂單詳細裡的一次付款嘗試） */
record PaymentInfo(String merchantTradeNo, String tradeNo, String paymentType, int amount, Payment.Status status,
		Instant paidAt, Instant createdAt) {
}
