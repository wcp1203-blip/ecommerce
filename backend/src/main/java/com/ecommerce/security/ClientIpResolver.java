package com.ecommerce.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 取得使用者真正的 IP，給登入、註冊的次數限制用（#58、#140、#171）。
 *
 * <p>
 * 瀏覽器的請求是「瀏覽器 → Vercel（Next.js 的 /api 轉發）→ 後端」，後端看到的連線 IP 永遠是 Vercel，所有人共用一個 IP。
 * 所以前端 proxy.ts 會把使用者 IP 放在 {@value #CLIENT_IP_HEADER}，並帶上和後端共用的密鑰 {@value #SECRET_HEADER}。
 *
 * <ul>
 * <li>密鑰正確 → 用前端給的 IP</li>
 * <li>沒帶密鑰、密鑰錯誤、IP 格式不對 → 用 {@code request.getRemoteAddr()}。直接打後端網址的人自己帶
 * {@value #CLIENT_IP_HEADER}，每次換一個 IP 也繞不過限制</li>
 * <li>沒設定密鑰（本機開發、直接連後端）→ 一律用 {@code getRemoteAddr()}</li>
 * </ul>
 */
@Component
public class ClientIpResolver {

	public static final String CLIENT_IP_HEADER = "X-Flover-Client-Ip";

	public static final String SECRET_HEADER = "X-Flover-Proxy-Secret";

	/** 太短的密鑰猜得到；用 openssl rand -hex 32 產生 */
	static final int MIN_SECRET_LENGTH = 32;

	/** IPv4 或 IPv6 會用到的字元，最長 45 字（IPv6 對應 IPv4 的寫法）。只檢查格式，不做 DNS 查詢 */
	private static final Pattern IP = Pattern.compile("^[0-9A-Fa-f:.]{2,45}$");

	private final byte[] secret;

	ClientIpResolver(@Value("${app.security.proxy-secret:}") String secret) {
		if (!secret.isBlank() && secret.strip().length() < MIN_SECRET_LENGTH) {
			throw new IllegalArgumentException(
					"app.security.proxy-secret（PROXY_SECRET）至少要 " + MIN_SECRET_LENGTH + " 個字元，可以用 openssl rand -hex 32 產生");
		}
		this.secret = secret.isBlank() ? null : secret.strip().getBytes(StandardCharsets.UTF_8);
	}

	public String resolve(HttpServletRequest request) {
		if (this.secret != null) {
			String sent = request.getHeader(SECRET_HEADER);
			// 固定時間比對：不讓攻擊者從回應時間一個字一個字猜出密鑰
			if (sent != null && MessageDigest.isEqual(this.secret, sent.getBytes(StandardCharsets.UTF_8))) {
				String ip = request.getHeader(CLIENT_IP_HEADER);
				if (ip != null && IP.matcher(ip).matches()) {
					return ip;
				}
			}
		}
		return request.getRemoteAddr();
	}

}
