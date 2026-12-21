package com.ecommerce.product;

/** 對應 openapi.yaml 的 ProductImage */
public record ProductImageResponse(Long id, String url, String alt, int sortOrder) {

	static ProductImageResponse from(ProductImage image) {
		return new ProductImageResponse(image.getId(), image.getUrl(), image.getAlt(), image.getSortOrder());
	}

}
