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

/** 商品圖片，檔案本身放在 Cloudflare R2（#12），這裡只存網址。對應 product_images 資料表。 */
@Entity
@Table(name = "product_images")
public class ProductImage {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "product_id")
	private Product product;

	private String url;

	/** 圖片替代文字，給螢幕閱讀器和 SEO 用 */
	private String alt;

	/** 數字小的排前面，第一張是封面 */
	@Column(name = "sort_order")
	private int sortOrder;

	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	protected ProductImage() {
	}

	public Long getId() {
		return id;
	}

	public Product getProduct() {
		return product;
	}

	public String getUrl() {
		return url;
	}

	public String getAlt() {
		return alt;
	}

	public int getSortOrder() {
		return sortOrder;
	}

}
