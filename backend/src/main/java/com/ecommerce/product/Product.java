package com.ecommerce.product;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** 商品主檔，對應 products 資料表。價格和庫存在 {@link ProductVariant}（每個規格各自有）。 */
@Entity
@Table(name = "products")
public class Product {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private String name;

	/** 網址用的代稱，例如 /products/black-tee */
	private String slug;

	private String description;

	@Enumerated(EnumType.STRING)
	private ProductStatus status;

	/** 新增時由 onCreate() 填入，之後不再改（updatable = false） */
	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	/** 新增、修改時由 onCreate()／onUpdate() 填入 */
	@Column(name = "updated_at")
	private Instant updatedAt;

	/** 一個商品有多個規格。mappedBy 指向 ProductVariant.product：外鍵 product_id 在對方的表上 */
	@OneToMany(mappedBy = "product")
	@OrderBy("id")
	private List<ProductVariant> variants = new ArrayList<>();

	@OneToMany(mappedBy = "product")
	@OrderBy("sortOrder, id")
	private List<ProductImage> images = new ArrayList<>();

	/** JPA 需要一個沒有參數的建構子來建立物件；protected 讓其他程式不要直接 new 空的商品 */
	protected Product() {
	}

	/** 後台新增商品（#11）。新商品一律是草稿，規格和圖片建好後再上架。 */
	Product(String name, String slug, String description) {
		this.name = name;
		this.slug = slug;
		this.description = description;
		this.status = ProductStatus.DRAFT;
	}

	/**
	 * JPA 的生命週期回呼：INSERT 之前自動呼叫。
	 * 時間截到微秒，和 PostgreSQL timestamptz 的精度一致，回給前端的值才會和之後從資料庫讀到的一樣。
	 */
	@PrePersist
	void onCreate() {
		createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		updatedAt = createdAt;
	}

	/** UPDATE 之前自動呼叫。欄位沒有任何變動時 JPA 不會 UPDATE，這裡也就不會被呼叫。 */
	@PreUpdate
	void onUpdate() {
		updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	public Long getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public String getSlug() {
		return slug;
	}

	public String getDescription() {
		return description;
	}

	public ProductStatus getStatus() {
		return status;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public List<ProductVariant> getVariants() {
		return variants;
	}

	public List<ProductImage> getImages() {
		return images;
	}

	// 以下 setter 不加 public：只有同一個 package 的 service 能改商品，其他地方只能讀

	void setName(String name) {
		this.name = name;
	}

	void setSlug(String slug) {
		this.slug = slug;
	}

	void setDescription(String description) {
		this.description = description;
	}

	void setStatus(ProductStatus status) {
		this.status = status;
	}

}
