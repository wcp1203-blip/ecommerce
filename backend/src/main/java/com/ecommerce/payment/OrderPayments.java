package com.ecommerce.payment;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 付款需要的訂單功能。<b>由甫的訂單模組實作</b>（#17、#69）；付款這邊不直接讀寫 orders 資料表（分工表的合作規則）。
 *
 * <p>
 * 還沒有實作時，付款 API 回錯誤、付款通知回 {@code 0|}（綠界會重送），其他功能照常。
 */
public interface OrderPayments {

	/**
	 * 找<b>這個會員自己的</b>訂單。別人的訂單、不存在都回 empty（API 回 404，不洩漏訂單編號存在）。
	 */
	Optional<PayableOrder> findForPayment(String orderNo, long userId);

	/**
	 * 標記已付款（#69）。只有 {@code PENDING_PAYMENT} 會改成 {@code PAID} 並設定 {@code paid_at}；
	 * 要在呼叫端的 transaction 裡執行（付款紀錄和訂單狀態一起成功或一起失敗）。
	 *
	 * @param orderId {@code orders.id}
	 * @param paidAt 綠界的付款時間
	 * @return 結果；不是 {@code PENDING_PAYMENT} 時不改任何東西
	 */
	MarkPaidResult markPaid(long orderId, Instant paidAt);

	/**
	 * 付款需要的訂單資料。
	 *
	 * @param id {@code orders.id}
	 * @param orderNo 訂單編號
	 * @param status 訂單狀態（openapi.yaml 的 OrderStatus，例如 {@code PENDING_PAYMENT}）
	 * @param total 總額（新台幣整數，從資料庫算的，不信任前端）
	 * @param expiresAt 付款期限
	 * @param itemNames 品項名稱，例如 {@code "黑色 T 恤 XL x2"}（組綠界的 ItemName）
	 */
	record PayableOrder(long id, String orderNo, String status, int total, Instant expiresAt, List<String> itemNames) {

		public static final String PENDING_PAYMENT = "PENDING_PAYMENT";

		public PayableOrder {
			itemNames = List.copyOf(itemNames);
		}

	}

	enum MarkPaidResult {

		/** 從 PENDING_PAYMENT 改成 PAID */
		MARKED,
		/** 已經是 PAID（例如另一次付款先到了）：可能重複付款，要人工退款 */
		ALREADY_PAID,
		/** 已取消、已退款等不能付款的狀態：收到錢了但訂單不會恢復，走 #22 退款流程 */
		NOT_PAYABLE

	}

}
