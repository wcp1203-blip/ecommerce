package com.ecommerce.product;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 修改規格的請求內容（openapi.yaml 的 AdminVariantUpdate），PATCH：只送要改的欄位，但一定要帶 version。
 * 用 Integer、Boolean（物件）而不是 int、boolean，才能用 null 表示「沒送」。
 */
record AdminVariantUpdateRequest(
		@NotNull Integer version,
		@Size(min = 1, max = 50) String sku,
		@Size(min = 1, max = 50) String name,
		@Min(0) Integer price,
		@Min(0) Integer stock,
		Boolean active) {

	/** openapi.yaml 的 minProperties: 2：除了 version 以外至少要改一個欄位 */
	@AssertTrue(message = "至少要改一個欄位")
	boolean isAnyFieldPresent() {
		return sku != null || name != null || price != null || stock != null || active != null;
	}

}
