package com.ecommerce.product;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 新增商品的請求內容（openapi.yaml 的 AdminProductCreate）。
 * 欄位上的標註會在進到 controller 之前檢查，不符合就回 400 VALIDATION_FAILED。
 */
record AdminProductCreateRequest(
		@NotNull @Size(min = 1, max = 100) String name,
		@NotNull @Size(max = 100) @Pattern(regexp = AdminProductCreateRequest.SLUG_PATTERN) String slug,
		@Size(max = 5000) String description) {

	/** 小寫英數字，用單一個 - 分隔，例如 black-tee（同 openapi.yaml 的 Slug） */
	static final String SLUG_PATTERN = "^[a-z0-9]+(?:-[a-z0-9]+)*$";

}
