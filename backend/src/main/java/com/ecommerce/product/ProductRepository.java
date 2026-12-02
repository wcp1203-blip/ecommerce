package com.ecommerce.product;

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

}
