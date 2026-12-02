package com.ecommerce.product;

import java.time.Instant;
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

	/** 由資料庫預設值 now() 填入，Java 不寫入 */
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	/** 後台改商品時（#11）再處理更新 */
	@Column(name = "updated_at", insertable = false, updatable = false)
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

}
