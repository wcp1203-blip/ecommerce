package com.ecommerce.ecpay;

import java.net.URI;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 綠界設定，預設值在 application.properties（{@code app.ecpay.*}），部署時用環境變數覆寫（#72）。
 *
 * @param production {@code true} 才打綠界正式環境；預設 false（測試環境）。正式金鑰只能配正式環境（#85）
 * @param frontendUrl 前端網址（例如 {@code https://flover.tw}），組綠界導回瀏覽器的網址用。
 * 一定要從設定讀，不可以用請求的 Host、Origin header 組（可以偽造）
 * @param logistics 物流（C2C 店到店）
 */
@ConfigurationProperties("app.ecpay")
public record EcpayProperties(boolean production, URI frontendUrl, Logistics logistics) {

	public EcpayProperties {
		if (frontendUrl == null || frontendUrl.getHost() == null
				|| !("https".equals(frontendUrl.getScheme()) || "http".equals(frontendUrl.getScheme()))) {
			throw new IllegalArgumentException("app.ecpay.frontend-url（FRONTEND_URL）要是 http(s) 的完整網址：" + frontendUrl);
		}
		if (production && !"https".equals(frontendUrl.getScheme())) {
			throw new IllegalArgumentException("正式環境的 FRONTEND_URL 一定要是 https：" + frontendUrl);
		}
		if (logistics == null || logistics.merchantId() == null || logistics.merchantId().isBlank()) {
			throw new IllegalArgumentException("缺少 app.ecpay.logistics.merchant-id（ECPAY_LOGISTICS_MERCHANT_ID）");
		}
	}

	/** 物流：超商電子地圖網址 */
	public URI cvsMapUrl() {
		return URI.create(production ? "https://logistics.ecpay.com.tw/Express/map"
				: "https://logistics-stage.ecpay.com.tw/Express/map");
	}

	/**
	 * 前端網址加上路徑。例如 {@code frontendUrl("/api/ecpay/logistics/cvs-map-reply")}。
	 *
	 * @param path 以 / 開頭的路徑
	 */
	public String frontendUrl(String path) {
		String base = frontendUrl.toString().replaceAll("/+$", "");
		return base + path;
	}

	/**
	 * @param merchantId 物流特店編號。C2C 測試是 2000933，不是 B2C 的 2000132（#149）
	 */
	public record Logistics(String merchantId) {
	}

}
