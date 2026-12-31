package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.ecommerce.logistics.ShippingMethod;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/**
 * 訂單的物流資料：運送方式、取貨門市。對應 shipments 資料表。
 * 建立訂單時一起建立，狀態 PENDING；之後建立物流單（#76）時才會有 logistics_id、寄貨編號。
 */
@Entity
@Table(name = "shipments")
public class Shipment {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "order_id", updatable = false)
	private Long orderId;

	@Enumerated(EnumType.STRING)
	private ShippingMethod method;

	@Column(name = "store_id")
	private String storeId;

	@Column(name = "store_name")
	private String storeName;

	@Column(name = "store_address")
	private String storeAddress;

	@Column(name = "logistics_id")
	private String logisticsId;

	@Column(name = "tracking_no")
	private String trackingNo;

	@Enumerated(EnumType.STRING)
	private ShipmentStatus status;

	@Column(name = "shipped_at")
	private Instant shippedAt;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	protected Shipment() {
	}

	Shipment(Long orderId, ShippingMethod method, String storeId, String storeName, String storeAddress) {
		this.orderId = orderId;
		this.method = method;
		this.storeId = storeId;
		this.storeName = storeName;
		this.storeAddress = storeAddress;
		this.status = ShipmentStatus.PENDING;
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

	public Long getOrderId() {
		return orderId;
	}

	public ShippingMethod getMethod() {
		return method;
	}

	public String getStoreId() {
		return storeId;
	}

	public String getStoreName() {
		return storeName;
	}

	public String getStoreAddress() {
		return storeAddress;
	}

	/** 綠界 AllPayLogisticsID（建立物流單後才有，#76） */
	public String getLogisticsId() {
		return logisticsId;
	}

	/** 不透過綠界物流、自行出貨時（後台手動改成 SHIPPED，#27） */
	void markShippedManually(Instant at) {
		status = ShipmentStatus.SHIPPED;
		shippedAt = at;
	}

	/** 綠界建好物流單（#76）。呼叫綠界時訂單被手動改成已出貨的話，狀態不往回改 */
	void markCreated(String logisticsId, String trackingNo) {
		this.logisticsId = logisticsId;
		this.trackingNo = trackingNo;
		if (status == ShipmentStatus.PENDING) {
			status = ShipmentStatus.CREATED;
		}
	}

	/**
	 * 綠界的物流通知（#76）。只能往前走，重複或比較舊的通知不改，回傳 false。
	 */
	boolean advanceTo(ShipmentStatus next, Instant at) {
		if (next.step() <= status.step()) {
			return false;
		}
		status = next;
		if (shippedAt == null) {
			shippedAt = at;
		}
		return true;
	}

	public String getTrackingNo() {
		return trackingNo;
	}

	public ShipmentStatus getStatus() {
		return status;
	}

	public Instant getShippedAt() {
		return shippedAt;
	}

}
