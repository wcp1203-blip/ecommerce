package com.ecommerce.cart;

import java.util.List;

/** openapi.yaml 的 Cart。subtotal 是所有品項 lineTotal 加總，不含運費 */
record CartResponse(List<CartItemResponse> items, int subtotal) {

	static final CartResponse EMPTY = new CartResponse(List.of(), 0);

}
