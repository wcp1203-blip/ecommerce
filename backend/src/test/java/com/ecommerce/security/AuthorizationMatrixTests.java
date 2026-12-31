package com.ecommerce.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 每一支 API 的授權（#60、#71）。API 清單直接從 Spring 拿，不是手寫的：新增 API 時會自動檢查，忘了設定權限會失敗。
 *
 * <ul>
 * <li>沒登入：除了 {@link #PUBLIC} 列的，一律 401</li>
 * <li>一般會員：{@code /admin/**} 一律 403</li>
 * <li>別人的訂單：網址有 {@code {orderNo}} 的會員 API 一律 404，而且什麼都沒改（防 IDOR）</li>
 * </ul>
 */
@SpringBootTest(properties = { "app.rate-limit.registrations-per-ip.limit=10000",
		"app.ecpay.payment.merchant-id=3002607", "app.ecpay.payment.hash-key=aaaaaaaaaaaaaaaa",
		"app.ecpay.payment.hash-iv=aaaaaaaaaaaaaaaa" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthorizationMatrixTests {

	/** 不用登入的 API。加新的之前先想清楚：真的要讓任何人都能呼叫嗎？ */
	static final Set<String> PUBLIC = Set.of("POST /auth/register", "POST /auth/login", "POST /auth/logout",
			"GET /products", "GET /products/ranking", "GET /products/{slug}", "GET /shipping-methods",
			// 綠界呼叫的，靠 CheckMacValue 或只做轉址（#18、#24）
			"POST /ecpay/payment/notify", "POST /ecpay/logistics/notify", "POST /ecpay/logistics/cvs-map-reply");

	/**
	 * 會員用訂單編號操作的 API → 有效的 body（沒有就是空字串）。新增這類 API 時要加進來，
	 * 不然 {@link #用訂單編號的會員API都有測到} 會失敗。
	 */
	static final Map<String, String> BY_ORDER_NO = new TreeMap<>(Map.of("GET /orders/{orderNo}", "",
			"POST /orders/{orderNo}/cancel", "", "POST /orders/{orderNo}/payment", "", "GET /orders/{orderNo}/returns", "",
			"POST /orders/{orderNo}/returns", "{\"reason\": \"尺寸不合\"}"));

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping mappings;

	/** 我們自己寫的所有 API，例如 {@code GET /orders/{orderNo}} */
	Set<String> endpoints() {
		Set<String> result = new TreeSet<>();
		mappings.getHandlerMethods().forEach((info, handler) -> {
			if (!handler.getBeanType().getPackageName().startsWith("com.ecommerce")) {
				return;
			}
			for (String path : info.getPatternValues()) {
				assertThat(info.getMethodsCondition().getMethods()).as("%s 要指定 HTTP method", path).isNotEmpty();
				info.getMethodsCondition().getMethods().forEach(method -> result.add(method + " " + path));
			}
		});
		return result;
	}

	MockHttpServletResponse call(String endpoint, String orderNo, String body, Cookie who) throws Exception {
		String[] parts = endpoint.split(" ");
		String path = parts[1].replace("{orderNo}", orderNo).replaceAll("\\{[^}]+}", "1");
		MockHttpServletRequestBuilder request = request(HttpMethod.valueOf(parts[0]), path)
			.with(TestRequests.xsrf(mvc));
		if (who != null) {
			request.cookie(who);
		}
		if (!body.isEmpty()) {
			request.contentType(MediaType.APPLICATION_JSON).content(body);
		}
		return mvc.perform(request).andReturn().getResponse();
	}

	Cookie member() throws Exception {
		return TestRequests.sessionCookie(mvc
			.perform(post("/auth/register").with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"authz-" + UUID.randomUUID()
						+ "@example.com\", \"password\": \"correct-horse-battery\", \"name\": \"王小明\"}"))
			.andReturn());
	}

	String order(Cookie owner, String status) throws Exception {
		String orderNo = "AZ" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
		long orderId = jdbc.queryForObject("""
				INSERT INTO orders (order_no, user_id, status, subtotal, shipping_fee, total,
				                    recipient_name, recipient_phone, recipient_email, expires_at)
				VALUES (?, ?, ?, 440, 60, 500, '王小明', '0912345678', 'a@example.com', now() + interval '30 minutes')
				RETURNING id
				""", Long.class, orderNo, TestRequests.userIdOf(mvc, owner), status);
		jdbc.update("""
				INSERT INTO order_items (order_id, product_name, variant_name, sku, unit_price, quantity)
				VALUES (?, '黑色 T 恤', 'XL', 'AZ', 440, 1)
				""", orderId);
		jdbc.update("INSERT INTO shipments (order_id, method, store_id) VALUES (?, 'CVS_711', '131386')", orderId);
		jdbc.update("INSERT INTO invoices (order_id, relate_number, carrier_type) VALUES (?, ?, '1')", orderId, orderNo);
		return orderNo;
	}

	/** 這支 API 對訂單主人會成功的訂單狀態：退貨要已付款，其他用待付款 */
	static String statusFor(String endpoint) {
		return endpoint.endsWith("/returns") ? "PAID" : "PENDING_PAYMENT";
	}

	@Test
	void 沒登入_除了公開的API一律401() throws Exception {
		Set<String> endpoints = endpoints();
		assertThat(endpoints).as("公開清單裡有不存在的 API").containsAll(PUBLIC);
		List<String> wrong = new ArrayList<>();
		for (String endpoint : endpoints) {
			// 公開的 API 沒帶 body 可能是 400、404，只要不是 401 就代表不用登入
			int status = call(endpoint, "EC1", "", null).getStatus();
			if (PUBLIC.contains(endpoint) == (status == 401)) {
				wrong.add(endpoint + " → " + status);
			}
		}
		assertThat(wrong).isEmpty();
	}

	@Test
	void 一般會員_後台API一律403() throws Exception {
		Cookie member = member();
		Map<String, Integer> statuses = new TreeMap<>();
		for (String endpoint : endpoints()) {
			if (endpoint.contains(" /admin")) {
				statuses.put(endpoint, call(endpoint, "EC1", "", member).getStatus());
			}
		}
		assertThat(statuses).isNotEmpty().allSatisfy((endpoint, status) -> assertThat(status).isEqualTo(403));
	}

	@Test
	void 用訂單編號的會員API都有測到() {
		assertThat(endpoints().stream()
			.filter(e -> e.contains("{orderNo}") && !e.contains(" /admin"))
			.collect(Collectors.toSet())).isEqualTo(BY_ORDER_NO.keySet());
	}

	@Test
	void 別人的訂單一律404_和不存在的訂單回應一樣_什麼都沒改() throws Exception {
		Cookie owner = member();
		Cookie stranger = member();
		for (Map.Entry<String, String> api : BY_ORDER_NO.entrySet()) {
			String endpoint = api.getKey();
			String status = statusFor(endpoint);
			String orderNo = order(owner, status);

			MockHttpServletResponse others = call(endpoint, orderNo, api.getValue(), stranger);
			assertThat(others.getStatus()).as(endpoint).isEqualTo(404);
			// 訊息和不存在的訂單一樣，看不出這個編號存不存在（訊息裡可能有自己輸入的訂單編號，先換掉）
			MockHttpServletResponse missing = call(endpoint, "AZNOTEXIST", api.getValue(), stranger);
			assertThat(others.getContentAsString().replace(orderNo, "X")).as(endpoint)
				.isEqualTo(missing.getContentAsString().replace("AZNOTEXIST", "X"));

			assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE order_no = ?", String.class, orderNo))
				.as(endpoint)
				.isEqualTo(status);
			assertThat(jdbc.queryForObject("""
					SELECT (SELECT count(*) FROM payments p WHERE p.order_id = o.id)
					     + (SELECT count(*) FROM return_requests r WHERE r.order_id = o.id)
					FROM orders o WHERE o.order_no = ?
					""", Integer.class, orderNo)).as(endpoint).isZero();

			// 對照組：同一個請求由訂單主人送會成功，證明上面的 404 是因為「不是他的」，不是請求本身有問題
			assertThat(call(endpoint, orderNo, api.getValue(), owner).getStatus()).as("%s（主人）", endpoint)
				.isBetween(200, 299);
		}
	}

	@Test
	void 我的訂單列表看不到別人的() throws Exception {
		Cookie owner = member();
		String orderNo = order(owner, "PAID");
		String mine = mvc.perform(get("/orders").cookie(owner)).andReturn().getResponse().getContentAsString();
		String others = mvc.perform(get("/orders").cookie(member())).andReturn().getResponse().getContentAsString();

		assertThat(JsonPath.<List<String>>read(mine, "$.content[*].orderNo")).containsExactly(orderNo);
		assertThat(JsonPath.<List<String>>read(others, "$.content[*].orderNo")).isEmpty();
	}

}
