package com.ecommerce.cart;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * openapi.yaml 的 CartItemInput：加入購物車、合併購物車都用它。
 * 用 Long、Integer 而不是 long、int：前端沒傳時是 null，@NotNull 才抓得到（int 會變成 0）。
 */
record CartItemInput(@NotNull @Min(1) Long variantId, @NotNull @Min(1) @Max(CartService.MAX_QUANTITY) Integer quantity) {
}
