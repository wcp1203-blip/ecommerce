package com.ecommerce.cart;

/** openapi.yaml 的 CartItem */
record CartItemResponse(Long variantId, String productSlug, String productName, String variantName, String sku,
		String imageUrl, int unitPrice, int quantity, int lineTotal, int stock, boolean available) {
}
