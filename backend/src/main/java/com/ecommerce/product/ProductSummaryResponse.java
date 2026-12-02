package com.ecommerce.product;

/**
 * 對應 openapi.yaml 的 ProductSummary（商品列表的一筆）。
 * priceMin、priceMax、inStock 是從啟用中的規格算出來的，資料表裡沒有這些欄位。
 *
 * @param coverImage 排序第一的圖片，沒有圖時是 null
 */
public record ProductSummaryResponse(Long id, String slug, String name, int priceMin, int priceMax,
		ProductImageResponse coverImage, boolean inStock) {
}
