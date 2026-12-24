package com.ecommerce.cart;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** PUT /cart/items/{variantId} 的 body：{"quantity": 3} */
record QuantityInput(@NotNull @Min(1) @Max(CartService.MAX_QUANTITY) Integer quantity) {
}
