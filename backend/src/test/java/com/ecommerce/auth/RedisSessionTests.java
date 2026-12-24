package com.ecommerce.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.ecommerce.TestcontainersConfiguration;

/**
 * 確認登入狀態真的存在 Redis，而不是後端記憶體（#40）。
 *
 * <p>
 * 「後端重啟後還是登入狀態」很難在測試裡真的重啟，所以反過來證明：session 在 Redis 裡找得到；
 * 從 Redis 刪掉它，同一個 cookie 就立刻變成未登入。代表後端每次都去 Redis 查，記憶體裡沒有留一份，
 * 重啟或換一台後端都不影響。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class RedisSessionTests {

	/** application.properties 的 spring.session.data.redis.namespace ＋ Spring Session 固定的 ":sessions:" */
	private static final String SESSION_KEY_PREFIX = "ecommerce:session:sessions:";

	@LocalServerPort
	int port;

	@Autowired
	StringRedisTemplate redis;

	final HttpClient http = HttpClient.newHttpClient();

	@Test
	void 登入狀態存在Redis_刪掉就變成未登入() throws Exception {
		String cookie = registerAndGetSessionCookie();
		String key = SESSION_KEY_PREFIX + sessionIdOf(cookie);

		assertThat(redis.hasKey(key)).as("Redis 裡要有這個 session").isTrue();
		assertThat(getMe(cookie).statusCode()).isEqualTo(200);

		redis.delete(key);

		assertThat(getMe(cookie).statusCode()).as("Redis 沒有了就是沒登入").isEqualTo(401);
	}

	@Test
	void session有到期時間_和閒置登出的設定一致() throws Exception {
		String key = SESSION_KEY_PREFIX + sessionIdOf(registerAndGetSessionCookie());

		// server.servlet.session.timeout 預設 2h：Redis 會在時間到時自動刪掉，不會一直佔空間
		Duration ttl = Duration.ofSeconds(redis.getExpire(key));
		assertThat(ttl).isPositive().isLessThanOrEqualTo(Duration.ofHours(2));
	}

	@Test
	void 登出後Redis裡的session被刪掉() throws Exception {
		String cookie = registerAndGetSessionCookie();
		String key = SESSION_KEY_PREFIX + sessionIdOf(cookie);

		HttpResponse<String> logout = post("/auth/logout", cookie, "");

		assertThat(logout.statusCode()).isEqualTo(204);
		assertThat(redis.hasKey(key)).isFalse();
	}

	// ───────────── 小工具 ─────────────

	/** 註冊一個新會員（註冊成功就算登入），回傳 SESSION cookie 的值 */
	private String registerAndGetSessionCookie() throws Exception {
		HttpResponse<String> register = post("/auth/register", null, """
				{"email": "redis-%s@example.com", "password": "correct-horse-battery", "name": "王小明"}
				""".formatted(UUID.randomUUID()));
		assertThat(register.statusCode()).isEqualTo(201);
		return cookieValue(register.headers().allValues("Set-Cookie"), "SESSION");
	}

	/** Spring Session 的 cookie 值是 session ID 的 Base64 編碼，解開才是 Redis key 裡的 ID */
	private static String sessionIdOf(String cookie) {
		return new String(Base64.getDecoder().decode(cookie), StandardCharsets.UTF_8);
	}

	private HttpResponse<String> getMe(String session) throws Exception {
		return http.send(HttpRequest.newBuilder(uri("/me")).header("Cookie", "SESSION=" + session).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	/** 像前端一樣：先拿 XSRF-TOKEN cookie，再放進 X-XSRF-TOKEN header */
	private HttpResponse<String> post(String path, String session, String json) throws Exception {
		HttpResponse<Void> health = http.send(HttpRequest.newBuilder(uri("/actuator/health")).build(),
				HttpResponse.BodyHandlers.discarding());
		String xsrf = cookieValue(health.headers().allValues("Set-Cookie"), "XSRF-TOKEN");

		String cookies = "XSRF-TOKEN=" + xsrf + (session == null ? "" : "; SESSION=" + session);
		return http.send(HttpRequest.newBuilder(uri(path))
			.header("Content-Type", "application/json")
			.header("Cookie", cookies)
			.header("X-XSRF-TOKEN", xsrf)
			.POST(HttpRequest.BodyPublishers.ofString(json))
			.build(), HttpResponse.BodyHandlers.ofString());
	}

	private static String cookieValue(List<String> setCookies, String name) {
		return setCookies.stream()
			.filter(c -> c.startsWith(name + "="))
			.map(c -> c.substring(name.length() + 1, c.indexOf(';') < 0 ? c.length() : c.indexOf(';')))
			.findFirst()
			.orElseThrow(() -> new AssertionError("沒有 " + name + " cookie：" + setCookies));
	}

	private URI uri(String path) {
		return URI.create("http://localhost:" + port + path);
	}

}
