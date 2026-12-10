package com.ecommerce.product;

import java.time.Instant;

/** 對應 openapi.yaml 的 AdminProductSummary：後台商品列表的一列 */
record AdminProductSummaryResponse(Long id, String slug, String name, ProductStatus status, String coverImageUrl,
		int variantCount, int totalStock, Instant updatedAt) {
}
