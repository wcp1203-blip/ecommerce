package com.ecommerce.ecpay;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
 * 呼叫綠界 B2C 電子發票 API（檢查號碼 #147、開立 #25；作廢 #31 也用這個）。格式見 docs/ecpay/README.md「電子發票」。
 *
 * <p>
 * 連不上、逾時、綠界回失敗，一律丟 {@link ErrorCode#ECPAY_ERROR}（502）；綠界明確拒絕的是子類別
 * {@link EcpayRejectedException}。log 只寫綠界的代碼和訊息，不寫送出的內容（有個資）。
 * 不要在資料庫交易裡呼叫：綠界慢的時候會一直佔著連線。
 */
@Component
public class EcpayInvoiceClient {

	private static final Logger log = LoggerFactory.getLogger(EcpayInvoiceClient.class);

	/** 開立時 RelateNumber 重複（2026-12-31 在測試環境確認，大小寫不同也算重複） */
	public static final int DUPLICATE_RELATE_NUMBER = 5070357;

	private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	/** 綠界 ItemName 的長度上限 */
	private static final int MAX_ITEM_NAME = 500;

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

	/** 有沒有設定發票金鑰 */
	public boolean configured() {
		return this.config.configured();
	}

	/**
	 * 開立一張應稅、不印紙本的發票（Issue）。
	 *
	 * @throws EcpayRejectedException 綠界拒絕；{@link #DUPLICATE_RELATE_NUMBER} 代表這張之前已經開過
	 */
	public IssuedInvoice issue(IssueRequest request) {
		var fields = new LinkedHashMap<String, Object>();
		fields.put("RelateNumber", request.relateNumber());
		fields.put("CustomerIdentifier", orEmpty(request.taxId()));
		fields.put("CustomerEmail", request.email());
		fields.put("Print", "0");
		fields.put("Donation", request.loveCode() == null ? "0" : "1");
		fields.put("LoveCode", orEmpty(request.loveCode()));
		fields.put("CarrierType", orEmpty(request.carrierType()));
		fields.put("CarrierNum", orEmpty(request.carrierNum()));
		fields.put("TaxType", "1");
		fields.put("SalesAmount", request.salesAmount());
		fields.put("InvType", "07");
		fields.put("vat", "1");
		var items = new ArrayList<Map<String, Object>>();
		for (Item item : request.items()) {
			String name = item.name().length() > MAX_ITEM_NAME ? item.name().substring(0, MAX_ITEM_NAME) : item.name();
			items.add(Map.of("ItemSeq", items.size() + 1, "ItemName", name, "ItemCount", item.count(), "ItemWord",
					item.unit(), "ItemPrice", item.price(), "ItemAmount", item.price() * item.count()));
		}
		fields.put("Items", items);
		JsonNode data = call("Issue", fields);
		return issued("Issue", data, "InvoiceNo", "InvoiceDate", "RandomNumber");
	}

	/** 用 RelateNumber 查已經開立的發票（GetIssue）。查不到也是 {@link EcpayRejectedException} */
	public FoundInvoice findByRelateNumber(String relateNumber) {
		JsonNode data = call("GetIssue", Map.of("RelateNumber", relateNumber));
		return new FoundInvoice(issued("GetIssue", data, "IIS_Number", "IIS_Create_Date", "IIS_Random_Number"),
				data.path("IIS_Sales_Amount").asInt(-1), "1".equals(data.path("IIS_Issue_Status").asString(""))
						&& "0".equals(data.path("IIS_Invalid_Status").asString("")));
	}

	private static IssuedInvoice issued(String api, JsonNode data, String no, String date, String random) {
		String invoiceNo = data.path(no).asString("");
		try {
			// 文件寫日期可能用 - 或 /，都是台灣時間
			Instant issuedAt = LocalDateTime.parse(data.path(date).asString("").replace('/', '-'), DATE_TIME)
				.atZone(TAIPEI)
				.toInstant();
			if (invoiceNo.length() == 10) {
				return new IssuedInvoice(invoiceNo, issuedAt, data.path(random).asString(""));
			}
		}
		catch (DateTimeException ex) {
			throw failed(api, "日期格式看不懂", ex);
		}
		throw failed(api, "發票號碼不是 10 碼", null);
	}

	private static String orEmpty(String value) {
		return value == null ? "" : value;
	}

	/**
	 * @param relateNumber 我們的編號（訂單編號），綠界用它擋重複
	 * @param taxId 統一編號，沒有是 null
	 * @param loveCode 捐贈碼，不捐贈是 null
	 * @param carrierType 載具類別 1、2、3，沒有載具是 null
	 * @param salesAmount 含稅總額，要等於所有品項的加總
	 */
	public record IssueRequest(String relateNumber, String email, String taxId, String loveCode, String carrierType,
			String carrierNum, int salesAmount, List<Item> items) {
	}

	/** @param price 含稅單價 */
	public record Item(String name, int count, String unit, int price) {
	}

	public record IssuedInvoice(String invoiceNo, Instant invoiceDate, String randomNumber) {
	}

	/** @param valid 已開立而且沒有作廢、註銷 */
	public record FoundInvoice(IssuedInvoice invoice, int salesAmount, boolean valid) {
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
				String message = result.path("RtnMsg").asString("");
				log.warn("綠界發票 {} 被拒絕：RtnCode={} {}", api, result.path("RtnCode"), message);
				throw new EcpayRejectedException(result.path("RtnCode").asInt(0), message);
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
