package com.ecommerce.ecpay;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 呼叫綠界物流 API 建立超商取貨（C2C 店到店）的物流單（#76）。格式見 docs/ecpay/README.md「建立物流單」。
 *
 * <p>
 * 失敗一律丟 {@link ErrorCode#ECPAY_ERROR}（502），只有管理員會看到，所以 detail 帶綠界的訊息。
 * log 不寫送出的內容（有收件人個資）。不要在資料庫交易裡呼叫。
 */
@Component
public class EcpayLogisticsClient {

	private static final Logger log = LoggerFactory.getLogger(EcpayLogisticsClient.class);

	private static final DateTimeFormatter TRADE_DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")
		.withZone(ZoneId.of("Asia/Taipei"));

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

	/** 建單要等綠界向超商取號，比較久 */
	private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

	/** 綠界 GoodsName 上限 50，中文和全形算 2 */
	private static final int MAX_GOODS_NAME = 50;

	private final EcpayProperties.Logistics config;

	private final URI baseUrl;

	private final String notifyUrl;

	private final Clock clock;

	private final RestClient http;

	@Autowired
	EcpayLogisticsClient(EcpayProperties ecpay) {
		// 經過前端的 /api 轉給後端，和付款通知一樣
		this(ecpay.logistics(), ecpay.logisticsUrl(), ecpay.frontendUrl("/api/ecpay/logistics/notify"),
				Clock.systemUTC());
	}

	/** 測試用：可以指定網址 */
	EcpayLogisticsClient(EcpayProperties.Logistics config, URI baseUrl, String notifyUrl, Clock clock) {
		this.config = config;
		this.baseUrl = baseUrl;
		this.notifyUrl = notifyUrl;
		this.clock = clock;
		var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
		factory.setReadTimeout(READ_TIMEOUT);
		this.http = RestClient.builder().requestFactory(factory).build();
	}

	/**
	 * @param tradeNo 我們的編號（訂單編號），綠界用它擋重複
	 * @param subType 物流子類型，例如 {@code UNIMARTC2C}
	 * @param goodsAmount 商品金額 1～20000，包裹遺失時的賠償依據
	 */
	public record CreateRequest(String tradeNo, String subType, String storeId, int goodsAmount, String goodsName,
			String receiverName, String receiverPhone) {
	}

	/**
	 * @param logisticsId 綠界物流編號 AllPayLogisticsID
	 * @param trackingNo 寄貨編號；7-ELEVEN 是 CVSPaymentNo + CVSValidationNo（交貨便代碼）
	 */
	public record CreatedShipment(String logisticsId, String trackingNo) {
	}

	/**
	 * 建立物流單。同一個 tradeNo 之前已經建過（例如上次逾時沒收到回應）時，回傳原本那一張，不會重複建。
	 */
	public CreatedShipment create(CreateRequest request) {
		if (!this.config.configured()) {
			log.error("沒有設定 ECPAY_LOGISTICS_*（金鑰、寄件人），不能建立物流單");
			throw new ApiException(ErrorCode.ECPAY_ERROR, "還沒設定綠界物流的金鑰或寄件人");
		}
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("MerchantID", this.config.merchantId());
		fields.put("MerchantTradeNo", request.tradeNo());
		fields.put("MerchantTradeDate", TRADE_DATE.format(this.clock.instant()));
		fields.put("LogisticsType", "CVS");
		fields.put("LogisticsSubType", request.subType());
		fields.put("GoodsAmount", Integer.toString(request.goodsAmount()));
		// N = 取貨不付款（已經在線上刷卡）
		fields.put("IsCollection", "N");
		fields.put("GoodsName", goodsName(request.goodsName()));
		fields.put("SenderName", this.config.senderName());
		fields.put("SenderCellPhone", this.config.senderPhone());
		fields.put("ReceiverName", request.receiverName());
		fields.put("ReceiverCellPhone", request.receiverPhone());
		fields.put("ReceiverStoreID", request.storeId());
		fields.put("ServerReplyURL", this.notifyUrl);

		// 成功是「1|欄位=值&…」，失敗是「錯誤代碼|訊息」
		String response = post("Express/Create", fields);
		if (response.startsWith("1|")) {
			return shipment(verified("Express/Create", response.substring(2)), request);
		}
		// 不靠錯誤訊息的文字判斷是不是編號重複，直接查有沒有這張
		CreatedShipment existing = find(request);
		if (existing != null) {
			log.info("物流單 {} 之前已經建立過，沿用原本那張", request.tradeNo());
			return existing;
		}
		String message = response.substring(response.indexOf('|') + 1);
		message = message.length() > 100 ? message.substring(0, 100) : message;
		log.warn("綠界拒絕建立物流單 {}：{}", request.tradeNo(), message);
		throw new ApiException(ErrorCode.ECPAY_ERROR, "綠界無法建立物流單：" + message);
	}

	/** 用我們的編號查物流單；沒有回 null */
	private CreatedShipment find(CreateRequest request) {
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("MerchantID", this.config.merchantId());
		fields.put("MerchantTradeNo", request.tradeNo());
		fields.put("TimeStamp", Long.toString(this.clock.instant().getEpochSecond()));
		String response = post("Helper/QueryLogisticsTradeInfo/V5", fields);
		// 查不到時綠界回 HTTP 500「0|找不到訂單」
		if (response.startsWith("0|")) {
			return null;
		}
		return shipment(verified("QueryLogisticsTradeInfo", response), request);
	}

	private static CreatedShipment shipment(Map<String, String> result, CreateRequest request) {
		String logisticsId = result.getOrDefault("AllPayLogisticsID", "");
		String paymentNo = result.getOrDefault("CVSPaymentNo", "");
		if (logisticsId.isBlank() || !request.tradeNo().equals(result.get("MerchantTradeNo"))
				|| !Integer.toString(request.goodsAmount()).equals(result.get("GoodsAmount"))) {
			log.error("綠界回傳的物流單和訂單 {} 對不上", request.tradeNo());
			throw new ApiException(ErrorCode.ECPAY_ERROR, "綠界回傳的物流單和訂單對不上，請到綠界後台確認");
		}
		String trackingNo = paymentNo + result.getOrDefault("CVSValidationNo", "");
		return new CreatedShipment(logisticsId, trackingNo.isBlank() ? null : trackingNo);
	}

	private Map<String, String> verified(String api, String body) {
		Map<String, String> result = new LinkedHashMap<>();
		// 綠界回的值沒有 URL encode
		for (String pair : body.split("&")) {
			int equals = pair.indexOf('=');
			if (equals > 0) {
				result.put(pair.substring(0, equals), pair.substring(equals + 1));
			}
		}
		if (!signer().verify(result)) {
			throw unavailable(api, "回應的 CheckMacValue 不對", null);
		}
		return result;
	}

	private String post(String path, Map<String, String> fields) {
		fields.put(CheckMacValue.PARAM, signer().sign(fields));
		var form = new LinkedMultiValueMap<String, String>();
		fields.forEach(form::add);
		String body;
		try {
			body = this.http.post()
				.uri(this.baseUrl.resolve(path))
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.body(form)
				// 查不到訂單也是 HTTP 500，所以不看狀態碼，看內容
				.exchange((request, response) -> new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
		}
		catch (RestClientException ex) {
			throw unavailable(path, ex.getClass().getSimpleName(), ex);
		}
		if (body == null || !(body.matches("(?s)\\d+\\|.*") || body.contains("AllPayLogisticsID="))) {
			throw unavailable(path, "回應格式看不懂", null);
		}
		return body.strip();
	}

	private static ApiException unavailable(String api, String reason, Exception cause) {
		log.error("綠界物流 {} 失敗：{}", api, reason, cause);
		return new ApiException(ErrorCode.ECPAY_ERROR, "連不上綠界物流，請稍後再試一次（不會重複建單）");
	}

	/** 是不是綠界送來的（通知的 CheckMacValue 和 MerchantID 都要對） */
	public boolean isFromEcpay(Map<String, String> params) {
		return this.config.keysConfigured() && signer().verify(params)
				&& this.config.merchantId().equals(params.get("MerchantID"));
	}

	private CheckMacValue signer() {
		return new CheckMacValue(this.config.hashKey(), this.config.hashIv(), CheckMacValue.Algorithm.MD5);
	}

	/** 只留文字、數字、空白和括號、連字號，其他（綠界禁止的符號、emoji）換成空白；超過長度就截斷 */
	static String goodsName(String name) {
		String cleaned = name.replaceAll("[^\\p{L}\\p{N}()\\-]+", " ").strip();
		StringBuilder result = new StringBuilder();
		int width = 0;
		for (int codePoint : cleaned.codePoints().toArray()) {
			width += codePoint < 0x80 ? 1 : 2;
			if (width > MAX_GOODS_NAME) {
				break;
			}
			result.appendCodePoint(codePoint);
		}
		return result.isEmpty() ? "商品" : result.toString().strip();
	}

}
