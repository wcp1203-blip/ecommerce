package com.ecommerce.product;

import java.time.Instant;
import java.util.List;

/** 對應 openapi.yaml 的 AdminProduct：後台商品詳細，包含草稿、停用的規格。 */
record AdminProductResponse(Long id, String slug, String name, String description, ProductStatus status,
		List<ProductImageResponse> images, List<AdminVariantResponse> variants, Instant createdAt,
		Instant updatedAt) {

	/** 會讀 getImages()、getVariants()（lazy loading），要在 @Transactional 裡呼叫 */
	static AdminProductResponse from(Product product) {
		return new AdminProductResponse(product.getId(), product.getSlug(), product.getName(),
				product.getDescription(), product.getStatus(),
				product.getImages().stream().map(ProductImageResponse::from).toList(),
				product.getVariants().stream().map(AdminVariantResponse::from).toList(), product.getCreatedAt(),
				product.getUpdatedAt());
	}

}
