import { api, unwrap } from "./client";
import type { components } from "./schema";

export type Order = components["schemas"]["Order"];
export type OrderStatus = components["schemas"]["OrderStatus"];
export type OrderPage = components["schemas"]["OrderPage"];
export type CreateOrderRequest = components["schemas"]["CreateOrderRequest"];
export type ShippingMethod = components["schemas"]["ShippingMethod"];
export type InvoiceInput = components["schemas"]["InvoiceInput"];
export type InvoiceCheck = components["schemas"]["InvoiceCheck"];
export type EcpayForm = components["schemas"]["EcpayForm"];

/**
 * 從購物車建立訂單（POST /orders）。成功後購物車會清空，訂單是 PENDING_PAYMENT。
 *
 * 錯誤：CART_EMPTY、OUT_OF_STOCK（`error.problem.items`）、TOTAL_CHANGED（價格變了，重新顯示結帳頁）、VALIDATION_FAILED
 * 建好後用 `@/lib/ecpay` 的 `payOrder()` 導去綠界。
 */
export function createOrder(body: CreateOrderRequest, client = api): Promise<Order> {
  return unwrap(client.POST("/orders", { body }));
}

/**
 * 檢查手機條碼、捐贈碼是否存在（POST /invoices/check）。`valid: false` 請客人改號碼；捐贈碼會回受贈單位名稱。
 *
 * 錯誤：ECPAY_ERROR（綠界連不上，讓客人繼續結帳，不要擋）、RATE_LIMITED、VALIDATION_FAILED（格式不對）
 */
export function checkInvoice(body: InvoiceInput, client = api): Promise<InvoiceCheck> {
  return unwrap(client.POST("/invoices/check", { body }));
}

/** 我的訂單（GET /orders），新的在前 */
export function listMyOrders(query: { page?: number; size?: number } = {}, client = api): Promise<OrderPage> {
  return unwrap(client.GET("/orders", { params: { query } }));
}

/** 訂單詳細（GET /orders/{orderNo}）。別人的訂單也是 NOT_FOUND */
export function getMyOrder(orderNo: string, client = api): Promise<Order> {
  return unwrap(client.GET("/orders/{orderNo}", { params: { path: { orderNo } }, cache: "no-store" }));
}

/**
 * 取得綠界付款表單（POST /orders/{orderNo}/payment）。畫面不要直接用，改用 `@/lib/ecpay` 的 `payOrder()`。
 *
 * 錯誤：INVALID_ORDER_STATE（已付款、已取消、已逾時）、NOT_FOUND
 */
export function createPaymentForm(orderNo: string, client = api): Promise<EcpayForm> {
  return unwrap(client.POST("/orders/{orderNo}/payment", { params: { path: { orderNo } } }));
}

/** 取消尚未付款的訂單（POST /orders/{orderNo}/cancel）。錯誤：INVALID_ORDER_STATE、NOT_FOUND */
export function cancelMyOrder(orderNo: string, client = api): Promise<Order> {
  return unwrap(client.POST("/orders/{orderNo}/cancel", { params: { path: { orderNo } } }));
}

/** 取得綠界超商電子地圖表單（POST /logistics/cvs-map，#24）。用 `@/lib/ecpay` 的 `submitEcpayForm()` 送出 */
export function createCvsMapForm(method: ShippingMethod, client = api): Promise<EcpayForm> {
  return unwrap(client.POST("/logistics/cvs-map", { body: { method } }));
}
