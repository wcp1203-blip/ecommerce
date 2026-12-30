package com.ecommerce.order;

/**
 * 訂單付款成功的事件（在 {@link OrderPaymentsImpl#markPaid} 發出）。
 *
 * <p>
 * 用「事件」而不是直接呼叫排行模組：訂單模組不用知道誰在乎付款成功，之後要加寄信（#26）、開發票（#25）
 * 也只要多一個監聽者，不用改這裡。
 *
 * @param orderId orders.id
 */
public record OrderPaidEvent(long orderId) {
}
