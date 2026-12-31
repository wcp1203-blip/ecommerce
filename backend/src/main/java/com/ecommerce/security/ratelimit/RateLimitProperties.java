package com.ecommerce.security.ratelimit;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 次數限制的設定，預設值在 application.properties（{@code app.rate-limit.*}）。
 *
 * @param loginFailuresPerIp 同一個 IP 登入失敗幾次後暫停（不管試哪個帳號：防撞庫）
 * @param loginFailuresPerEmail 同一個 Email 登入失敗幾次後暫停（不管從哪個 IP：防針對單一帳號猜密碼）
 * @param registrationsPerIp 同一個 IP 註冊幾次後暫停（成功、失敗都算：防大量試 Email、灌假帳號）
 * @param ordersPerUser 同一個帳號建立訂單幾次後暫停（成功、失敗都算：防反覆下單、取消占庫存，#137）
 * @param ordersPerIp 同一個 IP 建立訂單幾次後暫停（防用很多帳號占庫存）
 * @param maxKeys 每條規則最多記住幾個 IP／Email／帳號
 */
@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(Rule loginFailuresPerIp, Rule loginFailuresPerEmail, Rule registrationsPerIp,
		Rule ordersPerUser, Rule ordersPerIp, int maxKeys) {

	/** 在 window 時間內最多 limit 次。 */
	public record Rule(int limit, Duration window) {
	}

}
