package com.ecommerce.product;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

	/**
	 * 每個商品排序第一的圖片（封面），key 是商品 id；沒有圖片的商品不在 Map 裡。前台、後台列表共用。
	 * 介面裡的 default 方法可以有實作，用來組合上面的查詢。
	 */
	default Map<Long, ProductImage> findCovers(Collection<Long> productIds) {
		if (productIds.isEmpty()) {
			return Map.of();
		}
		Map<Long, ProductImage> covers = new HashMap<>();
		// 查詢結果已依商品、sortOrder 排好，所以每個商品第一次遇到的就是封面
		for (ProductImage image : findByProductIdsOrdered(productIds)) {
			covers.putIfAbsent(image.getProduct().getId(), image);
		}
		return covers;
	}

}
