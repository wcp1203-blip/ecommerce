package com.ecommerce.security.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import com.ecommerce.TestcontainersConfiguration;

/**
 * 部署在 proxy 後面時，rate limit 要用真正的客戶端 IP，而不是 proxy 的 IP（server.forward-headers-strategy=native）。
 *
 * <p>
 * 起真的 Tomcat：X-Forwarded-For 是 Tomcat 的 RemoteIpValve 處理的，MockMvc 不經過它。 測試從 127.0.0.1 連線，Tomcat
 * 把它當成內部 proxy，所以會相信 X-Forwarded-For；從網際網路直接連進來帶這個 header 則會被忽略。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "app.rate-limit.login-failures-per-ip.limit=2", "app.rate-limit.login-failures-per-email.limit=100" })
@Import(TestcontainersConfiguration.class)
class ForwardedIpTests {

	@LocalServerPort
	int port;

	final HttpClient http = HttpClient.newHttpClient();

	@Test
	void 經過proxy時用X_Forwarded_For的客戶端IP分開計算() throws Exception {
		String xsrf = xsrfToken();

		// 客戶端 198.51.100.7 失敗 2 次 → 第 3 次被擋
		assertThat(failLogin(xsrf, "198.51.100.7").statusCode()).isEqualTo(401);
		assertThat(failLogin(xsrf, "198.51.100.7").statusCode()).isEqualTo(401);
		HttpResponse<String> blocked = failLogin(xsrf, "198.51.100.7");
		assertThat(blocked.statusCode()).isEqualTo(429);
		assertThat(blocked.headers().firstValue("Retry-After")).isPresent();

		// 經過同一個 proxy 的另一個客戶端不受影響（如果只看 proxy 的 IP，所有人會一起被擋）
		assertThat(failLogin(xsrf, "198.51.100.8").statusCode()).isEqualTo(401);
	}

	private HttpResponse<String> failLogin(String xsrf, String clientIp) throws Exception {
		String body = """
				{"email": "xff-%s@example.com", "password": "wrong-password"}
				""".formatted(UUID.randomUUID());
		return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/auth/login"))
			.header("Content-Type", "application/json")
			.header("Cookie", "XSRF-TOKEN=" + xsrf)
			.header("X-XSRF-TOKEN", xsrf)
			.header("X-Forwarded-For", clientIp)
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build(), HttpResponse.BodyHandlers.ofString());
	}

	private String xsrfToken() throws Exception {
		HttpResponse<Void> health = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).build(),
				HttpResponse.BodyHandlers.discarding());
		String cookie = health.headers()
			.allValues("Set-Cookie")
			.stream()
			.filter(c -> c.startsWith("XSRF-TOKEN="))
			.findFirst()
			.orElseThrow();
		return cookie.substring("XSRF-TOKEN=".length(), cookie.indexOf(';'));
	}

}
