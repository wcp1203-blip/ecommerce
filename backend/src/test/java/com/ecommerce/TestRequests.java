package com.ecommerce;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.servlet.http.Cookie;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * MockMvc 測試共用的小工具：照真正前端的方式帶登入狀態和 CSRF token。
 *
 * <ul>
 * <li>登入狀態：帶 {@code SESSION} cookie。session 存在 Redis（#40），後端只認 cookie，
 * 不能再用 MockMvc 的 {@code .session(MockHttpSession)}，那個假 session 會被忽略</li>
 * <li>CSRF：先拿真的 {@code XSRF-TOKEN} cookie 再放進 header。不要用 Spring Security 的 {@code csrf()}：
 * 它會把共用測試環境的 CSRF 設定換成「存在 session 裡」的假版本，之後每個請求都會多建一個 session，
 * 其他測試看到的 cookie 也跟著不對</li>
 * </ul>
 */
public final class TestRequests {

	private TestRequests() {
	}

	/** 像前端一樣帶 CSRF：cookie XSRF-TOKEN ＋ header X-XSRF-TOKEN（值相同） */
	public static RequestPostProcessor xsrf(MockMvc mvc) throws Exception {
		Cookie token = mvc.perform(get("/actuator/health")).andReturn().getResponse().getCookie("XSRF-TOKEN");
		if (token == null) {
			throw new AssertionError("後端沒有發 XSRF-TOKEN cookie");
		}
		return request -> {
			addCookie(request, token);
			request.addHeader("X-XSRF-TOKEN", token.getValue());
			return request;
		};
	}

	/** 註冊、登入的回應裡後端發的 SESSION cookie，之後的請求用 {@code .cookie(session)} 帶上 */
	public static Cookie sessionCookie(MvcResult result) {
		Cookie session = result.getResponse().getCookie("SESSION");
		if (session == null) {
			throw new AssertionError("回應裡沒有 SESSION cookie");
		}
		return session;
	}

	/**
	 * 建一個真的管理員帳號並登入，回傳 SESSION cookie。
	 *
	 * <p>
	 * 不用 Spring Security 的 {@code user("admin").roles("ADMIN")}：那個假使用者不是我們的 AuthenticatedUser，
	 * controller 的 {@code @AuthenticationPrincipal AuthenticatedUser me} 會拿到 null，寫稽核紀錄時不知道是誰（#136）。
	 * 註冊 API 只會建 CUSTOMER，所以註冊後直接改資料庫的 role，再登入（登入時才把 role 放進 session）。
	 */
	public static Cookie adminSession(MockMvc mvc, JdbcTemplate jdbc) throws Exception {
		String email = "admin-" + UUID.randomUUID() + "@example.com";
		String body = "{\"email\": \"" + email + "\", \"password\": \"correct-horse-battery\", \"name\": \"管理員\"}";
		mvc.perform(post("/auth/register").with(xsrf(mvc)).contentType(MediaType.APPLICATION_JSON).content(body));
		jdbc.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", email);
		return sessionCookie(mvc
			.perform(post("/auth/login").with(xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"" + email + "\", \"password\": \"correct-horse-battery\"}"))
			.andReturn());
	}

	/** {@link #adminSession} 建的管理員的 users.id */
	public static long userIdOf(MockMvc mvc, Cookie session) throws Exception {
		String me = mvc.perform(get("/me").cookie(session)).andReturn().getResponse().getContentAsString();
		return ((Number) com.jayway.jsonpath.JsonPath.read(me, "$.id")).longValue();
	}

	/** 加一個 cookie，保留請求原本的 cookie（例如 SESSION），不要整個蓋掉 */
	private static void addCookie(MockHttpServletRequest request, Cookie cookie) {
		Cookie[] existing = request.getCookies() == null ? new Cookie[0] : request.getCookies();
		request.setCookies(Stream.concat(Arrays.stream(existing), Stream.of(cookie)).toArray(Cookie[]::new));
	}

}
