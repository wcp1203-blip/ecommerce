package com.ecommerce.cart;

import java.util.List;

import com.ecommerce.product.ProductStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 給訂單模組用的購物車功能（#17）。訂單模組不直接讀寫 carts、cart_items。
 * 都要在建立訂單的 transaction 裡執行（{@code MANDATORY}）。
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class CartCheckout {

	private final CartRepository carts;

	private final CartItemRepository items;

	CartCheckout(CartRepository carts, CartItemRepository items) {
		this.carts = carts;
		this.items = items;
	}

	/**
	 * 鎖住會員的購物車並回傳內容（價格、庫存是現在的值）。沒有購物車回空清單。
	 *
	 * <p>
	 * 鎖到 transaction 結束：使用者連按兩次「下單」時，第二次會等第一次做完，那時購物車已經清空，
	 * 就會回「購物車是空的」，不會用同一台購物車建出兩張訂單。
	 */
	public List<CheckoutLine> lockForCheckout(long userId) {
		return carts.lockByUserId(userId)
			.map(cart -> carts.findLines(cart.getId()).stream().map(CheckoutLine::from).toList())
			.orElse(List.of());
	}

	/** 下單成功後清空購物車 */
	public void clear(long userId) {
		carts.lockByUserId(userId).ifPresent(cart -> {
			items.deleteAllInCart(cart.getId());
			cart.touch();
		});
	}

	/**
	 * 購物車的一個品項。
	 *
	 * @param purchasable 商品上架中、規格啟用中（不看庫存，庫存由扣庫存那一步判斷）
	 */
	public record CheckoutLine(long variantId, String productName, String variantName, String sku, int unitPrice,
			int quantity, int stock, boolean purchasable) {

		static CheckoutLine from(CartLineRow row) {
			return new CheckoutLine(row.variantId(), row.productName(), row.variantName(), row.sku(), row.unitPrice(),
					row.quantity(), row.stock(), row.productStatus() == ProductStatus.ACTIVE && row.variantActive());
		}

	}

}
