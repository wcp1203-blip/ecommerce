package com.ecommerce.order;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 訂單和運費設定（application.properties 的 {@code app.orders.*}）。
 *
 * @param paymentTimeout 下單後多久內要付款，超過就不能付款（{@code expiresAt}）
 * @param cancelGrace 逾時後再等多久才自動取消（#21）。綠界付款頁可能在期限前打開、期限後才付完，
 * 等一下再取消，可以少一些「錢收到了訂單卻取消」要退款的情況
 * @param cancelInterval 自動取消排程多久跑一次
 * @param cancelJobEnabled 要不要跑自動取消排程（測試時關掉，改成直接呼叫）
 * @param maxPendingPerUser 每個帳號同時最多幾筆待付款訂單（#137）。下單就會扣庫存，不限制的話，
 * 有人可以一直下單不付款，把庫存全部占住，真正的客人買不到
 * @param maxSubtotal 商品金額上限。超商取貨單筆商品金額最多 20,000 元，超過綠界不能建物流單（#149）
 * @param shippingFee 超商取貨運費
 * @param freeShippingThreshold 小計達到這個金額免運；沒設定 = 沒有免運
 */
@ConfigurationProperties("app.orders")
record OrderProperties(Duration paymentTimeout, Duration cancelGrace, Duration cancelInterval,
		boolean cancelJobEnabled, int maxPendingPerUser, int maxSubtotal, int shippingFee, Integer freeShippingThreshold) {

	/** 依小計算運費 */
	int shippingFeeFor(int subtotal) {
		return freeShippingThreshold != null && subtotal >= freeShippingThreshold ? 0 : shippingFee;
	}

}
