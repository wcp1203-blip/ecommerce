package com.ecommerce.invoice;

/**
 * 客人結帳時選的發票開法（#147）。對應綠界開立發票的 CarrierType、Donation、CustomerIdentifier。
 */
public enum InvoiceType {

	/** 綠界會員載具（預設）：不用填任何東西，發票存在綠界，用 Email 查詢。CarrierType = 1 */
	MEMBER_CARRIER,
	/** 手機條碼載具：「/」開頭共 8 碼。CarrierType = 3 */
	MOBILE_BARCODE,
	/** 自然人憑證：2 個大寫英文 + 14 個數字。CarrierType = 2 */
	CITIZEN_CERT,
	/** 捐贈：捐贈碼 3–7 位數字。Donation = 1，不能有統編、載具 */
	DONATION,
	/** 公司（打統一編號 8 碼）。不能捐贈、沒有載具 */
	COMPANY;

	/** 綠界的 CarrierType；捐贈和統編沒有載具（null） */
	public String ecpayCarrierType() {
		return switch (this) {
			case MEMBER_CARRIER -> "1";
			case CITIZEN_CERT -> "2";
			case MOBILE_BARCODE -> "3";
			case DONATION, COMPANY -> null;
		};
	}

}
