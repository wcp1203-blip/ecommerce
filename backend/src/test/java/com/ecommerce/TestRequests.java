package com.ecommerce;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.Arrays;
import java.util.stream.Stream;

import jakarta.servlet.http.Cookie;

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

	/** 加一個 cookie，保留請求原本的 cookie（例如 SESSION），不要整個蓋掉 */
	private static void addCookie(MockHttpServletRequest request, Cookie cookie) {
		Cookie[] existing = request.getCookies() == null ? new Cookie[0] : request.getCookies();
		request.setCookies(Stream.concat(Arrays.stream(existing), Stream.of(cookie)).toArray(Cookie[]::new));
	}

}
