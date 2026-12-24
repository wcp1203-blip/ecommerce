package com.ecommerce.order;

import java.time.Instant;
import java.util.List;

import com.ecommerce.logistics.ShippingMethod;

/** openapi.yaml 的 Order */
record OrderResponse(String orderNo, OrderStatus status, List<Item> items, int subtotal, int shippingFee, int total,
		Recipient recipient, ShipmentInfo shipment, Instant expiresAt, Instant paidAt, Instant cancelledAt,
		Instant createdAt) {

	static OrderResponse from(Order order, Shipment shipment) {
		return new OrderResponse(order.getOrderNo(), order.getStatus(),
				order.getItems()
					.stream()
					.map(i -> new Item(i.getProductName(), i.getVariantName(), i.getSku(), i.getUnitPrice(),
							i.getQuantity(), i.getLineTotal()))
					.toList(),
				order.getSubtotal(), order.getShippingFee(), order.getTotal(),
				new Recipient(order.getRecipientName(), order.getRecipientPhone(), order.getRecipientEmail()),
				new ShipmentInfo(shipment.getMethod(),
						new Store(shipment.getStoreId(), shipment.getStoreName(), shipment.getStoreAddress()),
						shipment.getStatus(), shipment.getTrackingNo(), shipment.getShippedAt()),
				order.getExpiresAt(), order.getPaidAt(), order.getCancelledAt(), order.getCreatedAt());
	}

	record Item(String productName, String variantName, String sku, int unitPrice, int quantity, int lineTotal) {
	}

	record Recipient(String name, String phone, String email) {
	}

	record ShipmentInfo(ShippingMethod method, Store store, ShipmentStatus status, String trackingNo,
			Instant shippedAt) {
	}

	record Store(String id, String name, String address) {
	}

}
