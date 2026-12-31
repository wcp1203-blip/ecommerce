package com.ecommerce.invoice;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

/**
 * 建立訂單時的發票選項（openapi.yaml 的 InvoiceInput，#147）。不帶的話是綠界會員載具。
 *
 * <p>
 * 這裡只檢查格式。手機條碼、捐贈碼是否真的存在，由結帳頁呼叫 {@code POST /invoices/check}（{@link InvoiceController}）。
 *
 * @param type 發票開法
 * @param carrierNum 手機條碼或自然人憑證號碼（只有 MOBILE_BARCODE、CITIZEN_CERT 要填）
 * @param loveCode 捐贈碼（只有 DONATION 要填）
 * @param taxId 統一編號（只有 COMPANY 要填）
 */
public record InvoiceRequest(@NotNull InvoiceType type, String carrierNum, String loveCode, String taxId) {

	/** 不帶發票選項時用這個 */
	public static final InvoiceRequest DEFAULT = new InvoiceRequest(InvoiceType.MEMBER_CARRIER, null, null, null);

	/**
	 * compact constructor：空白當作沒填；手機條碼、自然人憑證轉大寫（綠界的手機條碼是大寫英數）。
	 */
	public InvoiceRequest {
		carrierNum = blankToNull(carrierNum);
		if (carrierNum != null) {
			carrierNum = carrierNum.toUpperCase();
		}
		loveCode = blankToNull(loveCode);
		taxId = blankToNull(taxId);
	}

	/**
	 * {@code @AssertTrue}：Bean Validation 會呼叫這個方法，回 false 就是驗證失敗（400，欄位名稱 invoice.valid）。
	 * 用在「要看好幾個欄位才知道對不對」的規則。
	 */
	@AssertTrue(message = "發票資料格式不對：手機條碼是 / 開頭共 8 碼、自然人憑證是 2 個英文加 14 個數字、捐贈碼是 3–7 位數字、統一編號是 8 位數字，而且只能填選到的那一種")
	boolean isValid() {
		if (type == null) {
			return true; // @NotNull 會另外報錯
		}
		return switch (type) {
			case MEMBER_CARRIER -> carrierNum == null && loveCode == null && taxId == null;
			case MOBILE_BARCODE -> matches(carrierNum, "^/[0-9A-Z.+-]{7}$") && loveCode == null && taxId == null;
			case CITIZEN_CERT -> matches(carrierNum, "^[A-Z]{2}\\d{14}$") && loveCode == null && taxId == null;
			case DONATION -> matches(loveCode, "^\\d{3,7}$") && carrierNum == null && taxId == null;
			case COMPANY -> matches(taxId, "^\\d{8}$") && TaxIds.isValid(taxId) && carrierNum == null && loveCode == null;
		};
	}

	private static boolean matches(String value, String regex) {
		return value != null && value.matches(regex);
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

}
