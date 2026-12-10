package com.ecommerce.product;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 新增規格的請求內容（openapi.yaml 的 AdminVariantCreate）。stock 沒送時是 0。 */
record AdminVariantCreateRequest(
		@NotNull @Size(min = 1, max = 50) String sku,
		@NotNull @Size(min = 1, max = 50) String name,
		@NotNull @Min(0) Integer price,
		@Min(0) Integer stock) {
}
