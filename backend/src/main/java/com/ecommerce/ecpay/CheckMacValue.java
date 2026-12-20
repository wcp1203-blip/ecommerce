package com.ecommerce.ecpay;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * 綠界 CheckMacValue 檢查碼：產生（送給綠界的參數）和驗證（綠界的回呼通知）。
 *
 * <p>
 * 演算法照綠界官方文件：
 * <ul>
 * <li>金流（全方位金流 AIO，SHA256）：https://developers.ecpay.com.tw/?p=2902</li>
 * <li>物流（MD5）：https://developers.ecpay.com.tw/?p=7424</li>
 * </ul>
 * <ol>
 * <li>拿掉 CheckMacValue 本身，其他參數依名稱 A–Z 排序，用 {@code &} 串起來</li>
 * <li>前面加 {@code HashKey=...&}，後面加 {@code &HashIV=...}</li>
 * <li>整串做 URL encode（綠界的「.NET 編碼」：空白變 {@code +}，{@code - _ . ! * ( )} 不編碼）</li>
 * <li>轉小寫</li>
 * <li>做雜湊（金流 SHA256、物流 MD5）</li>
 * <li>轉大寫</li>
 * </ol>
 *
 * <p>
 * 安全注意事項：
 * <ul>
 * <li>HashKey、HashIV 只能從環境變數讀進來，不能寫在程式碼或 git 裡（交給潘設定，見 #72）</li>
 * <li>{@link #verify} 用固定時間比對，避免從回應時間猜出正確的檢查碼</li>
 * <li>{@link #toString()} 不會印出 HashKey、HashIV，放進 log 也安全</li>
 * </ul>
 */
public final class CheckMacValue {

	/** 參數裡放檢查碼的欄位名稱。 */
	public static final String PARAM = "CheckMacValue";

	public enum Algorithm {

		/** 全方位金流（付款、付款結果通知）。 */
		SHA256("SHA-256"),

		/** 物流（電子地圖、物流單、物流狀態通知）。 */
		MD5("MD5");

		private final String jcaName;

		Algorithm(String jcaName) {
			this.jcaName = jcaName;
		}

	}

	private final String hashKey;

	private final String hashIv;

	private final Algorithm algorithm;

	public CheckMacValue(String hashKey, String hashIv, Algorithm algorithm) {
		this.hashKey = requireText(hashKey, "HashKey");
		this.hashIv = requireText(hashIv, "HashIV");
		this.algorithm = Objects.requireNonNull(algorithm, "algorithm");
	}

	/**
	 * 算出這組參數的檢查碼。參數裡如果已經有 CheckMacValue 會被忽略；值是 null 當作空字串。
	 */
	public String sign(Map<String, String> params) {
		Objects.requireNonNull(params, "params");

		// 依參數名稱 A–Z 排序（不分大小寫，和綠界 SDK 一致）
		TreeMap<String, String> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		params.forEach((name, value) -> {
			if (!PARAM.equalsIgnoreCase(name)) {
				sorted.put(name, value == null ? "" : value);
			}
		});

		StringJoiner raw = new StringJoiner("&", "HashKey=" + hashKey + "&", "&HashIV=" + hashIv);
		raw.setEmptyValue("HashKey=" + hashKey + "&HashIV=" + hashIv);
		sorted.forEach((name, value) -> raw.add(name + "=" + value));

		byte[] digest = digest(encodeLikeDotNet(raw.toString()));
		return HexFormat.of().withUpperCase().formatHex(digest);
	}

	/**
	 * 驗證綠界送來的參數（含 CheckMacValue）是否被竄改。沒有 CheckMacValue 或對不上都回 false。
	 */
	public boolean verify(Map<String, String> params) {
		Objects.requireNonNull(params, "params");
		String received = params.entrySet()
			.stream()
			.filter(e -> PARAM.equalsIgnoreCase(e.getKey()))
			.map(Map.Entry::getValue)
			.findFirst()
			.orElse(null);
		if (received == null || received.isBlank()) {
			return false;
		}
		byte[] expected = sign(params).getBytes(StandardCharsets.US_ASCII);
		byte[] actual = received.strip().toUpperCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
		// 固定時間比對：不管錯在第幾個字，花的時間都一樣
		return MessageDigest.isEqual(expected, actual);
	}

	/**
	 * 綠界規定的 URL encode（官方文件的「.NET 編碼(ecpay)」），並轉成小寫。
	 *
	 * <p>
	 * Java 的 URLEncoder 和 PHP 的 urlencode 一樣會把 {@code ! ( )} 編碼，所以要照官方的轉換表換回來。
	 * 轉換表裡的 {@code - _ . *} Java 本來就不編碼，一起列出來是為了和官方文件對照。
	 */
	static String encodeLikeDotNet(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8)
			.toLowerCase(Locale.ROOT)
			.replace("%2d", "-")
			.replace("%5f", "_")
			.replace("%2e", ".")
			.replace("%21", "!")
			.replace("%2a", "*")
			.replace("%28", "(")
			.replace("%29", ")");
	}

	private byte[] digest(String value) {
		try {
			return MessageDigest.getInstance(algorithm.jcaName).digest(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException ex) {
			// SHA-256 和 MD5 是每個 Java 都必須提供的演算法，不會發生
			throw new IllegalStateException(ex);
		}
	}

	private static String requireText(String value, String name) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(name + " 不能是空的，請確認環境變數有設定");
		}
		return value;
	}

	@Override
	public String toString() {
		return "CheckMacValue[algorithm=" + algorithm + ", hashKey=***, hashIv=***]";
	}

}
