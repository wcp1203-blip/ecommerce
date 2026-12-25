package com.ecommerce.security.ratelimit;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 登入、註冊的次數限制（#58、#140）。
 *
 * <p>
 * IP 由 {@link com.ecommerce.security.ClientIpResolver} 決定（#171）：經過前端 /api 轉發時用前端帶來的使用者 IP（要有正確的密鑰），
 * 否則用 {@code request.getRemoteAddr()}（Tomcat 依 {@code server.forward-headers-strategy} 處理過 X-Forwarded-For）。
 * 不要自己讀 X-Forwarded-For：任何人都能偽造它，用來每次換一個 IP 繞過限制。
 */
@Component
@EnableConfigurationProperties(RateLimitProperties.class)
public class AuthRateLimits {

	private final RateLimiter loginFailuresPerIp;

	private final RateLimiter loginFailuresPerEmail;

	private final RateLimiter registrationsPerIp;

	public AuthRateLimits(RateLimitProperties properties) {
		Clock clock = Clock.systemUTC();
		this.loginFailuresPerIp = limiter("登入失敗／IP", properties.loginFailuresPerIp(), properties.maxKeys(), clock);
		this.loginFailuresPerEmail = limiter("登入失敗／Email", properties.loginFailuresPerEmail(), properties.maxKeys(),
				clock);
		this.registrationsPerIp = limiter("註冊／IP", properties.registrationsPerIp(), properties.maxKeys(), clock);
	}

	private static RateLimiter limiter(String name, RateLimitProperties.Rule rule, int maxKeys, Clock clock) {
		return new RateLimiter(name, rule.limit(), rule.window(), maxKeys, clock);
	}

	/**
	 * 登入前檢查：這個 IP 或這個 Email 失敗太多次就丟 429。 要在驗證密碼<strong>之前</strong>檢查：被限制期間就算密碼正確也不能登入，
	 * 否則攻擊者可以繼續猜，只是看不到結果而已。
	 *
	 * @param email 已經轉成小寫的 Email（User.normalizeEmail）
	 */
	public void checkLogin(String ip, String email) {
		loginFailuresPerIp.check(ip);
		loginFailuresPerEmail.check(email);
	}

	public void loginFailed(String ip, String email) {
		loginFailuresPerIp.record(ip);
		loginFailuresPerEmail.record(email);
	}

	/** 登入成功：該 Email 的失敗次數歸零。IP 的不歸零，不然攻擊者用自己的帳號登入一次就能重置。 */
	public void loginSucceeded(String email) {
		loginFailuresPerEmail.reset(email);
	}

	/** 註冊：每次都算，不管成功或失敗（例如 EMAIL_TAKEN 也算，才擋得住大量試 Email）。 */
	public void register(String ip) {
		registrationsPerIp.acquire(ip);
	}

}
