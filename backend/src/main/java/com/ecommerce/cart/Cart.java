package com.ecommerce.cart;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 會員的購物車，一個會員最多一台（carts.user_id 是 UNIQUE）。對應 carts 資料表。
 *
 * <p>
 * 購物車本身只記「是誰的」，品項在 {@link CartItem}。這裡不建立購物車：
 * 建立用 {@link CartRepository#createIfMissing(long)}，避免兩個請求同時建立而撞到 UNIQUE。
 */
@Entity
@Table(name = "carts")
class Cart {

	@Id
	private Long id;

	@Column(name = "user_id", updatable = false)
	private Long userId;

	@Column(name = "updated_at")
	private Instant updatedAt;

	protected Cart() {
	}

	Long getId() {
		return id;
	}

	/** 購物車內容有變動時呼叫，之後可以用 updated_at 清掉很久沒動的購物車 */
	void touch() {
		updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

}
