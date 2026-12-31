package com.ecommerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.payment.OrderPayments;
import com.ecommerce.payment.OrderPayments.MarkPaidResult;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/** 訂單：建立（#17、#20）、查詢與取消（#68）、逾時取消（#21）、標記已付款（#69）、運費 */
@SpringBootTest(properties = "app.rate-limit.registrations-per-ip.limit=10000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class OrderApiTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	OrderService orderService;

	@Autowired
	OrderProperties properties;

	@Autowired
	OrderPayments orderPayments;

	@Autowired
	TransactionTemplate transaction;

	/** 這個測試的會員 */
	Cookie session;

	@BeforeEach
	void login() throws Exception {
		session = register();
	}

	Cookie register() throws Exception {
		return TestRequests.sessionCookie(mvc
			.perform(post("/auth/register").with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"order-" + UUID.randomUUID()
						+ "@example.com\", \"password\": \"correct-horse-battery\", \"name\": \"王小明\"}"))
			.andExpect(status().isCreated())
			.andReturn());
	}

	long variant(int price, int stock) {
		String key = UUID.randomUUID().toString().substring(0, 8);
		long productId = jdbc.queryForObject(
				"INSERT INTO products (name, slug, status) VALUES ('黑色 T 恤', ?, 'ACTIVE') RETURNING id", Long.class,
				"order-tee-" + key);
		return jdbc.queryForObject("""
				INSERT INTO product_variants (product_id, sku, name, price, stock)
				VALUES (?, ?, 'XL', ?, ?) RETURNING id
				""", Long.class, productId, "OT-" + key, price, stock);
	}

	int stockOf(long variantId) {
		return jdbc.queryForObject("SELECT stock FROM product_variants WHERE id = ?", Integer.class, variantId);
	}

	ResultActions as(Cookie who, MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.cookie(who).with(TestRequests.xsrf(mvc)));
	}

	ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
		return as(session, request);
	}

	void addToCart(Cookie who, long variantId, int quantity) throws Exception {
		as(who, post("/cart/items").contentType(MediaType.APPLICATION_JSON)
			.content("{\"variantId\": " + variantId + ", \"quantity\": " + quantity + "}")).andExpect(status().isOk());
	}

	void addToCart(long variantId, int quantity) throws Exception {
		addToCart(session, variantId, quantity);
	}

	static String orderBody(String name, String phone, String method, String extra) {
		return """
				{"recipient": {"name": "%s", "phone": "%s", "email": "a@example.com"},
				 "shipping": {"method": "%s", "store": {"id": "131386", "name": "建盛門市", "address": "台北市信義區"}}%s}
				""".formatted(name, phone, method, extra);
	}

	static final String VALID = orderBody("王小明", "0912345678", "CVS_711", "");

	ResultActions createOrder(Cookie who, String body) throws Exception {
		return as(who, post("/orders").contentType(MediaType.APPLICATION_JSON).content(body));
	}

	ResultActions createOrder(String body) throws Exception {
		return createOrder(session, body);
	}

	String placeOrder(long variantId, int quantity) throws Exception {
		addToCart(variantId, quantity);
		MvcResult result = createOrder(VALID).andExpect(status().isCreated()).andReturn();
		return JsonPath.read(result.getResponse().getContentAsString(), "$.orderNo");
	}

	@Nested
	class 建立訂單 {

		@Test
		void 用購物車和資料庫價格建立_扣庫存_清空購物車() throws Exception {
			long a = variant(390, 10);
			long b = variant(250, 5);
			addToCart(a, 2);
			addToCart(b, 1);

			MvcResult result = createOrder(orderBody("王小明", "0912345678", "CVS_711", ", \"expectedTotal\": 1090"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].productName").value("黑色 T 恤"))
				.andExpect(jsonPath("$.items[0].variantName").value("XL"))
				.andExpect(jsonPath("$.items[0].unitPrice").value(390))
				.andExpect(jsonPath("$.items[0].quantity").value(2))
				.andExpect(jsonPath("$.items[0].lineTotal").value(780))
				.andExpect(jsonPath("$.subtotal").value(1030))
				.andExpect(jsonPath("$.shippingFee").value(60))
				.andExpect(jsonPath("$.total").value(1090))
				.andExpect(jsonPath("$.recipient.name").value("王小明"))
				.andExpect(jsonPath("$.shipment.method").value("CVS_711"))
				.andExpect(jsonPath("$.shipment.store.id").value("131386"))
				.andExpect(jsonPath("$.shipment.status").value("PENDING"))
				.andExpect(jsonPath("$.paidAt").isEmpty())
				.andReturn();
			String orderNo = JsonPath.read(result.getResponse().getContentAsString(), "$.orderNo");
			assertThat(orderNo).matches("^EC\\d{6}[2-9A-HJ-NP-Z]{8}$");
			assertThat(result.getResponse().getHeader("Location")).isEqualTo("/orders/" + orderNo);

			Instant expiresAt = Instant.parse(JsonPath.read(result.getResponse().getContentAsString(), "$.expiresAt"));
			assertThat(Duration.between(Instant.now(), expiresAt)).isBetween(Duration.ofMinutes(29),
					Duration.ofMinutes(30));

			assertThat(stockOf(a)).isEqualTo(8);
			assertThat(stockOf(b)).isEqualTo(4);
			as(get("/cart")).andExpect(jsonPath("$.items").isEmpty());
		}

		@Test
		void 購物車是空的() throws Exception {
			createOrder(VALID).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_EMPTY"));
		}

		@Test
		void 價格是下單當下資料庫的價格_和結帳頁不同時回TOTAL_CHANGED() throws Exception {
			long v = variant(390, 10);
			addToCart(v, 1);
			jdbc.update("UPDATE product_variants SET price = 500 WHERE id = ?", v);

			createOrder(orderBody("王小明", "0912345678", "CVS_711", ", \"expectedTotal\": 450"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("TOTAL_CHANGED"))
				.andExpect(jsonPath("$.total").value(560));
			assertThat(stockOf(v)).isEqualTo(10); // 沒有扣
			as(get("/cart")).andExpect(jsonPath("$.items.length()").value(1)); // 購物車還在

			createOrder(VALID).andExpect(status().isCreated()).andExpect(jsonPath("$.total").value(560));
		}

		@Test
		void 庫存不夠或已下架_列出所有有問題的品項_什麼都不扣() throws Exception {
			long ok = variant(100, 10);
			long few = variant(100, 10);
			long gone = variant(100, 10);
			addToCart(ok, 1);
			addToCart(few, 5);
			addToCart(gone, 1);
			jdbc.update("UPDATE product_variants SET stock = 2 WHERE id = ?", few);
			jdbc.update("UPDATE product_variants SET active = false WHERE id = ?", gone);

			createOrder(VALID).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("OUT_OF_STOCK"))
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[?(@.variantId == " + few + ")].available").value(2))
				.andExpect(jsonPath("$.items[?(@.variantId == " + gone + ")].available").value(0));
			assertThat(stockOf(ok)).isEqualTo(10);
		}

		@Test
		void 商品金額超過兩萬不能超商取貨() throws Exception {
			long v = variant(20_001, 5);
			addToCart(v, 1);
			createOrder(VALID).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ORDER_TOO_LARGE"))
				.andExpect(jsonPath("$.limit").value(20_000));
		}

		@Test
		void 收件人姓名手機要符合超商取件規則() throws Exception {
			long v = variant(100, 10);
			addToCart(v, 1);
			for (String name : List.of("王", "王小明大中華", "王小明1", "王小明!", "Ann", "Johnathan Smith", "王 小明",
					"John1", "😀😀")) {
				createOrder(orderBody(name, "0912345678", "CVS_711", "")).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.errors[0].field").value("recipient.name"));
			}
			for (String phone : List.of("0812345678", "091234567", "09123456789", "0912-345-678")) {
				createOrder(orderBody("王小明", phone, "CVS_711", "")).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.errors[0].field").value("recipient.phone"));
			}
			createOrder(orderBody("王小明", "0912345678", "CVS_OK", "")).andExpect(status().isBadRequest());
			createOrder(orderBody("王小明", "0912345678", "HOME", "")).andExpect(status().isBadRequest());
			createOrder("{\"recipient\": {\"name\": \"王小明\", \"phone\": \"0912345678\", \"email\": \"a@example.com\"}}")
				.andExpect(status().isBadRequest());

			createOrder(orderBody("John Smith", "0912345678", "CVS_FAMILY", "")).andExpect(status().isCreated());
		}

		@Test
		void 門市名稱地址可以沒有_空字串存成null() throws Exception {
			long v = variant(100, 10);
			addToCart(v, 1);
			createOrder("""
					{"recipient": {"name": "王小明", "phone": "0912345678", "email": "a@example.com"},
					 "shipping": {"method": "CVS_711", "store": {"id": "131386", "name": "", "address": "  "}}}
					""").andExpect(status().isCreated())
				.andExpect(jsonPath("$.shipment.store.id").value("131386"))
				.andExpect(jsonPath("$.shipment.store.name").isEmpty())
				.andExpect(jsonPath("$.shipment.store.address").isEmpty());
			assertThat(jdbc.queryForObject("SELECT count(*) FROM shipments s JOIN orders o ON o.id = s.order_id "
					+ "WHERE s.store_id = '131386' AND s.store_name IS NULL AND s.store_address IS NULL", Integer.class))
				.isPositive();

			addToCart(v, 1);
			createOrder("""
					{"recipient": {"name": "王小明", "phone": "0912345678", "email": "a@example.com"},
					 "shipping": {"method": "CVS_711", "store": {"id": "131386"}}}
					""").andExpect(status().isCreated());

			addToCart(v, 1);
			createOrder("""
					{"recipient": {"name": "王小明", "phone": "0912345678", "email": "a@example.com"},
					 "shipping": {"method": "CVS_711", "store": {"id": " ", "name": "經貿"}}}
					""").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("shipping.store.id"));
		}

		@Test
		void 待付款訂單最多3筆_付款或取消後可以再下單() throws Exception {
			long v = variant(100, 50);
			String first = placeOrder(v, 1);
			String second = placeOrder(v, 1);
			placeOrder(v, 1);
			int stockBefore = stockOf(v);

			addToCart(v, 1);
			createOrder(VALID).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("TOO_MANY_PENDING_ORDERS"))
				.andExpect(jsonPath("$.limit").value(3));
			assertThat(stockOf(v)).isEqualTo(stockBefore); // 沒有扣
			as(get("/cart")).andExpect(jsonPath("$.items.length()").value(1)); // 購物車還在

			// 付款一筆 → 可以再下單
			jdbc.update("UPDATE orders SET status = 'PAID', paid_at = now() WHERE order_no = ?", first);
			createOrder(VALID).andExpect(status().isCreated());

			// 又滿了；取消一筆 → 可以再下單
			addToCart(v, 1);
			createOrder(VALID).andExpect(status().isConflict());
			as(post("/orders/{no}/cancel", second)).andExpect(status().isOk());
			createOrder(VALID).andExpect(status().isCreated());

			// 別的會員不受影響
			Cookie other = register();
			addToCart(other, v, 1);
			createOrder(other, VALID).andExpect(status().isCreated());
		}

		@Test
		void 同時送出很多筆下單_待付款也不會超過3筆() throws Exception {
			long v = variant(100, 50);
			placeOrder(v, 1);
			placeOrder(v, 1);
			addToCart(v, 1);
			// 已經有 2 筆，同時送 5 次：購物車會鎖住，排隊處理，只有第一個成功
			concurrently(List.of(session, session, session, session, session));
			assertThat(jdbc.queryForObject("""
					SELECT count(*) FROM orders o JOIN order_items i ON i.order_id = o.id
					WHERE i.variant_id = ? AND o.status = 'PENDING_PAYMENT'
					""", Integer.class, v)).isEqualTo(3);
		}

		@Test
		void 兩個人同時買最後一件_只有一個成功_不會超賣() throws Exception {
			long v = variant(100, 1);
			List<Cookie> buyers = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				Cookie buyer = register();
				addToCart(buyer, v, 1);
				buyers.add(buyer);
			}
			List<Integer> statuses = concurrently(buyers);
			assertThat(statuses).containsOnly(201, 409);
			assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
			assertThat(stockOf(v)).isZero();
		}

		@Test
		void 同一個人連按兩次下單_只會建一張() throws Exception {
			long v = variant(100, 10);
			addToCart(v, 1);
			List<Integer> statuses = concurrently(List.of(session, session, session));
			assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
			assertThat(stockOf(v)).isEqualTo(9);
		}

		/** 讓每個人同時送出下單，回傳每個請求的 HTTP 狀態碼 */
		List<Integer> concurrently(List<Cookie> who) throws Exception {
			var xsrf = TestRequests.xsrf(mvc);
			ExecutorService pool = Executors.newFixedThreadPool(who.size());
			try {
				List<Callable<Integer>> tasks = new ArrayList<>();
				for (Cookie c : who) {
					tasks.add(() -> mvc
						.perform(post("/orders").cookie(c)
							.with(xsrf)
							.contentType(MediaType.APPLICATION_JSON)
							.content(VALID))
						.andReturn()
						.getResponse()
						.getStatus());
				}
				List<Integer> statuses = new ArrayList<>();
				for (Future<Integer> f : pool.invokeAll(tasks)) {
					statuses.add(f.get());
				}
				return statuses;
			}
			finally {
				pool.shutdown();
			}
		}

	}

	@Nested
	class 查詢與取消 {

		@Test
		void 我的訂單_新的在前_只看得到自己的() throws Exception {
			long v = variant(100, 50);
			String first = placeOrder(v, 1);
			String second = placeOrder(v, 3);

			as(get("/orders")).andExpect(status().isOk())
				.andExpect(jsonPath("$.content.length()").value(2))
				.andExpect(jsonPath("$.content[0].orderNo").value(second))
				.andExpect(jsonPath("$.content[0].itemCount").value(3))
				.andExpect(jsonPath("$.content[0].total").value(360))
				.andExpect(jsonPath("$.content[1].orderNo").value(first))
				.andExpect(jsonPath("$.page.totalElements").value(2));
			as(get("/orders").param("size", "1").param("page", "1"))
				.andExpect(jsonPath("$.content[0].orderNo").value(first));

			Cookie other = register();
			as(other, get("/orders")).andExpect(jsonPath("$.content").isEmpty());
			as(other, get("/orders/{no}", first)).andExpect(status().isNotFound());
			as(get("/orders/{no}", first)).andExpect(status().isOk()).andExpect(jsonPath("$.orderNo").value(first));
			as(get("/orders/{no}", "EC000000NOPE0000")).andExpect(status().isNotFound());
			as(get("/orders/{no}", "bad-no!")).andExpect(status().isBadRequest());
		}

		@Test
		void 取消待付款訂單_回補庫存_不能取消兩次() throws Exception {
			long v = variant(100, 10);
			String orderNo = placeOrder(v, 4);
			assertThat(stockOf(v)).isEqualTo(6);

			as(post("/orders/{no}/cancel", orderNo)).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CANCELLED"))
				.andExpect(jsonPath("$.cancelledAt").isNotEmpty());
			assertThat(stockOf(v)).isEqualTo(10);

			as(post("/orders/{no}/cancel", orderNo)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_ORDER_STATE"));
			assertThat(stockOf(v)).isEqualTo(10);
		}

		@Test
		void 已付款不能取消_別人的訂單是404() throws Exception {
			long v = variant(100, 10);
			String orderNo = placeOrder(v, 1);
			as(register(), post("/orders/{no}/cancel", orderNo)).andExpect(status().isNotFound());

			jdbc.update("UPDATE orders SET status = 'PAID', paid_at = now() WHERE order_no = ?", orderNo);
			as(post("/orders/{no}/cancel", orderNo)).andExpect(status().isConflict());
			assertThat(stockOf(v)).isEqualTo(9);
		}

		@Test
		void 規格被刪掉的訂單也能取消() throws Exception {
			long v = variant(100, 10);
			String orderNo = placeOrder(v, 1);
			jdbc.update("DELETE FROM product_variants WHERE id = ?", v);
			as(post("/orders/{no}/cancel", orderNo)).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].productName").value("黑色 T 恤"));
		}

	}

	@Nested
	class 逾時自動取消 {

		void expire(String orderNo, Duration ago) {
			jdbc.update("UPDATE orders SET expires_at = ? WHERE order_no = ?",
					java.sql.Timestamp.from(Instant.now().minus(ago)), orderNo);
		}

		String status(String orderNo) {
			return jdbc.queryForObject("SELECT status FROM orders WHERE order_no = ?", String.class, orderNo);
		}

		@Test
		void 超過寬限時間才取消並回補庫存_已付款和還在寬限內的不動() throws Exception {
			long v = variant(100, 10);
			String overdue = placeOrder(v, 2);
			String inGrace = placeOrder(v, 2);
			String paid = placeOrder(v, 2);
			expire(overdue, Duration.ofMinutes(20));
			expire(inGrace, Duration.ofMinutes(5));
			expire(paid, Duration.ofMinutes(20));
			jdbc.update("UPDATE orders SET status = 'PAID', paid_at = now() WHERE order_no = ?", paid);
			assertThat(stockOf(v)).isEqualTo(4);

			new OrderExpiryJob(orderService, properties).cancelOverdueOrders();

			assertThat(status(overdue)).isEqualTo("CANCELLED");
			assertThat(status(inGrace)).isEqualTo("PENDING_PAYMENT");
			assertThat(status(paid)).isEqualTo("PAID");
			assertThat(stockOf(v)).isEqualTo(6);

			// 再跑一次不會重複回補
			new OrderExpiryJob(orderService, properties).cancelOverdueOrders();
			assertThat(stockOf(v)).isEqualTo(6);
		}

	}

	@Nested
	class 給付款模組用 {

		long orderId(String orderNo) {
			return jdbc.queryForObject("SELECT id FROM orders WHERE order_no = ?", Long.class, orderNo);
		}

		long userId(String orderNo) {
			return jdbc.queryForObject("SELECT user_id FROM orders WHERE order_no = ?", Long.class, orderNo);
		}

		MarkPaidResult markPaid(String orderNo) {
			return transaction.execute(tx -> orderPayments.markPaid(orderId(orderNo), Instant.now()));
		}

		@Test
		void 只找得到自己的訂單_品項名稱給綠界用() throws Exception {
			String orderNo = placeOrder(variant(390, 10), 2);
			var order = orderPayments.findForPayment(orderNo, userId(orderNo)).orElseThrow();
			assertThat(order.status()).isEqualTo("PENDING_PAYMENT");
			assertThat(order.total()).isEqualTo(840);
			assertThat(order.itemNames()).containsExactly("黑色 T 恤 XL x2");
			assertThat(orderPayments.findForPayment(orderNo, userId(orderNo) + 1_000_000)).isEmpty();
		}

		@Test
		void 標記已付款_重複通知_已取消() throws Exception {
			String orderNo = placeOrder(variant(100, 10), 1);
			assertThat(markPaid(orderNo)).isEqualTo(MarkPaidResult.MARKED);
			as(get("/orders/{no}", orderNo)).andExpect(jsonPath("$.status").value("PAID"))
				.andExpect(jsonPath("$.paidAt").isNotEmpty());
			assertThat(markPaid(orderNo)).isEqualTo(MarkPaidResult.ALREADY_PAID);

			String cancelled = placeOrder(variant(100, 10), 1);
			as(post("/orders/{no}/cancel", cancelled)).andExpect(status().isOk());
			assertThat(markPaid(cancelled)).isEqualTo(MarkPaidResult.NOT_PAYABLE);
		}

		@Test
		void 標記已付款一定要在呼叫端的transaction裡() throws Exception {
			String orderNo = placeOrder(variant(100, 10), 1);
			org.assertj.core.api.Assertions
				.assertThatThrownBy(() -> orderPayments.markPaid(orderId(orderNo), Instant.now()))
				.isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
		}

	}

	@Nested
	class 運送方式 {

		@Test
		void 不用登入_三家超商_運費60() throws Exception {
			mvc.perform(get("/shipping-methods"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(3))
				.andExpect(jsonPath("$[0].method").value("CVS_711"))
				.andExpect(jsonPath("$[0].name").value("7-ELEVEN 取貨"))
				.andExpect(jsonPath("$[0].fee").value(60))
				.andExpect(jsonPath("$[0].freeShippingThreshold").isEmpty());
		}

		@Test
		void 有設定免運門檻時_達到就免運() {
			OrderProperties withThreshold = new OrderProperties(Duration.ofMinutes(30), Duration.ofMinutes(15),
					Duration.ofMinutes(1), false, 3, 20_000, 60, 1000);
			assertThat(withThreshold.shippingFeeFor(999)).isEqualTo(60);
			assertThat(withThreshold.shippingFeeFor(1000)).isZero();
			assertThat(properties.shippingFeeFor(100_000)).isEqualTo(60);
		}

	}

	@Test
	void 沒登入是401() throws Exception {
		mvc.perform(get("/orders")).andExpect(status().isUnauthorized());
		mvc.perform(post("/orders").with(TestRequests.xsrf(mvc)).contentType(MediaType.APPLICATION_JSON).content(VALID))
			.andExpect(status().isUnauthorized());
	}

}
