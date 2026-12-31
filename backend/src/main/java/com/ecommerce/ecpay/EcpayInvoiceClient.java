package com.ecommerce.ecpay;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 呼叫綠界 B2C 電子發票 API（#147；開立、作廢 #25、#31 也用這個）。格式見 docs/ecpay/README.md「電子發票」。
 *
 * <p>
 * 連不上、逾時、綠界回失敗，一律丟 {@link ErrorCode#ECPAY_ERROR}（502）。log 只寫綠界的代碼和訊息，不寫送出的內容（有個資）。
 * 不要在資料庫交易裡呼叫：綠界慢的時候會一直佔著連線。
 */
@Component
public class EcpayInvoiceClient {

	private static final Logger log = LoggerFactory.getLogger(EcpayInvoiceClient.class);

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

	private static final Duration READ_TIMEOUT = Duration.ofSeconds(8);

	private final EcpayProperties.Invoice config;

	private final URI baseUrl;

	private final JsonMapper json;

	private final Clock clock;

	private final RestClient http;

	@Autowired
	EcpayInvoiceClient(EcpayProperties ecpay, JsonMapper json) {
		this(ecpay.invoice(), ecpay.invoiceUrl(), json, Clock.systemUTC());
	}

	/** 測試用：可以指定網址 */
	EcpayInvoiceClient(EcpayProperties.Invoice config, URI baseUrl, JsonMapper json, Clock clock) {
		this.config = config;
		this.baseUrl = baseUrl;
		this.json = json;
		this.clock = clock;
		var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
		factory.setReadTimeout(READ_TIMEOUT);
		this.http = RestClient.builder().requestFactory(factory).build();
	}

	/** 手機條碼是否存在（CheckBarcode） */
	public boolean mobileBarcodeExists(String barcode) {
		return exists("CheckBarcode", call("CheckBarcode", Map.of("BarCode", barcode)));
	}

	/** 捐贈碼是否存在，以及受贈單位名稱（CheckLoveCode） */
	public LoveCode loveCode(String loveCode) {
		JsonNode data = call("CheckLoveCode", Map.of("LoveCode", loveCode));
		if (!exists("CheckLoveCode", data)) {
			return new LoveCode(false, null);
		}
		String name = data.path("OrganName").asString("");
		return new LoveCode(true, name.isBlank() ? null : name);
	}

	/** @param organName 受贈單位名稱；不存在或綠界沒給時是 null */
	public record LoveCode(boolean exists, String organName) {
	}

	private static boolean exists(String api, JsonNode data) {
		// 只認 Y、N；其他值代表綠界改了格式，不能當成「不存在」告訴客人
		return switch (data.path("IsExist").asString("")) {
			case "Y" -> true;
			case "N" -> false;
			default -> throw failed(api, "IsExist 不是 Y 或 N", null);
		};
	}

	/**
	 * 呼叫一支發票 API，回傳解密後的 Data。只有 TransCode = 1（綠界收到）而且 RtnCode = 1（處理成功）才會回傳。
	 *
	 * @param fields 業務參數，MerchantID 會自動加上
	 */
	private JsonNode call(String api, Map<String, ?> fields) {
		if (!this.config.configured()) {
			throw failed(api, "沒有設定 ECPAY_INVOICE_*", null);
		}
		var data = new LinkedHashMap<String, Object>();
		data.put("MerchantID", this.config.merchantId());
		data.putAll(fields);
		try {
			var aes = new EcpayAes(this.config.hashKey(), this.config.hashIv());
			String request = this.json.writeValueAsString(Map.of("MerchantID", this.config.merchantId(), "RqHeader",
					Map.of("Timestamp", this.clock.instant().getEpochSecond()), "Data",
					aes.encrypt(this.json.writeValueAsString(data))));
			// 用 byte[]：JSON 固定是 UTF-8，不要受回應的 Content-Type 影響
			byte[] body = this.http.post()
				.uri(this.baseUrl.resolve(api))
				.contentType(MediaType.APPLICATION_JSON)
				.body(request.getBytes(StandardCharsets.UTF_8))
				.retrieve()
				.body(byte[].class);
			JsonNode response = this.json.readTree(body == null ? new byte[0] : body);
			if (response.path("TransCode").asInt(0) != 1) {
				throw failed(api, "TransCode=" + response.path("TransCode") + " " + response.path("TransMsg"), null);
			}
			JsonNode result = this.json.readTree(aes.decrypt(response.path("Data").asString("")));
			if (result.path("RtnCode").asInt(0) != 1) {
				throw failed(api, "RtnCode=" + result.path("RtnCode") + " " + result.path("RtnMsg"), null);
			}
			return result;
		}
		catch (RestClientException | JacksonException | IllegalArgumentException ex) {
			throw failed(api, ex.getClass().getSimpleName(), ex);
		}
	}

	private static ApiException failed(String api, String reason, Exception cause) {
		log.warn("綠界發票 {} 失敗：{}", api, reason, cause);
		return new ApiException(ErrorCode.ECPAY_ERROR, "電子發票服務暫時無法使用");
	}

}
