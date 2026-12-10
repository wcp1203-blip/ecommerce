package com.ecommerce.product;

/** 對應 openapi.yaml 的 AdminVariant。和前台不同，後台要看到 active 和 version。 */
record AdminVariantResponse(Long id, String sku, String name, int price, int stock, boolean active, int version) {

	static AdminVariantResponse from(ProductVariant variant) {
		return new AdminVariantResponse(variant.getId(), variant.getSku(), variant.getName(), variant.getPrice(),
				variant.getStock(), variant.isActive(), variant.getVersion());
	}

}
