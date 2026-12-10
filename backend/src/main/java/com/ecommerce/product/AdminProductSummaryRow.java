package com.ecommerce.product;

import java.time.Instant;

/**
 * 後台列表查詢的結果（見 ProductRepository.findAdminSummaries）。
 * COUNT 在 JPQL 裡是 Long、SUM 是 Long，所以這裡用 long 接，轉成回應時再轉 int。
 */
record AdminProductSummaryRow(Long id, String slug, String name, ProductStatus status, long variantCount,
		long totalStock, Instant updatedAt) {
}
