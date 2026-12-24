package com.ecommerce.order;

/** 物流狀態，對應 shipments.status 的 CHECK 限制 */
public enum ShipmentStatus {

	/** 還沒建立物流單（#76） */
	PENDING,
	CREATED,
	SHIPPED,
	ARRIVED,
	PICKED_UP,
	RETURNED

}
