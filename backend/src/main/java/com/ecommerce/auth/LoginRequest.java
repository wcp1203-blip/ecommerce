package com.ecommerce.auth;

import jakarta.validation.constraints.NotBlank;

/** 登入請求，對應 openapi.yaml 的 LoginRequest。只檢查有沒有填，格式對不對都一律回「帳號或密碼錯誤」。 */
record LoginRequest(@NotBlank String email, @NotBlank String password) {
}
