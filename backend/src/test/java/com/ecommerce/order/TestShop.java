package com.ecommerce.order;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.ecommerce.TestRequests;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 訂單相關測試共用：建會員、商品，加入購物車、下單 */
class TestShop {

	static final String VALID_ORDER = orderBody("");

	final MockMvc mvc;

	final JdbcTemplate jdbc;

	TestShop(MockMvc mvc, JdbcTemplate jdbc) {
		this.mvc = mvc;
		this.jdbc = jdbc;
	}

	/** 收件人、門市都是有效的，extra 可以加其他欄位，例如 {@code , "invoice": {...}} */
	static String orderBody(String extra) {
		return """
				{"recipient": {"name": "王小明", "phone": "0912345678", "email": "a@example.com"},
				 "shipping": {"method": "CVS_711", "store": {"id": "131386", "name": "建盛門市", "address": "台北市信義區"}}%s}
				""".formatted(extra);
	}

	Cookie register() throws Exception {
		return TestRequests.sessionCookie(mvc
			.perform(post("/auth/register").with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"shop-" + UUID.randomUUID()
						+ "@example.com\", \"password\": \"correct-horse-battery\", \"name\": \"王小明\"}"))
			.andExpect(status().isCreated())
			.andReturn());
	}

	long variant(int price, int stock) {
		String key = UUID.randomUUID().toString().substring(0, 8);
		long productId = jdbc.queryForObject(
				"INSERT INTO products (name, slug, status) VALUES ('黑色 T 恤', ?, 'ACTIVE') RETURNING id", Long.class,
				"shop-tee-" + key);
		return jdbc.queryForObject("""
				INSERT INTO product_variants (product_id, sku, name, price, stock)
				VALUES (?, ?, 'XL', ?, ?) RETURNING id
				""", Long.class, productId, "ST-" + key, price, stock);
	}

	int stockOf(long variantId) {
		return jdbc.queryForObject("SELECT stock FROM product_variants WHERE id = ?", Integer.class, variantId);
	}

	String orderStatus(String orderNo) {
		return jdbc.queryForObject("SELECT status FROM orders WHERE order_no = ?", String.class, orderNo);
	}

	ResultActions as(Cookie who, MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.cookie(who).with(TestRequests.xsrf(mvc)));
	}

	ResultActions json(Cookie who, MockHttpServletRequestBuilder request, String body) throws Exception {
		return as(who, request.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	void addToCart(Cookie who, long variantId, int quantity) throws Exception {
		json(who, post("/cart/items"), "{\"variantId\": " + variantId + ", \"quantity\": " + quantity + "}")
			.andExpect(status().isOk());
	}

	ResultActions createOrder(Cookie who, String body) throws Exception {
		return json(who, post("/orders"), body);
	}

	/** 加入購物車並下單，回傳訂單編號 */
	String placeOrder(Cookie who, long variantId, int quantity) throws Exception {
		addToCart(who, variantId, quantity);
		String body = createOrder(who, VALID_ORDER).andExpect(status().isCreated())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return JsonPath.read(body, "$.orderNo");
	}

	/** 下單並直接把訂單改成已付款（跳過綠界） */
	String paidOrder(Cookie who, long variantId, int quantity) throws Exception {
		String orderNo = placeOrder(who, variantId, quantity);
		jdbc.update("UPDATE orders SET status = 'PAID', paid_at = now() WHERE order_no = ?", orderNo);
		return orderNo;
	}

}
