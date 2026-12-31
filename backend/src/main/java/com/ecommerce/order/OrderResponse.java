package com.ecommerce.order;

import java.time.Instant;
import java.util.List;

import com.ecommerce.invoice.Invoice;
import com.ecommerce.invoice.InvoiceType;
import com.ecommerce.logistics.ShippingMethod;

/** openapi.yaml 的 Order */
record OrderResponse(String orderNo, OrderStatus status, List<Item> items, int subtotal, int shippingFee, int total,
		Recipient recipient, ShipmentInfo shipment, InvoiceInfo invoice, Instant expiresAt, Instant paidAt,
		Instant cancelledAt, Instant createdAt) {

	/** @param invoice V2 之前建立的訂單沒有發票資料，是 null */
	static OrderResponse from(Order order, Shipment shipment, Invoice invoice) {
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
				invoice == null ? null : InvoiceInfo.from(invoice), order.getExpiresAt(), order.getPaidAt(), order.getCancelledAt(), order.getCreatedAt());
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

	/** 發票：客人選的開法，開立後才有號碼 */
	record InvoiceInfo(InvoiceType type, String carrierNum, String loveCode, String taxId, Invoice.Status status,
			String invoiceNo, Instant invoiceDate) {

		static InvoiceInfo from(Invoice invoice) {
			return new InvoiceInfo(invoice.getType(), invoice.getCarrierNum(), invoice.getLoveCode(),
					invoice.getCustomerIdentifier(), invoice.getStatus(), invoice.getInvoiceNo(),
					invoice.getInvoiceDate());
		}

	}

}
