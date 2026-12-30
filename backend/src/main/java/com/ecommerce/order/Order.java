package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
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

/**
 * 訂單。對應 orders 資料表。
 *
 * <p>
 * {@code @Entity(name = "CustomerOrder")}：JPQL 查詢裡用的名字。不用預設的 "Order"，因為 ORDER 是 SQL 關鍵字
 * （ORDER BY），寫在查詢裡容易讓人看不懂，也可能被誤判。資料表名稱還是 orders。
 *
 * <p>
 * 金額都在建立時從資料庫的價格算好存起來（快照），之後商品改價不影響這張訂單。
 */
@Entity(name = "CustomerOrder")
@Table(name = "orders")
public class Order {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "order_no", updatable = false)
	private String orderNo;

	@Column(name = "user_id", updatable = false)
	private Long userId;

	@Enumerated(EnumType.STRING)
	private OrderStatus status;

	private int subtotal;

	@Column(name = "shipping_fee")
	private int shippingFee;

	private int total;

	@Column(name = "recipient_name")
	private String recipientName;

	@Column(name = "recipient_phone")
	private String recipientPhone;

	@Column(name = "recipient_email")
	private String recipientEmail;

	@Column(name = "expires_at")
	private Instant expiresAt;

	@Column(name = "paid_at")
	private Instant paidAt;

	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	/**
	 * 訂單品項。{@code cascade = ALL}：存訂單時品項一起存（不用另外 save 每一筆）。
	 * {@code mappedBy = "order"}：關聯由 OrderItem.order（order_items.order_id）那一邊記錄。
	 */
	@OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
	@OrderBy("id")
	private List<OrderItem> items = new ArrayList<>();

	protected Order() {
	}

	Order(String orderNo, long userId, int shippingFee, String recipientName, String recipientPhone,
			String recipientEmail, Instant expiresAt) {
		this.orderNo = orderNo;
		this.userId = userId;
		this.status = OrderStatus.PENDING_PAYMENT;
		this.shippingFee = shippingFee;
		this.recipientName = recipientName;
		this.recipientPhone = recipientPhone;
		this.recipientEmail = recipientEmail;
		this.expiresAt = expiresAt;
	}

	/** 加一個品項，同時更新小計和總額（資料表的 CHECK 要求 total = subtotal + shipping_fee） */
	void addItem(Long variantId, String productName, String variantName, String sku, int unitPrice, int quantity) {
		items.add(new OrderItem(this, variantId, productName, variantName, sku, unitPrice, quantity));
		subtotal += unitPrice * quantity;
		total = subtotal + shippingFee;
	}

	/** 後台改狀態（#27）。只有呼叫端確認過轉換是允許的才呼叫 */
	void changeStatus(OrderStatus next) {
		status = next;
	}

	/** 取消。只有呼叫端確認過是 PENDING_PAYMENT 才呼叫 */
	void cancel(Instant now) {
		status = OrderStatus.CANCELLED;
		cancelledAt = now;
	}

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

	public String getOrderNo() {
		return orderNo;
	}

	public Long getUserId() {
		return userId;
	}

	public OrderStatus getStatus() {
		return status;
	}

	public int getSubtotal() {
		return subtotal;
	}

	public int getShippingFee() {
		return shippingFee;
	}

	public int getTotal() {
		return total;
	}

	public String getRecipientName() {
		return recipientName;
	}

	public String getRecipientPhone() {
		return recipientPhone;
	}

	public String getRecipientEmail() {
		return recipientEmail;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public Instant getPaidAt() {
		return paidAt;
	}

	public Instant getCancelledAt() {
		return cancelledAt;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public List<OrderItem> getItems() {
		return items;
	}

}
