package com.ecommerce.cart;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 購物車裡的一個品項：哪個規格、幾件。對應 cart_items 資料表。
 *
 * <p>
 * 只存 variantId 和數量，不存價格：價格、庫存每次都即時查（openapi.yaml 的 GET /cart 說明），
 * 這樣商品改價後購物車看到的就是新價格。
 *
 * <p>
 * 這裡故意用 Long 存 id，而不是 {@code @ManyToOne ProductVariant}：購物車模組只需要知道「是哪個規格」，
 * 不用把商品模組的物件整個連進來，兩個模組比較不會互相影響。需要商品資料時用 {@link CartRepository} 的查詢 JOIN。
 */
@Entity
@Table(name = "cart_items")
class CartItem {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "cart_id", updatable = false)
	private Long cartId;

	@Column(name = "variant_id", updatable = false)
	private Long variantId;

	private int quantity;

	protected CartItem() {
	}

	CartItem(Long cartId, Long variantId, int quantity) {
		this.cartId = cartId;
		this.variantId = variantId;
		this.quantity = quantity;
	}

	Long getVariantId() {
		return variantId;
	}

	int getQuantity() {
		return quantity;
	}

	/** 改數量。改完不用呼叫 save：交易結束時 JPA 會發現欄位變了，自動 UPDATE（dirty checking） */
	void setQuantity(int quantity) {
		this.quantity = quantity;
	}

}
