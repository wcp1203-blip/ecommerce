package com.ecommerce.security.ratelimit;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 建立訂單的次數限制（#137），防止惡意占庫存：下單就會扣庫存，要等取消或逾時才回補。
 *
 * <p>
 * 和「每個帳號最多 3 筆待付款訂單」（OrderService）互補：
 * <ul>
 * <li>那個上限擋不住「下單 → 取消 → 再下單」一直循環，所以每個帳號要限制次數</li>
 * <li>也擋不住同一個人開很多帳號，所以每個 IP 也要限制</li>
 * </ul>
 */
@Component
@EnableConfigurationProperties(RateLimitProperties.class)
public class OrderRateLimits {

	private final RateLimiter perUser;

	private final RateLimiter perIp;

	public OrderRateLimits(RateLimitProperties properties) {
		Clock clock = Clock.systemUTC();
		this.perUser = new RateLimiter("建立訂單／帳號", properties.ordersPerUser().limit(),
				properties.ordersPerUser().window(), properties.maxKeys(), clock);
		this.perIp = new RateLimiter("建立訂單／IP", properties.ordersPerIp().limit(), properties.ordersPerIp().window(),
				properties.maxKeys(), clock);
	}

	/**
	 * 每次下單都算，不管成功或失敗；超過就丟 429。兩條都沒超過才計數：已經被帳號上限擋住的人繼續重試，
	 * 不會把同一個 IP（例如同一間學校）其他人的次數用完。
	 *
	 * @param ip 使用者 IP（{@link com.ecommerce.security.ClientIpResolver}）
	 */
	public void createOrder(long userId, String ip) {
		String user = Long.toString(userId);
		perUser.check(user);
		perIp.check(ip);
		perUser.record(user);
		perIp.record(ip);
	}

}
