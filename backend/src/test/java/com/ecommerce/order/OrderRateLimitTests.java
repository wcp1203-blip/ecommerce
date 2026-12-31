package com.ecommerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicInteger;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 建立訂單的次數限制（#137）：每個帳號 3 次、每個 IP 5 次。 */
@SpringBootTest(properties = { "app.rate-limit.orders-per-user.limit=3", "app.rate-limit.orders-per-ip.limit=5",
		"app.rate-limit.registrations-per-ip.limit=10000" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class OrderRateLimitTests {

	static final AtomicInteger NEXT_IP = new AtomicInteger(1);

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	TestShop shop;

	@BeforeEach
	void setUp() {
		shop = new TestShop(mvc, jdbc);
	}

	static String newIp() {
		return "198.51.100." + NEXT_IP.getAndIncrement();
	}

	ResultActions order(Cookie who, String ip, String body) throws Exception {
		return mvc.perform(post("/orders").cookie(who).with(TestRequests.xsrf(mvc)).with(request -> {
			request.setRemoteAddr(ip);
			return request;
		}).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	/** 購物車是空的：不會建立訂單，但一樣算一次 */
	void failedOrder(Cookie who, String ip) throws Exception {
		order(who, ip, TestShop.VALID_ORDER).andExpect(jsonPath("$.code").value("CART_EMPTY"));
	}

	static void expectRateLimited(ResultActions result) throws Exception {
		result.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("RATE_LIMITED"))
			.andExpect(header().exists("Retry-After"));
	}

	@Test
	void 反覆下單再取消_超過次數就擋_換IP也沒用_不會扣庫存() throws Exception {
		Cookie attacker = shop.register();
		long variant = shop.variant(100, 5);
		for (int i = 0; i < 3; i++) {
			// 每次都取消，待付款一直是 0 筆，「最多 3 筆待付款」擋不住
			shop.addToCart(attacker, variant, 5);
			order(attacker, newIp(), TestShop.VALID_ORDER).andExpect(status().isCreated());
			String orderNo = jdbc.queryForObject("SELECT order_no FROM orders ORDER BY id DESC LIMIT 1", String.class);
			shop.as(attacker, post("/orders/" + orderNo + "/cancel")).andExpect(status().isOk());
		}
		shop.addToCart(attacker, variant, 5);

		expectRateLimited(order(attacker, newIp(), TestShop.VALID_ORDER));

		assertThat(shop.stockOf(variant)).isEqualTo(5);
	}

	@Test
	void 同一個IP用很多帳號_超過次數就擋_別的IP不受影響() throws Exception {
		String ip = newIp();
		for (int i = 0; i < 5; i++) {
			failedOrder(shop.register(), ip);
		}

		Cookie another = shop.register();
		expectRateLimited(order(another, ip, TestShop.VALID_ORDER));
		failedOrder(another, newIp());
	}

	@Test
	void 被帳號上限擋住後繼續重試_不會用掉同一個IP其他人的次數() throws Exception {
		String ip = newIp();
		Cookie busy = shop.register();
		for (int i = 0; i < 3; i++) {
			failedOrder(busy, ip);
		}
		for (int i = 0; i < 5; i++) {
			expectRateLimited(order(busy, ip, TestShop.VALID_ORDER));
		}

		failedOrder(shop.register(), ip);
	}

	@Test
	void 格式錯誤的請求不算次數() throws Exception {
		String ip = newIp();
		Cookie member = shop.register();
		for (int i = 0; i < 6; i++) {
			order(member, ip, "{}").andExpect(status().isBadRequest());
		}
		failedOrder(member, ip);
	}

}
