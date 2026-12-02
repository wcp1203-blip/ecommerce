package com.ecommerce.product;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.ecommerce.TestcontainersConfiguration;

/**
 * 商品 API 整合測試：從 HTTP 請求一路打到真的 PostgreSQL（Testcontainers 開的臨時資料庫）。
 * 每個測試前清空商品資料表，再用 SQL 塞入測試資料。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProductApiTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void cleanDatabase() {
		// CASCADE：連同參照 products 的規格、圖片等資料表一起清空；RESTART IDENTITY：id 從 1 重新開始
		jdbc.execute("TRUNCATE products RESTART IDENTITY CASCADE");
	}

	// ───────────── 商品列表 ─────────────

	@Test
	void listShowsOnlyActiveProductsWithActiveVariants() throws Exception {
		long tee = product("黑色 T 恤", "black-tee", "純棉", "ACTIVE", "2026-01-01T00:00:00Z");
		variant(tee, "TEE-M", 500, 0, true);
		variant(tee, "TEE-L", 300, 2, true);
		variant(tee, "TEE-XL", 100, 5, false); // 停用的規格不算進價格
		image(tee, "https://img.example/b.jpg", 2);
		image(tee, "https://img.example/a.jpg", 1); // sortOrder 最小，是封面

		long soldOut = product("帽子", "cap", "", "ACTIVE", "2026-01-02T00:00:00Z");
		variant(soldOut, "CAP", 800, 0, true); // 全部售完，沒有圖片

		long draft = product("草稿商品", "draft", "", "DRAFT", "2026-01-03T00:00:00Z");
		variant(draft, "DRAFT", 100, 1, true);

		long noActiveVariant = product("沒有啟用規格", "no-variant", "", "ACTIVE", "2026-01-04T00:00:00Z");
		variant(noActiveVariant, "NV", 100, 1, false);

		mvc.perform(get("/products"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.page.totalElements").value(2))
			.andExpect(jsonPath("$.page.number").value(0))
			.andExpect(jsonPath("$.page.size").value(20))
			// 預設新到舊：帽子比較新
			.andExpect(jsonPath("$.content[*].slug", contains("cap", "black-tee")))
			.andExpect(jsonPath("$.content[0].inStock").value(false))
			.andExpect(jsonPath("$.content[0].coverImage", nullValue()))
			.andExpect(jsonPath("$.content[1].priceMin").value(300))
			.andExpect(jsonPath("$.content[1].priceMax").value(500))
			.andExpect(jsonPath("$.content[1].inStock").value(true))
			.andExpect(jsonPath("$.content[1].coverImage.url").value("https://img.example/a.jpg"));
	}

	@Test
	void searchMatchesNameOrDescriptionIgnoringCase() throws Exception {
		variant(product("Black Tee", "black-tee", "", "ACTIVE", "2026-01-01T00:00:00Z"), "A", 100, 1, true);
		variant(product("帽子", "cap", "適合搭配 tee", "ACTIVE", "2026-01-02T00:00:00Z"), "B", 100, 1, true);
		variant(product("襪子", "socks", "", "ACTIVE", "2026-01-03T00:00:00Z"), "C", 100, 1, true);

		mvc.perform(get("/products").param("q", "TEE"))
			.andExpect(jsonPath("$.content[*].slug", contains("cap", "black-tee")));
	}

	@Test
	void searchTreatsLikeWildcardsAsPlainText() throws Exception {
		variant(product("100% 純棉", "cotton", "", "ACTIVE", "2026-01-01T00:00:00Z"), "A", 100, 1, true);
		variant(product("1000 元福袋", "lucky-bag", "", "ACTIVE", "2026-01-02T00:00:00Z"), "B", 100, 1, true);

		// 沒跳脫的話「%」會變成萬用字元，連「1000 元福袋」也會被搜到
		mvc.perform(get("/products").param("q", "100%"))
			.andExpect(jsonPath("$.content[*].slug", contains("cotton")));
	}

	@Test
	void sortByPrice() throws Exception {
		variant(product("中", "mid", "", "ACTIVE", "2026-01-01T00:00:00Z"), "A", 500, 1, true);
		variant(product("便宜", "cheap", "", "ACTIVE", "2026-01-02T00:00:00Z"), "B", 100, 1, true);
		variant(product("貴", "expensive", "", "ACTIVE", "2026-01-03T00:00:00Z"), "C", 900, 1, true);

		mvc.perform(get("/products").param("sort", "price_asc"))
			.andExpect(jsonPath("$.content[*].slug", contains("cheap", "mid", "expensive")));
		mvc.perform(get("/products").param("sort", "price_desc"))
			.andExpect(jsonPath("$.content[*].slug", contains("expensive", "mid", "cheap")));
	}

	@Test
	void pagination() throws Exception {
		variant(product("一", "one", "", "ACTIVE", "2026-01-01T00:00:00Z"), "A", 100, 1, true);
		variant(product("二", "two", "", "ACTIVE", "2026-01-02T00:00:00Z"), "B", 100, 1, true);
		variant(product("三", "three", "", "ACTIVE", "2026-01-03T00:00:00Z"), "C", 100, 1, true);

		mvc.perform(get("/products").param("page", "1").param("size", "2"))
			.andExpect(jsonPath("$.content[*].slug", contains("one")))
			.andExpect(jsonPath("$.page.totalElements").value(3))
			.andExpect(jsonPath("$.page.totalPages").value(2))
			.andExpect(jsonPath("$.page.number").value(1));
	}

	@Test
	void invalidParametersAreValidationErrors() throws Exception {
		mvc.perform(get("/products").param("size", "0"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		mvc.perform(get("/products").param("size", "101"))
			.andExpect(status().isBadRequest());
		mvc.perform(get("/products").param("sort", "cheapest"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("sort"));
		mvc.perform(get("/products").param("page", "abc"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	// ───────────── 商品詳細頁 ─────────────

	@Test
	void detailShowsActiveVariantsAndSortedImages() throws Exception {
		long tee = product("黑色 T 恤", "black-tee", "純棉\n可機洗", "ACTIVE", "2026-01-01T00:00:00Z");
		variant(tee, "TEE-M", 500, 3, true);
		variant(tee, "TEE-L", 500, 0, false);
		image(tee, "https://img.example/b.jpg", 2);
		image(tee, "https://img.example/a.jpg", 1);

		mvc.perform(get("/products/black-tee"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("黑色 T 恤"))
			.andExpect(jsonPath("$.description").value("純棉\n可機洗"))
			.andExpect(jsonPath("$.variants[*].sku", contains("TEE-M")))
			.andExpect(jsonPath("$.variants[0].price").value(500))
			.andExpect(jsonPath("$.variants[0].stock").value(3))
			.andExpect(jsonPath("$.images[*].url", contains("https://img.example/a.jpg", "https://img.example/b.jpg")))
			// 內部欄位不能出現在回應裡
			.andExpect(jsonPath("$.status").doesNotExist())
			.andExpect(jsonPath("$.variants[0].version").doesNotExist());
	}

	@Test
	void detailOfDraftOrMissingProductIsNotFound() throws Exception {
		variant(product("草稿", "draft-item", "", "DRAFT", "2026-01-01T00:00:00Z"), "A", 100, 1, true);

		mvc.perform(get("/products/draft-item"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		mvc.perform(get("/products/no-such-product"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void detailWithInvalidSlugIsValidationError() throws Exception {
		mvc.perform(get("/products/Bad_Slug"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	// ───────────── 塞測試資料的小工具 ─────────────

	private long product(String name, String slug, String description, String status, String createdAt) {
		return jdbc.queryForObject("""
				INSERT INTO products (name, slug, description, status, created_at)
				VALUES (?, ?, ?, ?, ?) RETURNING id
				""", Long.class, name, slug, description, status, Timestamp.from(Instant.parse(createdAt)));
	}

	private void variant(long productId, String sku, int price, int stock, boolean active) {
		jdbc.update("""
				INSERT INTO product_variants (product_id, sku, name, price, stock, active)
				VALUES (?, ?, ?, ?, ?, ?)
				""", productId, sku, sku, price, stock, active);
	}

	private void image(long productId, String url, int sortOrder) {
		jdbc.update("INSERT INTO product_images (product_id, url, alt, sort_order) VALUES (?, ?, '', ?)",
				productId, url, sortOrder);
	}

}
