package com.ecommerce.product;

/**
 * 商品列表查詢的一列結果（只在後端內部用）。由 {@link ProductRepository#findActiveSummaries} 的
 * JPQL「SELECT new ...」直接建立，不經過 Entity。
 *
 * @param inStockFlag 1 = 至少一個啟用中規格有庫存，0 = 全部售完（SQL 的 MAX 不能用在 boolean，所以用數字）
 */
record ProductSummaryRow(Long id, String slug, String name, Integer priceMin, Integer priceMax,
		Integer inStockFlag) {

	boolean inStock() {
		return inStockFlag != null && inStockFlag > 0;
	}

}
