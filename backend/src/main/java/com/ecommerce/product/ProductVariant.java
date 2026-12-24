package com.ecommerce.product;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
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

	/**
	 * 樂觀鎖：JPA 每次 UPDATE 都會把 version 加 1，並在 WHERE 加上「version = 讀到時的值」。
	 * 如果別人在這中間先改過，WHERE 對不到資料，JPA 就丟出 ObjectOptimisticLockingFailureException。
	 */
	@Version
	private int version;

	/** false = 停用，前台不顯示、不能下單 */
	private boolean active;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	protected ProductVariant() {
	}

	/** 後台新增規格（#11），預設啟用 */
	ProductVariant(Product product, String sku, String name, int price, int stock) {
		this.product = product;
		this.sku = sku;
		this.name = name;
		this.price = price;
		this.stock = stock;
		this.active = true;
	}

	/** 同 Product.onCreate()：時間截到微秒，和資料庫精度一致 */
	@PrePersist
	void onCreate() {
		createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		updatedAt = createdAt;
	}

	@PreUpdate
	void onUpdate() {
		updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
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

	// 以下 setter 只給同一個 package 的 service 用

	void setSku(String sku) {
		this.sku = sku;
	}

	void setName(String name) {
		this.name = name;
	}

	void setPrice(int price) {
		this.price = price;
	}

	void setStock(int stock) {
		this.stock = stock;
	}

	void setActive(boolean active) {
		this.active = active;
	}

}
