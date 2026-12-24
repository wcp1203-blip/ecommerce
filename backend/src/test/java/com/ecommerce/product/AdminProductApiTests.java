package com.ecommerce.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;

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

import com.ecommerce.TestcontainersConfiguration;

/**
 * 後台商品 API 整合測試（#11）。和 ProductApiTests 一樣打到 Testcontainers 的真 PostgreSQL。
 * 權限檢查（只有 ADMIN 能用）由 SecurityConfigTests 負責。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminProductApiTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void cleanDatabase() {
		jdbc.execute("TRUNCATE products RESTART IDENTITY CASCADE");
	}

	// ───────────── 新增商品 ─────────────

	@Test
	void createProductStartsAsDraft() throws Exception {
		postJson("/admin/products", """
				{ "name": "黑色 T 恤", "slug": "black-tee" }
				""")
			.andExpect(status().isCreated())
			.andExpect(header().string("Location", "/admin/products/1"))
			.andExpect(jsonPath("$.id").value(1))
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.description").value(""))
			.andExpect(jsonPath("$.variants").isEmpty())
			.andExpect(jsonPath("$.createdAt").isNotEmpty());

		// 真的有存進資料庫
		mvc.perform(asAdmin(get("/admin/products/1")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("黑色 T 恤"));
	}

	@Test
	void createProductWithTakenSlugIsConflict() throws Exception {
		product("舊商品", "black-tee", "DRAFT");

		postJson("/admin/products", """
				{ "name": "新商品", "slug": "black-tee" }
				""")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SLUG_TAKEN"));
	}

	@Test
	void createProductValidatesFields() throws Exception {
		postJson("/admin/products", """
				{ "name": "", "slug": "Bad Slug" }
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[*].field", containsInAnyOrder("name", "slug")));
	}

	// ───────────── 修改商品（PATCH） ─────────────

	@Test
	void patchOnlyChangesSentFields() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "DRAFT");

		patchJson("/admin/products/" + id, """
				{ "name": "經典黑 T" }
				""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("經典黑 T"))
			.andExpect(jsonPath("$.slug").value("black-tee"))
			.andExpect(jsonPath("$.description").value("純棉"));
	}

	@Test
	void patchUpdatesUpdatedAt() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "DRAFT");

		patchJson("/admin/products/" + id, """
				{ "description": "新的描述" }
				""")
			.andExpect(status().isOk());

		// 測試資料的 updated_at 是 2026-01-01，修改後要變成現在
		Instant updatedAt = jdbc.queryForObject("SELECT updated_at FROM products WHERE id = ?", Timestamp.class, id)
			.toInstant();
		assertThat(updatedAt).isAfter(Instant.parse("2026-06-01T00:00:00Z"));
	}

	@Test
	void emptyPatchIsValidationError() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "DRAFT");

		patchJson("/admin/products/" + id, "{}")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void changingSlugToTakenOneIsConflictButKeepingOwnSlugIsFine() throws Exception {
		product("帽子", "cap", "DRAFT");
		long id = product("黑色 T 恤", "black-tee", "DRAFT");

		patchJson("/admin/products/" + id, """
				{ "slug": "cap" }
				""")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SLUG_TAKEN"));

		patchJson("/admin/products/" + id, """
				{ "slug": "black-tee", "name": "改名" }
				""")
			.andExpect(status().isOk());
	}

	@Test
	void activatingNeedsAnActiveVariant() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "DRAFT");
		variant(id, "TEE-M", 500, 3, false);

		patchJson("/admin/products/" + id, """
				{ "status": "ACTIVE" }
				""")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("NO_ACTIVE_VARIANT"));

		variant(id, "TEE-L", 500, 3, true);
		patchJson("/admin/products/" + id, """
				{ "status": "ACTIVE" }
				""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));

		// 上架後前台就看得到
		mvc.perform(get("/products/black-tee")).andExpect(status().isOk());
	}

	@Test
	void unknownStatusIsValidationError() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "DRAFT");

		patchJson("/admin/products/" + id, """
				{ "status": "SOLD_OUT" }
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void missingProductIsNotFound() throws Exception {
		mvc.perform(asAdmin(get("/admin/products/999")))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		patchJson("/admin/products/999", """
				{ "name": "x" }
				""")
			.andExpect(status().isNotFound());
	}

	// ───────────── 規格 ─────────────

	@Test
	void createVariant() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "DRAFT");

		postJson("/admin/products/" + id + "/variants", """
				{ "sku": "TEE-M", "name": "M / 黑色", "price": 490 }
				""")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sku").value("TEE-M"))
			.andExpect(jsonPath("$.stock").value(0))
			.andExpect(jsonPath("$.active").value(true))
			.andExpect(jsonPath("$.version").value(0));

		// 後台詳細頁看得到，停用的規格也會列出
		mvc.perform(asAdmin(get("/admin/products/" + id)))
			.andExpect(jsonPath("$.variants[*].sku", contains("TEE-M")));
	}

	@Test
	void createVariantChecksSkuAndProduct() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "DRAFT");
		variant(id, "TEE-M", 500, 3, true);

		postJson("/admin/products/" + id + "/variants", """
				{ "sku": "TEE-M", "name": "M", "price": 490 }
				""")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SKU_TAKEN"));
		postJson("/admin/products/999/variants", """
				{ "sku": "NEW", "name": "M", "price": 490 }
				""")
			.andExpect(status().isNotFound());
		postJson("/admin/products/" + id + "/variants", """
				{ "sku": "NEG", "name": "M", "price": -1 }
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("price"));
	}

	@Test
	void updateVariantWithCurrentVersion() throws Exception {
		long variantId = variant(product("黑色 T 恤", "black-tee", "DRAFT"), "TEE-M", 500, 3, true);

		patchJson("/admin/variants/" + variantId, """
				{ "version": 0, "price": 450, "stock": 10 }
				""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.price").value(450))
			.andExpect(jsonPath("$.stock").value(10))
			.andExpect(jsonPath("$.name").value("TEE-M"))
			// 每次修改 version 加 1，下次修改要帶新的值
			.andExpect(jsonPath("$.version").value(1));
	}

	@Test
	void updateVariantWithStaleVersionIsConflict() throws Exception {
		long variantId = variant(product("黑色 T 恤", "black-tee", "DRAFT"), "TEE-M", 500, 3, true);
		patchJson("/admin/variants/" + variantId, """
				{ "version": 0, "stock": 5 }
				""")
			.andExpect(status().isOk());

		// 另一個管理員手上還是 version 0 的舊資料
		patchJson("/admin/variants/" + variantId, """
				{ "version": 0, "stock": 99 }
				""")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

		// 沒有被改掉
		assertThat(jdbc.queryForObject("SELECT stock FROM product_variants WHERE id = ?", Integer.class, variantId))
			.isEqualTo(5);
	}

	@Test
	void updateVariantNeedsVersionAndAField() throws Exception {
		long variantId = variant(product("黑色 T 恤", "black-tee", "DRAFT"), "TEE-M", 500, 3, true);

		patchJson("/admin/variants/" + variantId, """
				{ "stock": 5 }
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("version"));
		patchJson("/admin/variants/" + variantId, """
				{ "version": 0 }
				""")
			.andExpect(status().isBadRequest());
		patchJson("/admin/variants/999", """
				{ "version": 0, "stock": 1 }
				""")
			.andExpect(status().isNotFound());
	}

	@Test
	void deactivatedVariantDisappearsFromStorefront() throws Exception {
		long id = product("黑色 T 恤", "black-tee", "ACTIVE");
		variant(id, "TEE-M", 500, 3, true);
		long large = variant(id, "TEE-L", 100, 3, true);

		patchJson("/admin/variants/" + large, """
				{ "version": 0, "active": false }
				""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.active").value(false));

		mvc.perform(get("/products/black-tee"))
			.andExpect(jsonPath("$.variants[*].sku", contains("TEE-M")));
	}

	// ───────────── 列表 ─────────────

	@Test
	void listIncludesEveryStatusAndSummarizesVariants() throws Exception {
		long tee = product("黑色 T 恤", "black-tee", "ACTIVE", "2026-01-01T00:00:00Z");
		variant(tee, "TEE-M", 500, 3, true);
		variant(tee, "TEE-L", 500, 4, true);
		variant(tee, "TEE-XL", 500, 100, false); // 停用的不算進庫存加總
		image(tee, "https://img.example/b.jpg", 2);
		image(tee, "https://img.example/a.jpg", 1);
		product("草稿", "draft", "DRAFT", "2026-01-02T00:00:00Z"); // 還沒有任何規格

		mvc.perform(asAdmin(get("/admin/products")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.page.totalElements").value(2))
			// 最近修改的在前
			.andExpect(jsonPath("$.content[*].slug", contains("draft", "black-tee")))
			.andExpect(jsonPath("$.content[0].variantCount").value(0))
			.andExpect(jsonPath("$.content[0].totalStock").value(0))
			.andExpect(jsonPath("$.content[0].coverImageUrl", nullValue()))
			.andExpect(jsonPath("$.content[1].status").value("ACTIVE"))
			.andExpect(jsonPath("$.content[1].variantCount").value(3))
			.andExpect(jsonPath("$.content[1].totalStock").value(7))
			.andExpect(jsonPath("$.content[1].coverImageUrl").value("https://img.example/a.jpg"))
			.andExpect(jsonPath("$.content[1].updatedAt").isNotEmpty());
	}

	@Test
	void listFiltersByStatusAndSearchesNameOrSku() throws Exception {
		long tee = product("黑色 T 恤", "black-tee", "ACTIVE", "2026-01-01T00:00:00Z");
		variant(tee, "TEE-M", 500, 3, true);
		long cap = product("帽子", "cap", "DRAFT", "2026-01-02T00:00:00Z");
		variant(cap, "CAP-001", 300, 1, true);
		product("舊款 T 恤", "old-tee", "ARCHIVED", "2026-01-03T00:00:00Z");

		mvc.perform(asAdmin(get("/admin/products").param("status", "DRAFT")))
			.andExpect(jsonPath("$.content[*].slug", contains("cap")));
		mvc.perform(asAdmin(get("/admin/products").param("q", "t 恤")))
			.andExpect(jsonPath("$.content[*].slug", contains("old-tee", "black-tee")));
		// 用 SKU 搜尋，不分大小寫
		mvc.perform(asAdmin(get("/admin/products").param("q", "cap-0")))
			.andExpect(jsonPath("$.content[*].slug", contains("cap")));
		mvc.perform(asAdmin(get("/admin/products").param("q", "t 恤").param("status", "ARCHIVED")))
			.andExpect(jsonPath("$.content[*].slug", contains("old-tee")));
		mvc.perform(asAdmin(get("/admin/products").param("status", "SOLD_OUT")))
			.andExpect(status().isBadRequest());
	}

	@Test
	void newProductAppearsFirstInList() throws Exception {
		product("舊商品", "old", "DRAFT", "2026-01-01T00:00:00Z");
		postJson("/admin/products", """
				{ "name": "新商品", "slug": "new" }
				""")
			.andExpect(status().isCreated());

		mvc.perform(asAdmin(get("/admin/products")))
			.andExpect(jsonPath("$.content[*].slug", contains("new", "old")))
			.andExpect(jsonPath("$.content[0].id", greaterThan(1)));
	}

	// ───────────── 小工具 ─────────────

	/**
	 * /admin/** 限 ADMIN（SecurityConfig）：user(...).roles("ADMIN") 模擬已登入的管理員。權限本身在 SecurityConfigTests
	 * 測，這裡只測商品邏輯。
	 *
	 * <p>
	 * CSRF 照真正前端的做法：先打一次 API 拿 XSRF-TOKEN cookie，再把值放進 X-XSRF-TOKEN header。 不用 Spring Security 的
	 * csrf() 測試工具：它會把共用測試環境裡的 CSRF 設定換成假的，之後跑的 SecurityConfigTests 就拿不到 cookie。
	 */
	private MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder request) throws Exception {
		Cookie token = mvc.perform(get("/products")).andReturn().getResponse().getCookie("XSRF-TOKEN");
		return request.with(user("admin@example.com").roles("ADMIN"))
			.cookie(token)
			.header("X-XSRF-TOKEN", token.getValue());
	}

	private ResultActions postJson(String url, String json) throws Exception {
		return mvc.perform(asAdmin(post(url).contentType(MediaType.APPLICATION_JSON).content(json)));
	}

	private ResultActions patchJson(String url, String json) throws Exception {
		return mvc.perform(asAdmin(patch(url).contentType(MediaType.APPLICATION_JSON).content(json)));
	}

	private long product(String name, String slug, String status) {
		return product(name, slug, status, "2026-01-01T00:00:00Z");
	}

	/** created_at、updated_at 都設成指定時間，方便測排序 */
	private long product(String name, String slug, String status, String time) {
		Timestamp ts = Timestamp.from(Instant.parse(time));
		return jdbc.queryForObject("""
				INSERT INTO products (name, slug, description, status, created_at, updated_at)
				VALUES (?, ?, '純棉', ?, ?, ?) RETURNING id
				""", Long.class, name, slug, status, ts, ts);
	}

	private long variant(long productId, String sku, int price, int stock, boolean active) {
		return jdbc.queryForObject("""
				INSERT INTO product_variants (product_id, sku, name, price, stock, active)
				VALUES (?, ?, ?, ?, ?, ?) RETURNING id
				""", Long.class, productId, sku, sku, price, stock, active);
	}

	private void image(long productId, String url, int sortOrder) {
		jdbc.update("INSERT INTO product_images (product_id, url, alt, sort_order) VALUES (?, ?, '', ?)", productId,
				url, sortOrder);
	}

}
