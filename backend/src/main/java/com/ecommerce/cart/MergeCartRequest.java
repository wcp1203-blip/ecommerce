package com.ecommerce.cart;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * POST /cart/merge 的 body。最多 50 筆（openapi.yaml 的 maxItems），避免一次送太多。
 * {@code List<@Valid @NotNull CartItemInput>}：清單裡每一筆也要檢查，不能是 null。
 */
record MergeCartRequest(@NotNull @Size(max = 50) List<@Valid @NotNull CartItemInput> items) {
}
