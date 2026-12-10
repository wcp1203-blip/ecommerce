package com.ecommerce.product;

/** 對應 openapi.yaml 的 ProductVariant。不含 version、active 等內部欄位。 */
public record ProductVariantResponse(Long id, String sku, String name, int price, int stock) {

	static ProductVariantResponse from(ProductVariant variant) {
		return new ProductVariantResponse(variant.getId(), variant.getSku(), variant.getName(), variant.getPrice(),
				variant.getStock());
	}

}
