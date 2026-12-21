package com.ecommerce.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import com.ecommerce.TestcontainersConfiguration;

/**
 * 用真的 HTTP server 確認瀏覽器拿到的 SESSION cookie 屬性（#13、#46）。
 *
 * <p>
 * MockMvc 不經過 Tomcat，看不到真正的 Set-Cookie，所以這裡另外起一個 server、用 HttpClient 打。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class SessionCookieTests {

	@LocalServerPort
	int port;

	final HttpClient http = HttpClient.newHttpClient();

	@Test
	void 註冊後的SESSION_cookie是HttpOnly_Secure_SameSite_Lax() throws Exception {
		// 先拿 XSRF-TOKEN，像前端一樣
		HttpResponse<Void> health = http.send(HttpRequest.newBuilder(uri("/actuator/health")).build(),
				HttpResponse.BodyHandlers.discarding());
		String xsrf = cookieValue(health.headers().allValues("Set-Cookie"), "XSRF-TOKEN");

		String body = """
				{"email": "cookie-%s@example.com", "password": "correct-horse-battery", "name": "王小明"}
				""".formatted(UUID.randomUUID());
		HttpResponse<String> register = http.send(HttpRequest.newBuilder(uri("/auth/register"))
			.header("Content-Type", "application/json")
			.header("Cookie", "XSRF-TOKEN=" + xsrf)
			.header("X-XSRF-TOKEN", xsrf)
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build(), HttpResponse.BodyHandlers.ofString());

		assertThat(register.statusCode()).isEqualTo(201);
		List<String> setCookies = register.headers().allValues("Set-Cookie");
		String session = setCookies.stream().filter(c -> c.startsWith("SESSION=")).findFirst().orElseThrow();
		assertThat(session).contains("HttpOnly").contains("Secure").containsIgnoringCase("SameSite=Lax");
		// 不能用 Tomcat 預設的 JSESSIONID，也不能把 session ID 放進網址
		assertThat(setCookies).noneMatch(c -> c.startsWith("JSESSIONID="));
		assertThat(register.body()).doesNotContain("jsessionid");
	}

	@Test
	void 登入後換新的session_ID_舊的ID失效() throws Exception {
		// 防 session fixation：攻擊者讓受害者帶著一個已知的 session ID 去登入，登入後那個 ID 必須作廢
		String xsrf = xsrfToken();
		String email = "fixation-" + UUID.randomUUID() + "@example.com";
		HttpResponse<String> register = post("/auth/register", xsrf, null, """
				{"email": "%s", "password": "correct-horse-battery", "name": "王小明"}
				""".formatted(email));
		String oldSession = cookieValue(register.headers().allValues("Set-Cookie"), "SESSION");

		HttpResponse<String> login = post("/auth/login", xsrf, oldSession, """
				{"email": "%s", "password": "correct-horse-battery"}
				""".formatted(email));
		assertThat(login.statusCode()).isEqualTo(200);
		String newSession = cookieValue(login.headers().allValues("Set-Cookie"), "SESSION");

		assertThat(newSession).isNotEqualTo(oldSession);
		assertThat(getMe(oldSession).statusCode()).isEqualTo(401);
		assertThat(getMe(newSession).statusCode()).isEqualTo(200);
	}

	@Test
	void 登出後舊的session_ID不能再用() throws Exception {
		String xsrf = xsrfToken();
		HttpResponse<String> register = post("/auth/register", xsrf, null, """
				{"email": "logout-%s@example.com", "password": "correct-horse-battery", "name": "王小明"}
				""".formatted(UUID.randomUUID()));
		String session = cookieValue(register.headers().allValues("Set-Cookie"), "SESSION");
		assertThat(getMe(session).statusCode()).isEqualTo(200);

		HttpResponse<String> logout = post("/auth/logout", xsrf, session, "");
		assertThat(logout.statusCode()).isEqualTo(204);
		// 就算有人事先偷到 cookie，登出後也沒用了（server 端 session 已刪除）
		assertThat(getMe(session).statusCode()).isEqualTo(401);
	}

	private String xsrfToken() throws Exception {
		HttpResponse<Void> health = http.send(HttpRequest.newBuilder(uri("/actuator/health")).build(),
				HttpResponse.BodyHandlers.discarding());
		return cookieValue(health.headers().allValues("Set-Cookie"), "XSRF-TOKEN");
	}

	private HttpResponse<String> post(String path, String xsrf, String session, String json) throws Exception {
		String cookies = "XSRF-TOKEN=" + xsrf + ((session == null) ? "" : "; SESSION=" + session);
		return http.send(HttpRequest.newBuilder(uri(path))
			.header("Content-Type", "application/json")
			.header("Cookie", cookies)
			.header("X-XSRF-TOKEN", xsrf)
			.POST(HttpRequest.BodyPublishers.ofString(json))
			.build(), HttpResponse.BodyHandlers.ofString());
	}

	private HttpResponse<String> getMe(String session) throws Exception {
		return http.send(HttpRequest.newBuilder(uri("/me")).header("Cookie", "SESSION=" + session).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	private URI uri(String path) {
		return URI.create("http://localhost:" + port + path);
	}

	private static String cookieValue(List<String> setCookies, String name) {
		return setCookies.stream()
			.filter(c -> c.startsWith(name + "="))
			.map(c -> c.substring(name.length() + 1, c.indexOf(';')))
			.findFirst()
			.orElseThrow();
	}

}
