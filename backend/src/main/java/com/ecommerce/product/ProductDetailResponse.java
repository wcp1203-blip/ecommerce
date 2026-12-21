package com.ecommerce.product;

import java.util.List;

/** 對應 openapi.yaml 的 ProductDetail（商品詳細頁） */
public record ProductDetailResponse(Long id, String slug, String name, String description,
		List<ProductImageResponse> images, List<ProductVariantResponse> variants) {
}
