package com.ecommerce.order;

import java.time.Instant;

import com.ecommerce.logistics.ShippingMethod;

/** openapi.yaml 的 AdminOrderSummary（後台訂單列表的一列） */
record AdminOrderSummaryResponse(String orderNo, OrderStatus status, int total, long itemCount, Instant createdAt,
		String recipientName, ShippingMethod shippingMethod, ShipmentStatus shipmentStatus) {
}
