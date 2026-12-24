package com.ecommerce.cart;

import com.ecommerce.product.ProductStatus;

/** {@link CartRepository#findLines(long)} 查出來的一列，還沒有圖片 */
record CartLineRow(Long variantId, Long productId, String productSlug, String productName, String variantName,
		String sku, int unitPrice, int quantity, int stock, boolean variantActive, ProductStatus productStatus) {
}
