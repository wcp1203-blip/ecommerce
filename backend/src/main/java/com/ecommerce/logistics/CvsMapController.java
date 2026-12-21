package com.ecommerce.logistics;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.regex.Pattern;

import com.ecommerce.ecpay.EcpayForm;
import com.ecommerce.ecpay.EcpayProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 超商電子地圖選門市（#24）。流程：
 *
 * <ol>
 * <li>前端 {@code POST /logistics/cvs-map} 拿到表單，自動送到綠界地圖</li>
 * <li>使用者選好門市，綠界讓瀏覽器 POST 到 {@code /ecpay/logistics/cvs-map-reply}</li>
 * <li>這裡檢查格式後 302 導回前端 {@code /checkout?method=…&storeId=…}</li>
 * </ol>
 *
 * <p>
 * 綠界的回傳<b>沒有簽章</b>，任何網站都能讓瀏覽器送假資料過來，所以內容一律當使用者輸入（#145，openapi.yaml）。
 */
@RestController
@EnableConfigurationProperties(EcpayProperties.class)
class CvsMapController {

	private static final Logger log = LoggerFactory.getLogger(CvsMapController.class);

	/** 綠界門市代號：1～6 碼英數字（openapi.yaml） */
	private static final Pattern STORE_ID = Pattern.compile("^[A-Za-z0-9]{1,6}$");

	/** 控制字元（換行、tab 等）不該出現在門市名稱、地址 */
	private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

	/** 門市名稱、地址的長度上限：實際資料遠低於這個，只是不讓假資料塞爆網址 */
	private static final int MAX_NAME = 50;

	private static final int MAX_ADDRESS = 120;

	/** 導回前端的固定路徑（相對路徑，不用請求裡的任何欄位決定） */
	static final String CHECKOUT_PATH = "/checkout";

	/** 綠界讓瀏覽器 POST 回來的路徑。經過前端的 /api 轉址，302 的相對路徑才會回到前端網域 */
	static final String REPLY_PATH = "/api/ecpay/logistics/cvs-map-reply";

	private final EcpayProperties ecpay;

	CvsMapController(EcpayProperties ecpay) {
		this.ecpay = ecpay;
	}

	record CvsMapRequest(@NotNull ShippingMethod method) {
	}

	/**
	 * 產生綠界電子地圖表單。地圖 API 不需要 CheckMacValue（綠界文件）。
	 */
	@PostMapping("/logistics/cvs-map")
	EcpayForm cvsMapForm(@Valid @RequestBody CvsMapRequest request,
			@RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent) {
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("MerchantID", this.ecpay.logistics().merchantId());
		fields.put("LogisticsType", "CVS");
		fields.put("LogisticsSubType", request.method().c2cSubType());
		// N = 取貨不付款（已經在線上刷卡）
		fields.put("IsCollection", "N");
		fields.put("ServerReplyURL", this.ecpay.frontendUrl(REPLY_PATH));
		// 0 電腦版、1 手機版地圖
		fields.put("Device", isMobile(userAgent) ? "1" : "0");
		return new EcpayForm(this.ecpay.cvsMapUrl(), fields);
	}

	/**
	 * 綠界地圖選完門市。不需要登入、不檢查 CSRF（SecurityConfig 的 /ecpay/**），只檢查格式後轉址，不寫資料庫。
	 */
	@PostMapping(path = "/ecpay/logistics/cvs-map-reply", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
	ResponseEntity<String> cvsMapReply(@RequestParam Map<String, String> params) {
		Optional<ShippingMethod> method = ShippingMethod.fromC2cSubType(params.getOrDefault("LogisticsSubType", ""));
		if (method.isEmpty()) {
			log.warn("cvs-map-reply：不接受的物流子類型 {}", sanitizeForLog(params.get("LogisticsSubType")));
			return badRequest("不支援的物流子類型");
		}
		String storeId = params.getOrDefault("CVSStoreID", "");
		if (!STORE_ID.matcher(storeId).matches()) {
			log.warn("cvs-map-reply：門市代號格式不對 {}", sanitizeForLog(storeId));
			return badRequest("門市代號格式不對");
		}

		StringJoiner query = new StringJoiner("&");
		query.add(param("method", method.get().name()));
		query.add(param("storeId", storeId));
		// 名稱、地址沒有就不帶（綠界文件沒保證一定有；7-ELEVEN 不回傳的是電話，我們沒用到）
		safeRedirectText(params.get("CVSStoreName"), MAX_NAME, STORE_NAME_ALLOWED)
				.ifPresent(name -> query.add(param("storeName", name)));
		safeRedirectText(params.get("CVSAddress"), MAX_ADDRESS, STORE_ADDRESS_ALLOWED)
				.ifPresent(addr -> query.add(param("storeAddress", addr)));
		// ExtraData 等其他欄位一律不用，轉址目標固定
		return ResponseEntity.status(HttpStatus.FOUND)
			.header(HttpHeaders.LOCATION, CHECKOUT_PATH + "?" + query)
			.build();
	}

	/**
	 * 每個值都完整 encode：{@code &}、{@code =}、{@code +}、{@code #} 都會變成 %XX，
	 * 假的門市名稱不能多塞一個 {@code &method=…} 參數進來。空白變成 {@code +}，瀏覽器的 URLSearchParams 會轉回空白。
	 */
	private static String param(String name, String value) {
		return name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	/** 去掉控制字元、前後空白，超過長度就截斷；沒有內容回 empty */
	static Optional<String> cleanText(String value, int maxLength) {
		if (value == null) {
			return Optional.empty();
		}
		String cleaned = CONTROL.matcher(value).replaceAll("").strip();
		if (cleaned.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(cleaned.codePointCount(0, cleaned.length()) > maxLength
				? cleaned.substring(0, cleaned.offsetByCodePoints(0, maxLength)) : cleaned);
	}

	/** 轉址參數用：先清理再套用白名單，不符合就丟棄 */
	private static Optional<String> safeRedirectText(String value, int maxLength, Pattern allowlist) {
		return cleanText(value, maxLength).filter(v -> allowlist.matcher(v).matches());
	}

	private static boolean isMobile(String userAgent) {
		return userAgent != null && userAgent.contains("Mobi");
	}

	private static ResponseEntity<String> badRequest(String message) {
		return ResponseEntity.badRequest().contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8)).body(message);
	}

	/** 寫 log 前去掉換行（防 log injection）並截短 */
	private static String sanitizeForLog(String value) {
		if (value == null) {
			return "null";
		}
		String cleaned = CONTROL.matcher(value).replaceAll("?");
		return cleaned.length() > 40 ? cleaned.substring(0, 40) + "…" : cleaned;
	}

	/** 轉址 query 允許字元（中文、英數、空白與常見地址標點） */
	private static final Pattern STORE_NAME_ALLOWED = Pattern.compile("^[\\p{IsHan}A-Za-z0-9 .()\\-＿_]{1,100}$");
	private static final Pattern STORE_ADDRESS_ALLOWED = Pattern.compile("^[\\p{IsHan}A-Za-z0-9 .()\\-＿_#號段弄巷路街里村鄰]{1,200}$");
}
