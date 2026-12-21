package com.ecommerce.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 註冊請求，對應 openapi.yaml 的 RegisterRequest。
 *
 * <p>
 * 刻意<strong>沒有 role 欄位</strong>：請求裡多帶 {@code "role": "ADMIN"} 會被忽略，新會員一律是 CUSTOMER（#138）。
 */
record RegisterRequest(

		@NotBlank @Email @Size(max = 254) String email,

		@NotNull @Size(min = 8, max = 72, message = "密碼要 8 到 72 個字元") @BcryptLength String password,

		@NotBlank @Size(max = 50) String name,

		@Pattern(regexp = "^09\\d{8}$", message = "手機號碼要是 09 開頭的 10 碼數字") String phone) {

	/** 驗證之前先去掉前後空白：使用者複製貼上時常多帶空白，不該因此註冊失敗。 */
	RegisterRequest {
		email = (email == null) ? null : email.strip();
		name = (name == null) ? null : name.strip();
		phone = (phone == null || phone.isBlank()) ? null : phone.strip();
	}

}
