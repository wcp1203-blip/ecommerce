package com.ecommerce.product;

import org.springframework.data.jpa.repository.JpaRepository;

interface ProductVariantRepository extends JpaRepository<ProductVariant, Long> {

	/** 方法名稱產生查詢：SELECT ... WHERE sku = ? 有沒有資料 */
	boolean existsBySku(String sku);

}
