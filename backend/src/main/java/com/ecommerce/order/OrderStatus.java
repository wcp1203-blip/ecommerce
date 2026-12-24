package com.ecommerce.order;

/** 訂單狀態，對應 orders.status 的 CHECK 限制和 openapi.yaml 的 OrderStatus */
public enum OrderStatus {

	/** 待付款，逾時會自動取消（#21） */
	PENDING_PAYMENT,
	/** 已付款，待出貨 */
	PAID,
	SHIPPED,
	COMPLETED,
	CANCELLED,
	REFUNDED

}
