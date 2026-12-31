package com.ecommerce.ranking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.payment.OrderPayments;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 熱門排行（#41）。資料庫和其他測試共用，可能有別的商品，所以只看這個測試建的商品之間的順序。
 */
@SpringBootTest(properties = "app.rate-limit.registrations-per-ip.limit=10000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class SalesRankingTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	OrderPayments orderPayments;

	@Autowired
	TransactionTemplate transaction;

	Cookie member;

	@BeforeEach
	void setUp() throws Exception {
		member = TestRequests.sessionCookie(mvc
			.perform(post("/auth/register").with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"rank-" + UUID.randomUUID()
						+ "@example.com\", \"password\": \"correct-horse-battery\", \"name\": \"王小明\"}"))
			.andReturn());
		wipeRedis();
		// 先查一次：沒有標記會從資料庫重建，之後的測試從乾淨、已重建的狀態開始
		mvc.perform(get("/products/ranking"));
	}

	void wipeRedis() {
		Set<String> keys = redis.keys(SalesRanking.PREFIX + "*");
		if (keys != null && !keys.isEmpty()) {
			redis.delete(keys);
		}
	}

	/** 建商品（slug 用亂數），回傳 [productId, variantId] */
	long[] product() {
		String key = UUID.randomUUID().toString().substring(0, 8);
		long productId = jdbc.queryForObject(
				"INSERT INTO products (name, slug, status) VALUES ('熱門商品', ?, 'ACTIVE') RETURNING id", Long.class,
				"rank-" + key);
		long variantId = jdbc.queryForObject("""
				INSERT INTO product_variants (product_id, sku, name, price, stock)
				VALUES (?, ?, 'F', 100, 1000) RETURNING id
				""", Long.class, productId, "RK-" + key);
		return new long[] { productId, variantId };
	}

	/** 下單（還沒付款），回傳 orders.id */
	long order(long variantId, int quantity) throws Exception {
		mvc.perform(post("/cart/items").cookie(member)
			.with(TestRequests.xsrf(mvc))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"variantId\": " + variantId + ", \"quantity\": " + quantity + "}"))
			.andExpect(status().isOk());
		String body = mvc
			.perform(post("/orders").cookie(member)
				.with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"recipient": {"name": "王小明", "phone": "0912345678", "email": "a@example.com"},
						 "shipping": {"method": "CVS_711", "store": {"id": "131386", "name": "門市", "address": "台北"}}}
						"""))
			.andExpect(status().isCreated())
			.andReturn()
			.getResponse()
			.getContentAsString();
		String orderNo = JsonPath.read(body, "$.orderNo");
		return jdbc.queryForObject("SELECT id FROM orders WHERE order_no = ?", Long.class, orderNo);
	}

	/** 照綠界付款通知的方式標記已付款（在 transaction 裡，commit 後排行才會加分） */
	void pay(long orderId) {
		transaction.executeWithoutResult(tx -> orderPayments.markPaid(orderId, Instant.now()));
	}

	long paidOrder(long variantId, int quantity) throws Exception {
		long orderId = order(variantId, quantity);
		pay(orderId);
		return orderId;
	}

	/** 排行裡，這幾個商品的順序（其他測試的商品略過） */
	List<Long> rankOf(long... productIds) throws Exception {
		String body = mvc.perform(get("/products/ranking").param("limit", "20"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		List<Number> ids = JsonPath.read(body, "$[*].id");
		Set<Long> wanted = Arrays.stream(productIds).boxed().collect(Collectors.toSet());
		return ids.stream().map(Number::longValue).filter(wanted::contains).toList();
	}

	@Test
	void 付款成功後加分_依件數排序_沒付款的不算() throws Exception {
		long[] a = product();
		long[] b = product();
		long[] c = product();
		paidOrder(a[1], 30);
		paidOrder(b[1], 90);
		paidOrder(c[1], 20);
		paidOrder(c[1], 40); // c 共 60
		order(a[1], 99); // 沒付款，不算

		assertThat(rankOf(a[0], b[0], c[0])).containsExactly(b[0], c[0], a[0]);
	}

	@Test
	void 付款的transaction_rollback了就不算() throws Exception {
		long[] a = product();
		long orderId = order(a[1], 80);
		transaction.executeWithoutResult(tx -> {
			orderPayments.markPaid(orderId, Instant.now());
			tx.setRollbackOnly();
		});
		assertThat(rankOf(a[0])).isEmpty();
		assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId))
			.isEqualTo("PENDING_PAYMENT");
	}

	@Test
	void Redis資料不見了_從資料庫重算_取消退款和超過7天的不算() throws Exception {
		long[] a = product();
		long[] b = product();
		long[] old = product();
		long[] refunded = product();
		paidOrder(a[1], 50);
		paidOrder(b[1], 70);
		long oldOrder = paidOrder(old[1], 95);
		long refundedOrder = paidOrder(refunded[1], 95);
		jdbc.update("UPDATE orders SET paid_at = now() - interval '8 days' WHERE id = ?", oldOrder);
		jdbc.update("UPDATE orders SET status = 'REFUNDED' WHERE id = ?", refundedOrder);

		wipeRedis(); // 模擬 Redis 重開、資料不見
		assertThat(rankOf(a[0], b[0], old[0], refunded[0])).containsExactly(b[0], a[0]);
		assertThat(redis.hasKey(SalesRanking.BUILT_MARKER)).isTrue();
	}

	@Test
	void 下架的商品不顯示() throws Exception {
		long[] a = product();
		long[] b = product();
		paidOrder(a[1], 90);
		paidOrder(b[1], 10);
		jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE id = ?", a[0]);
		assertThat(rankOf(a[0], b[0])).containsExactly(b[0]);
	}

	@Test
	void 不用登入_limit是1到20() throws Exception {
		mvc.perform(get("/products/ranking")).andExpect(status().isOk());
		mvc.perform(get("/products/ranking").param("limit", "0")).andExpect(status().isBadRequest());
		mvc.perform(get("/products/ranking").param("limit", "21")).andExpect(status().isBadRequest());
		String body = mvc.perform(get("/products/ranking").param("limit", "1"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		assertThat((List<?>) JsonPath.read(body, "$")).hasSizeLessThanOrEqualTo(1);
	}

	@Test
	void 商品網址代稱不能叫ranking_不然商品頁會被排行蓋掉() throws Exception {
		mvc.perform(post("/admin/products").with(user("admin@example.com").roles("ADMIN"))
			.with(TestRequests.xsrf(mvc))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\": \"排行\", \"slug\": \"ranking\"}"))
			.andExpect(status().isConflict());
	}

}
