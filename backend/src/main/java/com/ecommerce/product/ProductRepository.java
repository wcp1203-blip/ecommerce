package com.ecommerce.product;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 商品的資料存取。只要寫介面，Spring Data JPA 會在啟動時自動產生實作。
 * 繼承 JpaRepository 後就有 findById、findAll、save 等基本方法。
 */
interface ProductRepository extends JpaRepository<Product, Long> {

	/** Spring 從方法名稱產生查詢：WHERE slug = ? AND status = ? */
	Optional<Product> findBySlugAndStatus(String slug, ProductStatus status);

	/**
	 * 前台商品列表：只列 ACTIVE、且至少有一個啟用中規格的商品。
	 *
	 * <ul>
	 * <li>JOIN p.variants v ＋ v.active = true：只看啟用中的規格</li>
	 * <li>GROUP BY p：每個商品彙總成一列，MIN／MAX 算出價格區間</li>
	 * <li>MAX(CASE WHEN v.stock > 0 THEN 1 ELSE 0 END)：只要有一個規格有庫存就是 1</li>
	 * <li>pattern：搜尋字串，已轉小寫並跳脫 % 和 _（見 ProductService），沒搜尋時是 "%"（全部符合）</li>
	 * <li>ORDER BY：依 sort 參數決定。CASE 不符合時是 NULL，等於沒有作用，最後都用新到舊、id 排序，
	 * 讓相同價格的商品順序固定，換頁時不會重複或漏掉</li>
	 * </ul>
	 *
	 * 分頁時 Spring 需要知道總筆數，GROUP BY 的查詢不能自動算，所以另外寫 countQuery。
	 */
	@Query(value = """
			SELECT new com.ecommerce.product.ProductSummaryRow(
			    p.id, p.slug, p.name,
			    MIN(v.price), MAX(v.price),
			    MAX(CASE WHEN v.stock > 0 THEN 1 ELSE 0 END))
			FROM Product p JOIN p.variants v
			WHERE p.status = com.ecommerce.product.ProductStatus.ACTIVE
			  AND v.active = true
			  AND (LOWER(p.name) LIKE :pattern ESCAPE '!' OR LOWER(p.description) LIKE :pattern ESCAPE '!')
			GROUP BY p.id, p.slug, p.name, p.createdAt
			ORDER BY
			  CASE WHEN :sort = 'price_asc' THEN MIN(v.price) END ASC,
			  CASE WHEN :sort = 'price_desc' THEN MIN(v.price) END DESC,
			  p.createdAt DESC,
			  p.id DESC
			""", countQuery = """
			SELECT COUNT(DISTINCT p.id)
			FROM Product p JOIN p.variants v
			WHERE p.status = com.ecommerce.product.ProductStatus.ACTIVE
			  AND v.active = true
			  AND (LOWER(p.name) LIKE :pattern ESCAPE '!' OR LOWER(p.description) LIKE :pattern ESCAPE '!')
			""")
	Page<ProductSummaryRow> findActiveSummaries(@Param("pattern") String pattern, @Param("sort") String sort,
			Pageable pageable);

	/**
	 * 指定 id 的上架商品摘要（熱門排行用，#41）。條件和前台列表一樣：ACTIVE、至少一個啟用中規格。
	 * 順序不保證，呼叫端自己排。
	 */
	@Query("""
			SELECT new com.ecommerce.product.ProductSummaryRow(
			    p.id, p.slug, p.name,
			    MIN(v.price), MAX(v.price),
			    MAX(CASE WHEN v.stock > 0 THEN 1 ELSE 0 END))
			FROM Product p JOIN p.variants v
			WHERE p.id IN :ids AND p.status = com.ecommerce.product.ProductStatus.ACTIVE AND v.active = true
			GROUP BY p.id, p.slug, p.name
			""")
	List<ProductSummaryRow> findActiveSummariesByIds(@Param("ids") Collection<Long> ids);

	/**
	 * 後台商品列表：包含草稿、封存，也包含還沒有任何規格的商品。
	 *
	 * <ul>
	 * <li>LEFT JOIN：沒有規格的商品也要列出來（一般 JOIN 會把它們漏掉），這時 v 是 NULL，COUNT(v) 是 0、SUM 是 NULL，
	 * 所以用 COALESCE 把 NULL 換成 0</li>
	 * <li>statuses：要列哪些狀態。不篩選時傳入全部狀態，避免「參數是 NULL」的寫法在 PostgreSQL 上判斷不出型別</li>
	 * <li>搜尋比對商品名稱，或「任何一個規格的 SKU」（EXISTS 子查詢）</li>
	 * <li>最近修改的在前</li>
	 * </ul>
	 */
	@Query(value = """
			SELECT new com.ecommerce.product.AdminProductSummaryRow(
			    p.id, p.slug, p.name, p.status,
			    COUNT(v),
			    COALESCE(SUM(CASE WHEN v.active = true THEN v.stock ELSE 0 END), 0L),
			    p.updatedAt)
			FROM Product p LEFT JOIN p.variants v
			WHERE p.status IN :statuses
			  AND (LOWER(p.name) LIKE :pattern ESCAPE '!'
			       OR EXISTS (SELECT 1 FROM ProductVariant sv
			                  WHERE sv.product = p AND LOWER(sv.sku) LIKE :pattern ESCAPE '!'))
			GROUP BY p.id, p.slug, p.name, p.status, p.updatedAt
			ORDER BY p.updatedAt DESC, p.id DESC
			""", countQuery = """
			SELECT COUNT(p)
			FROM Product p
			WHERE p.status IN :statuses
			  AND (LOWER(p.name) LIKE :pattern ESCAPE '!'
			       OR EXISTS (SELECT 1 FROM ProductVariant sv
			                  WHERE sv.product = p AND LOWER(sv.sku) LIKE :pattern ESCAPE '!'))
			""")
	Page<AdminProductSummaryRow> findAdminSummaries(@Param("pattern") String pattern,
			@Param("statuses") Collection<ProductStatus> statuses, Pageable pageable);

	/** 新增商品前檢查 slug 有沒有被用過 */
	boolean existsBySlug(String slug);

	/** 修改 slug 時檢查：有沒有「別的商品」用了這個 slug */
	boolean existsBySlugAndIdNot(String slug, Long id);

}
