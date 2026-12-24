package com.ecommerce.cart;

import com.ecommerce.auth.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 會員購物車 API（openapi.yaml 的 Cart 標籤，#10）。全部要登入：SecurityConfig 沒有開放 /cart，沒登入會回 401。
 *
 * <p>
 * {@code @AuthenticationPrincipal}：Spring Security 把「現在登入的是誰」直接傳進來，
 * 只操作自己的購物車，網址上不用（也不能）指定是誰的。
 *
 * <p>
 * 每個修改 API 都回傳更新後的整台購物車，前端不用再呼叫一次 GET /cart。
 */
@RestController
@RequestMapping("/cart")
class CartController {

	private final CartService cartService;

	CartController(CartService cartService) {
		this.cartService = cartService;
	}

	@GetMapping
	CartResponse getCart(@AuthenticationPrincipal AuthenticatedUser me) {
		return cartService.getCart(me.id());
	}

	/** 已經有同一個規格時數量相加 */
	@PostMapping("/items")
	CartResponse addItem(@AuthenticationPrincipal AuthenticatedUser me, @Valid @RequestBody CartItemInput input) {
		return cartService.addItem(me.id(), input.variantId(), input.quantity());
	}

	/** 把數量改成指定的值（不是相加） */
	@PutMapping("/items/{variantId}")
	CartResponse setQuantity(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable @Min(1) long variantId,
			@Valid @RequestBody QuantityInput input) {
		return cartService.setQuantity(me.id(), variantId, input.quantity());
	}

	/** 本來就不在購物車也回 200，前端重複按刪除不會出錯 */
	@DeleteMapping("/items/{variantId}")
	CartResponse removeItem(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable @Min(1) long variantId) {
		return cartService.removeItem(me.id(), variantId);
	}

	/** 登入後把 localStorage 的訪客購物車併進來 */
	@PostMapping("/merge")
	CartResponse merge(@AuthenticationPrincipal AuthenticatedUser me, @Valid @RequestBody MergeCartRequest request) {
		return cartService.merge(me.id(), request.items());
	}

}
