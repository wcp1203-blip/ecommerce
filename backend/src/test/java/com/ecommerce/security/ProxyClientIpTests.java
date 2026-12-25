package com.ecommerce.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;

/**
 * 經過前端 /api 轉發時，用前端告訴我們的使用者 IP 算次數限制（#171）。
 *
 * <p>
 * MockMvc 的請求都從 127.0.0.1 來，就像正式環境所有請求都從 Vercel 來：只看連線的 IP 的話，所有人會一起被擋。
 */
@SpringBootTest(properties = { "app.rate-limit.login-failures-per-ip.limit=2",
		"app.rate-limit.login-failures-per-email.limit=100", "app.rate-limit.registrations-per-ip.limit=1",
		"app.security.proxy-secret=" + ProxyClientIpTests.SECRET })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProxyClientIpTests {

	static final String SECRET = "test-proxy-secret-0123456789abcdef"; // gitleaks:allow 測試用的假密鑰

	static final AtomicInteger NEXT_FRONTEND = new AtomicInteger(1);

	@Autowired
	MockMvc mvc;

	/** 這個測試的「前端」IP */
	String frontendIp;

	@BeforeEach
	void newFrontendIp() {
		frontendIp = "10.9.0." + NEXT_FRONTEND.getAndIncrement();
	}

	@Test
	void 前端帶正確密鑰時_不同使用者IP分開計算() throws Exception {
		failLogin(viaProxy("198.51.100.7", SECRET)).andExpect(status().isUnauthorized());
		failLogin(viaProxy("198.51.100.7", SECRET)).andExpect(status().isUnauthorized());
		failLogin(viaProxy("198.51.100.7", SECRET)).andExpect(status().isTooManyRequests());

		// 同樣從前端（127.0.0.1）轉過來的另一個使用者不受影響
		failLogin(viaProxy("198.51.100.8", SECRET)).andExpect(status().isUnauthorized());
	}

	@Test
	void 註冊也用使用者IP計算() throws Exception {
		register(viaProxy("203.0.113.21", SECRET)).andExpect(status().isCreated());
		register(viaProxy("203.0.113.21", SECRET)).andExpect(status().isTooManyRequests());

		register(viaProxy("203.0.113.22", SECRET)).andExpect(status().isCreated());
	}

	@Test
	void 密鑰錯誤或沒帶密鑰_不採用IP_header() throws Exception {
		// 直接打後端網址的人自己帶 X-Flover-Client-Ip，每次換一個 IP 想繞過限制：不採用，照連線的 IP 算
		failLogin(viaProxy("192.0.2.1", "wrong-secret")).andExpect(status().isUnauthorized());
		failLogin(viaProxy("192.0.2.2", null)).andExpect(status().isUnauthorized());
		failLogin(viaProxy("192.0.2.3", "wrong-secret")).andExpect(status().isTooManyRequests());
	}

	@Test
	void IP格式不對_不採用() throws Exception {
		// 密鑰正確但 IP 欄位是奇怪的值：照連線的 IP 算，不拿來當 key
		failLogin(viaProxy("not-an-ip", SECRET)).andExpect(status().isUnauthorized());
		failLogin(viaProxy("x".repeat(500), SECRET)).andExpect(status().isUnauthorized());
		failLogin(viaProxy("", SECRET)).andExpect(status().isTooManyRequests());
	}

	/**
	 * 模擬前端 proxy.ts 轉發的請求：同一個測試裡的請求都從同一個「前端」IP 連進來（正式環境就是 Vercel 的 IP）。
	 * 每個測試換一個前端 IP，計數不會互相影響。
	 */
	private RequestPostProcessor viaProxy(String clientIp, String secret) {
		return request -> {
			request.setRemoteAddr(frontendIp);
			request.addHeader(ClientIpResolver.CLIENT_IP_HEADER, clientIp);
			if (secret != null) {
				request.addHeader(ClientIpResolver.SECRET_HEADER, secret);
			}
			return request;
		};
	}

	private ResultActions failLogin(RequestPostProcessor proxy) throws Exception {
		return send(proxy, "/auth/login", """
				{"email": "proxy-%s@example.com", "password": "wrong-password"}
				""".formatted(UUID.randomUUID()));
	}

	private ResultActions register(RequestPostProcessor proxy) throws Exception {
		return send(proxy, "/auth/register", """
				{"email": "proxy-%s@example.com", "password": "correct-horse-battery", "name": "王小明"}
				""".formatted(UUID.randomUUID()));
	}

	private ResultActions send(RequestPostProcessor proxy, String path, String body) throws Exception {
		return mvc.perform(post(path).with(proxy)
			.with(TestRequests.xsrf(mvc))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

}
