package com.ecommerce.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 會員購物車 API（#10） */
@SpringBootTest(properties = "app.rate-limit.registrations-per-ip.limit=10000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CartApiTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	/** 這個測試的會員（每個測試一個新會員，購物車是空的） */
	Cookie session;

	String email;

	@BeforeEach
	void registerMember() throws Exception {
		email = "cart-" + UUID.randomUUID() + "@example.com";
		session = TestRequests.sessionCookie(mvc
			.perform(post("/auth/register").with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"" + email
						+ "\", \"password\": \"correct-horse-battery\", \"name\": \"王小明\"}"))
			.andExpect(status().isCreated())
			.andReturn());
	}

	/** 建一個商品和一個規格，回傳規格 id。slug、sku 用亂數，不會和其他測試撞到 */
	long variant(String productStatus, boolean active, int price, int stock) {
		String key = UUID.randomUUID().toString().substring(0, 8);
		long productId = jdbc.queryForObject(
				"INSERT INTO products (name, slug, status) VALUES ('黑色 T 恤', ?, ?) RETURNING id", Long.class,
				"tee-" + key, productStatus);
		return jdbc.queryForObject("""
				INSERT INTO product_variants (product_id, sku, name, price, stock, active)
				VALUES (?, ?, 'M', ?, ?, ?) RETURNING id
				""", Long.class, productId, "TEE-" + key, price, stock, active);
	}

	long variant(int price, int stock) {
		return variant("ACTIVE", true, price, stock);
	}

	long productIdOf(long variantId) {
		return jdbc.queryForObject("SELECT product_id FROM product_variants WHERE id = ?", Long.class, variantId);
	}

	/** 以這個會員的身分送出請求（帶 SESSION cookie ＋ CSRF） */
	ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.cookie(session).with(TestRequests.xsrf(mvc)));
	}

	ResultActions add(long variantId, int quantity) throws Exception {
		return as(post("/cart/items").contentType(MediaType.APPLICATION_JSON)
			.content("{\"variantId\": " + variantId + ", \"quantity\": " + quantity + "}"));
	}

	ResultActions setQuantity(long variantId, int quantity) throws Exception {
		return as(put("/cart/items/{id}", variantId).contentType(MediaType.APPLICATION_JSON)
			.content("{\"quantity\": " + quantity + "}"));
	}

	ResultActions merge(String items) throws Exception {
		return as(post("/cart/merge").contentType(MediaType.APPLICATION_JSON).content("{\"items\": " + items + "}"));
	}

	@Test
	void 沒登入是401() throws Exception {
		mvc.perform(get("/cart")).andExpect(status().isUnauthorized());
		mvc.perform(post("/cart/items").with(TestRequests.xsrf(mvc))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"variantId\": 1, \"quantity\": 1}")).andExpect(status().isUnauthorized());
	}

	@Test
	void 新會員的購物車是空的_而且只是看不會建立購物車() throws Exception {
		as(get("/cart")).andExpect(status().isOk())
			.andExpect(jsonPath("$.items").isEmpty())
			.andExpect(jsonPath("$.subtotal").value(0));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM carts c JOIN users u ON u.id = c.user_id WHERE u.email = ?",
				Integer.class, email))
			.isZero();
	}

	@Test
	void 加入購物車_回傳即時價格和小計() throws Exception {
		long v = variant(390, 10);
		jdbc.update("INSERT INTO product_images (product_id, url, sort_order) VALUES (?, 'https://img.example/b.jpg', 1),"
				+ " (?, 'https://img.example/a.jpg', 0)", productIdOf(v), productIdOf(v));

		add(v, 2).andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].variantId").value(v))
			.andExpect(jsonPath("$.items[0].productName").value("黑色 T 恤"))
			.andExpect(jsonPath("$.items[0].variantName").value("M"))
			.andExpect(jsonPath("$.items[0].imageUrl").value("https://img.example/a.jpg"))
			.andExpect(jsonPath("$.items[0].unitPrice").value(390))
			.andExpect(jsonPath("$.items[0].quantity").value(2))
			.andExpect(jsonPath("$.items[0].lineTotal").value(780))
			.andExpect(jsonPath("$.items[0].stock").value(10))
			.andExpect(jsonPath("$.items[0].available").value(true))
			.andExpect(jsonPath("$.subtotal").value(780));

		// 商品改價後，購物車看到的是新價格
		jdbc.update("UPDATE product_variants SET price = 350 WHERE id = ?", v);
		as(get("/cart")).andExpect(jsonPath("$.items[0].unitPrice").value(350))
			.andExpect(jsonPath("$.subtotal").value(700));
	}

	@Test
	void 同一個規格再加一次是數量相加() throws Exception {
		long v = variant(100, 10);
		add(v, 2).andExpect(status().isOk());
		add(v, 3).andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].quantity").value(5));
	}

	@Test
	void 加起來超過庫存是409_並告訴前端最多能買幾件() throws Exception {
		long v = variant(100, 5);
		add(v, 4).andExpect(status().isOk());
		add(v, 2).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUT_OF_STOCK"))
			.andExpect(jsonPath("$.items[0].variantId").value(v))
			.andExpect(jsonPath("$.items[0].available").value(5));
		as(get("/cart")).andExpect(jsonPath("$.items[0].quantity").value(4));
	}

	@Test
	void 停用的規格是409_下架或不存在的商品是404() throws Exception {
		add(variant("ACTIVE", false, 100, 5), 1).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUT_OF_STOCK"))
			.andExpect(jsonPath("$.items[0].available").value(0));
		add(variant("ARCHIVED", true, 100, 5), 1).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		add(variant("DRAFT", true, 100, 5), 1).andExpect(status().isNotFound());
		add(999_999_999, 1).andExpect(status().isNotFound());
	}

	@Test
	void 數量要是1到99_加起來也不能超過99() throws Exception {
		long v = variant(100, 500);
		add(v, 0).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		add(v, 100).andExpect(status().isBadRequest());
		as(post("/cart/items").contentType(MediaType.APPLICATION_JSON).content("{\"variantId\": " + v + "}"))
			.andExpect(status().isBadRequest());

		add(v, 60).andExpect(status().isOk());
		add(v, 40).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value("quantity"));
	}

	@Test
	void 修改數量是直接設定_不是相加() throws Exception {
		long v = variant(100, 10);
		add(v, 2);
		setQuantity(v, 7).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].quantity").value(7))
			.andExpect(jsonPath("$.subtotal").value(700));
		setQuantity(v, 11).andExpect(status().isConflict()).andExpect(jsonPath("$.items[0].available").value(10));
		setQuantity(v, 0).andExpect(status().isBadRequest());
		// 不在購物車裡的規格
		setQuantity(variant(100, 10), 1).andExpect(status().isNotFound());
	}

	@Test
	void 移除品項_本來就不在購物車也是200() throws Exception {
		long a = variant(100, 10);
		long b = variant(200, 10);
		add(a, 1);
		add(b, 1);
		as(delete("/cart/items/{id}", a)).andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].variantId").value(b))
			.andExpect(jsonPath("$.subtotal").value(200));
		as(delete("/cart/items/{id}", a)).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
	}

	@Test
	void 加入後庫存變少或下架_購物車還在但available是false() throws Exception {
		long v = variant(100, 10);
		add(v, 3);
		jdbc.update("UPDATE product_variants SET stock = 2 WHERE id = ?", v);
		as(get("/cart")).andExpect(jsonPath("$.items[0].available").value(false))
			.andExpect(jsonPath("$.items[0].stock").value(2));

		jdbc.update("UPDATE product_variants SET stock = 10 WHERE id = ?", v);
		jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE id = ?", productIdOf(v));
		as(get("/cart")).andExpect(jsonPath("$.items[0].available").value(false));
	}

	@Test
	void 合併訪客購物車_相加_超過庫存調降_找不到或下架的略過() throws Exception {
		long inCart = variant(100, 10);
		long clamped = variant(200, 3);
		long fresh = variant(300, 10);
		long archived = variant("ARCHIVED", true, 400, 10);
		long inactive = variant("ACTIVE", false, 500, 10);
		long soldOut = variant(600, 0);
		add(inCart, 2);

		merge("[{\"variantId\": " + inCart + ", \"quantity\": 3}," //
				+ "{\"variantId\": " + clamped + ", \"quantity\": 2}," //
				+ "{\"variantId\": " + clamped + ", \"quantity\": 5}," // 同規格出現兩次也相加，再調降到庫存 3
				+ "{\"variantId\": " + fresh + ", \"quantity\": 1}," //
				+ "{\"variantId\": " + archived + ", \"quantity\": 1}," //
				+ "{\"variantId\": " + inactive + ", \"quantity\": 1}," //
				+ "{\"variantId\": " + soldOut + ", \"quantity\": 1}," //
				+ "{\"variantId\": 999999999, \"quantity\": 1}]")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(3))
			.andExpect(jsonPath("$.items[0].variantId").value(inCart))
			.andExpect(jsonPath("$.items[0].quantity").value(5))
			.andExpect(jsonPath("$.items[1].variantId").value(clamped))
			.andExpect(jsonPath("$.items[1].quantity").value(3))
			.andExpect(jsonPath("$.items[2].variantId").value(fresh))
			.andExpect(jsonPath("$.items[2].quantity").value(1))
			.andExpect(jsonPath("$.subtotal").value(500 + 600 + 300));
	}

	@Test
	void 合併時會員原本的品項不會被調降() throws Exception {
		long v = variant(100, 10);
		add(v, 8);
		jdbc.update("UPDATE product_variants SET stock = 5 WHERE id = ?", v);
		merge("[{\"variantId\": " + v + ", \"quantity\": 1}]").andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].quantity").value(8))
			.andExpect(jsonPath("$.items[0].available").value(false));
	}

	@Test
	void 合併最多50筆_空清單也可以() throws Exception {
		merge("[]").andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		List<String> many = new ArrayList<>();
		for (int i = 0; i < 51; i++) {
			many.add("{\"variantId\": 1, \"quantity\": 1}");
		}
		merge("[" + String.join(",", many) + "]").andExpect(status().isBadRequest());
		merge("[{\"variantId\": 1, \"quantity\": 0}]").andExpect(status().isBadRequest());
		as(post("/cart/merge").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
	}

	@Test
	void 只看得到自己的購物車() throws Exception {
		long v = variant(100, 10);
		add(v, 1);
		Cookie mine = session;
		registerMember(); // 換成另一個會員
		as(get("/cart")).andExpect(jsonPath("$.items").isEmpty());
		session = mine;
		as(get("/cart")).andExpect(jsonPath("$.items.length()").value(1));
	}

	@Test
	void 同時加入同一個規格_數量不會少算() throws Exception {
		long v = variant(100, 99);
		// 先拿好 CSRF，讓多個執行緒真的同時打 API
		var xsrf = TestRequests.xsrf(mvc);
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			List<Callable<Integer>> tasks = new ArrayList<>();
			for (int i = 0; i < 8; i++) {
				tasks.add(() -> mvc
					.perform(post("/cart/items").cookie(session)
						.with(xsrf)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"variantId\": " + v + ", \"quantity\": 2}"))
					.andReturn()
					.getResponse()
					.getStatus());
			}
			for (Future<Integer> result : pool.invokeAll(tasks)) {
				assertThat(result.get()).isEqualTo(200);
			}
		}
		finally {
			pool.shutdown();
		}
		as(get("/cart")).andExpect(jsonPath("$.items[0].quantity").value(16));
	}

}
