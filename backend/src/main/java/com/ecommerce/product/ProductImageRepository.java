package com.ecommerce.product;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ProductImageRepository extends JpaRepository<ProductImage, Long> {

	/**
	 * 一次查出多個商品的圖片，依商品、排序排好。
	 * 商品列表用它挑封面：不管一頁有幾個商品都只查一次，避免「每個商品各查一次」的 N+1 問題。
	 */
	@Query("""
			SELECT i FROM ProductImage i
			WHERE i.product.id IN :productIds
			ORDER BY i.product.id, i.sortOrder, i.id
			""")
	List<ProductImage> findByProductIdsOrdered(@Param("productIds") Collection<Long> productIds);

}
