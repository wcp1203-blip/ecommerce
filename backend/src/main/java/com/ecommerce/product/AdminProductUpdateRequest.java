package com.ecommerce.product;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 修改商品的請求內容（openapi.yaml 的 AdminProductUpdate），PATCH：只送要改的欄位。
 * 沒送的欄位是 null，代表「不改」。@Size、@Pattern 遇到 null 會直接通過，所以只檢查有送的欄位。
 */
record AdminProductUpdateRequest(
		@Size(min = 1, max = 100) String name,
		@Size(max = 100) @Pattern(regexp = AdminProductCreateRequest.SLUG_PATTERN) String slug,
		@Size(max = 5000) String description,
		ProductStatus status) {

	/** openapi.yaml 的 minProperties: 1。方法名稱要用 is 開頭，Validation 才會把它當成要檢查的屬性 */
	@AssertTrue(message = "至少要改一個欄位")
	boolean isAnyFieldPresent() {
		return name != null || slug != null || description != null || status != null;
	}

}
