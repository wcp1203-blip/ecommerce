package com.ecommerce.order;

import java.time.Instant;

/** openapi.yaml 的 OrderSummary（我的訂單列表的一列）。itemCount 是商品總件數 */
record OrderSummaryResponse(String orderNo, OrderStatus status, int total, long itemCount, Instant createdAt) {
}
