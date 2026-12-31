package com.ecommerce.order;

import java.time.Instant;
import java.util.List;

import com.ecommerce.logistics.ShippingMethod;

/**
 * openapi.yaml 的 AdminOrder：前台 Order 的所有欄位，再加上會員 id、付款紀錄，shipment 多一個綠界物流編號。
 */
record AdminOrderResponse(String orderNo, OrderStatus status, List<OrderResponse.Item> items, int subtotal,
		int shippingFee, int total, OrderResponse.Recipient recipient, AdminShipment shipment,
		OrderResponse.InvoiceInfo invoice, Instant expiresAt, Instant paidAt, Instant cancelledAt, Instant createdAt,
		long userId, List<PaymentInfo> payments) {

	static AdminOrderResponse from(OrderResponse order, Order entity, Shipment shipment, List<PaymentInfo> payments) {
		OrderResponse.ShipmentInfo s = order.shipment();
		return new AdminOrderResponse(order.orderNo(), order.status(), order.items(), order.subtotal(),
				order.shippingFee(), order.total(), order.recipient(),
				new AdminShipment(s.method(), s.store(), s.status(), s.trackingNo(), s.shippedAt(),
						shipment.getLogisticsId()),
				order.invoice(), order.expiresAt(), order.paidAt(), order.cancelledAt(), order.createdAt(),
				entity.getUserId(), payments);
	}

	record AdminShipment(ShippingMethod method, OrderResponse.Store store, ShipmentStatus status, String trackingNo,
			Instant shippedAt, String logisticsId) {
	}

}
