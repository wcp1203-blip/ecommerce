package com.ecommerce.cart;

import com.ecommerce.product.ProductStatus;

/** 加入購物車前要檢查的規格狀態 */
record VariantState(Long variantId, int stock, boolean active, ProductStatus productStatus) {

	/** 前台看得到這個商品（商品上架中）。看不到的當作不存在，回 404 */
	boolean visible() {
		return productStatus == ProductStatus.ACTIVE;
	}

}
