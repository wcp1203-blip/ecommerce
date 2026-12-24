package com.ecommerce.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * 訂單品項：下單當時的品名、規格、SKU、單價快照。對應 order_items 資料表。
 *
 * <p>
 * variantId 只用來取消時回補庫存。規格被刪掉時資料庫會把它設成 NULL（ON DELETE SET NULL），
 * 訂單上的品名、價格還在，不受影響。
 */
@Entity
@Table(name = "order_items")
public class OrderItem {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "order_id", updatable = false)
	private Order order;

	@Column(name = "variant_id", updatable = false)
	private Long variantId;

	@Column(name = "product_name", updatable = false)
	private String productName;

	@Column(name = "variant_name", updatable = false)
	private String variantName;

	@Column(updatable = false)
	private String sku;

	@Column(name = "unit_price", updatable = false)
	private int unitPrice;

	@Column(updatable = false)
	private int quantity;

	protected OrderItem() {
	}

	OrderItem(Order order, Long variantId, String productName, String variantName, String sku, int unitPrice,
			int quantity) {
		this.order = order;
		this.variantId = variantId;
		this.productName = productName;
		this.variantName = variantName;
		this.sku = sku;
		this.unitPrice = unitPrice;
		this.quantity = quantity;
	}

	public Long getVariantId() {
		return variantId;
	}

	public String getProductName() {
		return productName;
	}

	public String getVariantName() {
		return variantName;
	}

	public String getSku() {
		return sku;
	}

	public int getUnitPrice() {
		return unitPrice;
	}

	public int getQuantity() {
		return quantity;
	}

	public int getLineTotal() {
		return unitPrice * quantity;
	}

}
