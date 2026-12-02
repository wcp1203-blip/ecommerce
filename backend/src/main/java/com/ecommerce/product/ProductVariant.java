package com.ecommerce.product;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** 商品規格（例如「M / 黑色」），各自有價格和庫存。對應 product_variants 資料表。 */
@Entity
@Table(name = "product_variants")
public class ProductVariant {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** 多個規格屬於同一個商品。LAZY：用到時才去查商品，避免多餘的查詢 */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "product_id")
	private Product product;

	private String sku;

	private String name;

	/** 新台幣元，整數 */
	private int price;

	private int stock;

	/** 樂觀鎖：後台改規格時（#11）用來偵測「別人先改過了」 */
	@Version
	private int version;

	/** false = 停用，前台不顯示、不能下單 */
	private boolean active;

	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	protected ProductVariant() {
	}

	public Long getId() {
		return id;
	}

	public Product getProduct() {
		return product;
	}

	public String getSku() {
		return sku;
	}

	public String getName() {
		return name;
	}

	public int getPrice() {
		return price;
	}

	public int getStock() {
		return stock;
	}

	public int getVersion() {
		return version;
	}

	public boolean isActive() {
		return active;
	}

}
