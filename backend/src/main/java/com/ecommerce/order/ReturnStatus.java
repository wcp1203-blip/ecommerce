package com.ecommerce.order;

/** 退貨狀態，對應 return_requests.status */
public enum ReturnStatus {

	/** 客人申請了，等後台審核 */
	REQUESTED,
	/** 後台核准，等張的綠界退款（#29） */
	APPROVED,
	/** 後台駁回（可以重新申請） */
	REJECTED,
	/** 退款完成，已回補庫存（#30） */
	REFUNDED

}
