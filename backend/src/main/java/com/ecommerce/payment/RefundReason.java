package com.ecommerce.payment;

/** 為什麼這筆收到的錢要退還給客人（#22）。對應 openapi.yaml 的 RefundReason。 */
enum RefundReason {

	/** 訂單已取消（會員取消、逾時）之後才收到付款 */
	ORDER_CANCELLED,

	/** 同一張訂單付了兩次以上，這是多付的那一筆 */
	DUPLICATE_PAYMENT

}
