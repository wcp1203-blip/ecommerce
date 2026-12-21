package com.ecommerce.logistics;

import java.util.Arrays;
import java.util.Optional;

/**
 * 運送方式（openapi.yaml 的 ShippingMethod）。目前只有超商取貨，用綠界 C2C 店到店（#149）。
 *
 * <p>
 * 沒有 OK 超商：綠界的 C2C 只列 7-ELEVEN、全家、萊爾富，測試環境的 OK 地圖顯示「OK超商暫停服務」（2026-12-22 查證，#149）。
 *
 * <p>
 * 每一種對應一個綠界物流子類型 {@code LogisticsSubType}（docs/ecpay/README.md 的「子類型對照」）。
 */
public enum ShippingMethod {

	CVS_711("UNIMARTC2C"),
	CVS_FAMILY("FAMIC2C"),
	CVS_HILIFE("HILIFEC2C");

	private final String c2cSubType;

	ShippingMethod(String c2cSubType) {
		this.c2cSubType = c2cSubType;
	}

	/** 送給綠界的 {@code LogisticsSubType} */
	public String c2cSubType() {
		return this.c2cSubType;
	}

	/**
	 * 綠界回傳的 {@code LogisticsSubType} 轉回我們的運送方式。只認 C2C 的三種，
	 * B2C（{@code UNIMART} 等）、{@code OKMARTC2C} 或其他值都回 empty。
	 */
	public static Optional<ShippingMethod> fromC2cSubType(String subType) {
		return Arrays.stream(values()).filter(m -> m.c2cSubType.equals(subType)).findFirst();
	}

}
