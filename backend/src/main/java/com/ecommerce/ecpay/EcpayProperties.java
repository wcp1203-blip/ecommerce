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
 * @param payment 金流（全方位金流 AIO）；沒設定金鑰時付款功能停用，其他功能照常（本機開發不一定有金鑰）
 * @param invoice 電子發票（B2C）；沒設定金鑰時發票功能停用
 */
@ConfigurationProperties("app.ecpay")
public record EcpayProperties(boolean production, URI frontendUrl, Logistics logistics, Payment payment,
		Invoice invoice) {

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
		if (payment == null) {
			payment = new Payment(null, null, null);
		}
		if (invoice == null) {
			invoice = new Invoice(null, null, null);
		}
	}

	/** 金流：全方位金流 AIO 的建單網址 */
	public URI paymentUrl() {
		return URI.create(production ? "https://payment.ecpay.com.tw/Cashier/AioCheckOut/V5"
				: "https://payment-stage.ecpay.com.tw/Cashier/AioCheckOut/V5");
	}

	/** 物流：建立、查詢物流單的網址，後面接 API 路徑（例如 Express/Create） */
	public URI logisticsUrl() {
		return URI.create(production ? "https://logistics.ecpay.com.tw/" : "https://logistics-stage.ecpay.com.tw/");
	}

	/** 物流：超商電子地圖網址 */
	public URI cvsMapUrl() {
		return URI.create(production ? "https://logistics.ecpay.com.tw/Express/map"
				: "https://logistics-stage.ecpay.com.tw/Express/map");
	}

	/** 電子發票：B2C 發票 API 的網址，後面接 API 名稱（例如 CheckBarcode） */
	public URI invoiceUrl() {
		return URI.create(production ? "https://einvoice.ecpay.com.tw/B2CInvoice/"
				: "https://einvoice-stage.ecpay.com.tw/B2CInvoice/");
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
	 * @param hashKey HashKey，和金流、發票是不同組（#72）。不放預設值；選門市的地圖用不到，建立物流單、收物流通知才要
	 * @param hashIv HashIV
	 * @param senderName 寄件人真實姓名（中文 2～5 字）：包裹未取退回時要帶身分證領回，不能填公司名
	 * @param senderPhone 寄件人手機，09 開頭 10 碼
	 */
	public record Logistics(String merchantId, String hashKey, String hashIv, String senderName, String senderPhone) {

		/** 能不能驗證綠界的物流通知 */
		public boolean keysConfigured() {
			return hasText(hashKey) && hasText(hashIv);
		}

		/** 能不能建立物流單 */
		public boolean configured() {
			return keysConfigured() && hasText(senderName) && hasText(senderPhone);
		}

		/** 不印出金鑰和寄件人個資 */
		@Override
		public String toString() {
			return "Logistics[merchantId=" + merchantId + ", configured=" + configured() + "]";
		}

		private static boolean hasText(String value) {
			return value != null && !value.isBlank();
		}

	}

	/**
	 * 金流的特店編號與金鑰（環境變數 ECPAY_PAYMENT_*，#72）。金鑰<b>不放預設值</b>、不進 git。
	 *
	 * @param merchantId 特店編號（測試環境是綠界公開的 3002607）
	 * @param hashKey HashKey
	 * @param hashIv HashIV
	 */
	public record Payment(String merchantId, String hashKey, String hashIv) {

		/** 三個都有設才算啟用 */
		public boolean configured() {
			return notBlank(merchantId) && notBlank(hashKey) && notBlank(hashIv);
		}

		/** 金鑰不能出現在 log 或錯誤訊息裡（record 預設的 toString 會印出所有欄位） */
		@Override
		public String toString() {
			return "Payment[merchantId=" + merchantId + ", hashKey=" + (notBlank(hashKey) ? "***" : "（未設定）")
					+ ", hashIv=" + (notBlank(hashIv) ? "***" : "（未設定）") + "]";
		}

	}

	/**
	 * 電子發票的特店編號與金鑰（環境變數 ECPAY_INVOICE_*，#72）。和金流、物流是不同組，一樣<b>不放預設值</b>、不進 git。
	 *
	 * @param merchantId 特店編號（測試環境是綠界公開的 2000132）
	 * @param hashKey HashKey
	 * @param hashIv HashIV
	 */
	public record Invoice(String merchantId, String hashKey, String hashIv) {

		/** 三個都有設才算啟用 */
		public boolean configured() {
			return notBlank(merchantId) && notBlank(hashKey) && notBlank(hashIv);
		}

		/** 和 {@link Payment#toString} 一樣不印出金鑰 */
		@Override
		public String toString() {
			return "Invoice[merchantId=" + merchantId + ", hashKey=" + (notBlank(hashKey) ? "***" : "（未設定）")
					+ ", hashIv=" + (notBlank(hashIv) ? "***" : "（未設定）") + "]";
		}

	}

	private static boolean notBlank(String value) {
		return value != null && !value.isBlank();
	}

}
