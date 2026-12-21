package com.ecommerce.security.ratelimit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.ecommerce.TestcontainersConfiguration;

/**
 * 登入、註冊的次數限制（#58、#140）。測試用很小的上限，每個測試用不同的 IP 和 Email，互不影響。
 */
@SpringBootTest(properties = { "app.rate-limit.login-failures-per-email.limit=3",
		"app.rate-limit.login-failures-per-ip.limit=5", "app.rate-limit.registrations-per-ip.limit=3" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthRateLimitTests {

	static final String PASSWORD = "correct-horse-battery";

	static final AtomicInteger NEXT_IP = new AtomicInteger(1);

	@Autowired
	MockMvc mvc;

	/** 每個測試一個新的 IP（203.0.113.0/24 是文件專用的位址）。 */
	static String newIp() {
		return "203.0.113." + NEXT_IP.getAndIncrement();
	}

	static String newEmail() {
		return "limit-" + UUID.randomUUID() + "@example.com";
	}

	/** 從指定 IP 送出，並帶上 CSRF token。 */
	RequestPostProcessor from(String ip) throws Exception {
		Cookie token = mvc.perform(get("/actuator/health")).andReturn().getResponse().getCookie("XSRF-TOKEN");
		return request -> {
			request.setRemoteAddr(ip);
			request.setCookies(token);
			request.addHeader("X-XSRF-TOKEN", token.getValue());
			return request;
		};
	}

	ResultActions register(String ip, String email) throws Exception {
		return mvc.perform(post("/auth/register").with(from(ip))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"email": "%s", "password": "%s", "name": "王小明"}
					""".formatted(email, PASSWORD)));
	}

	ResultActions login(String ip, String email, String password) throws Exception {
		return mvc.perform(post("/auth/login").with(from(ip))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"email": "%s", "password": "%s"}
					""".formatted(email, password)));
	}

	static void expectRateLimited(ResultActions result) throws Exception {
		result.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("RATE_LIMITED"))
			.andExpect(jsonPath("$.status").value(429))
			.andExpect(header().exists("Retry-After"));
	}

	@Nested
	class 登入失敗 {

		@Test
		void 同一個Email失敗3次後_密碼正確也擋() throws Exception {
			String email = newEmail();
			register(newIp(), email).andExpect(status().isCreated());

			// 攻擊者每次換 IP 猜同一個帳號
			for (int i = 0; i < 3; i++) {
				login(newIp(), email, "wrong-" + i).andExpect(status().isUnauthorized());
			}
			// 第 4 次就算猜對了也不讓登入，攻擊者看不出密碼對不對
			expectRateLimited(login(newIp(), email, PASSWORD));
		}

		@Test
		void Email大小寫不同算同一個() throws Exception {
			String email = newEmail();
			String ip = newIp();
			login(ip, email, "wrong").andExpect(status().isUnauthorized());
			login(ip, email.toUpperCase(), "wrong").andExpect(status().isUnauthorized());
			login(ip, " " + email + " ", "wrong").andExpect(status().isUnauthorized());
			expectRateLimited(login(ip, email, "wrong"));
		}

		@Test
		void 同一個IP失敗5次後_換帳號也擋() throws Exception {
			// 撞庫：同一個 IP 試很多不同的帳號，每個帳號只試一次
			String ip = newIp();
			for (int i = 0; i < 5; i++) {
				login(ip, newEmail(), "wrong").andExpect(status().isUnauthorized());
			}
			expectRateLimited(login(ip, newEmail(), "wrong"));

			// 其他 IP 不受影響
			login(newIp(), newEmail(), "wrong").andExpect(status().isUnauthorized());
		}

		@Test
		void 成功登入後Email的失敗次數歸零() throws Exception {
			String email = newEmail();
			register(newIp(), email).andExpect(status().isCreated());

			login(newIp(), email, "wrong").andExpect(status().isUnauthorized());
			login(newIp(), email, "wrong").andExpect(status().isUnauthorized());
			login(newIp(), email, PASSWORD).andExpect(status().isOk());

			// 歸零後又可以錯 3 次
			login(newIp(), email, "wrong").andExpect(status().isUnauthorized());
			login(newIp(), email, "wrong").andExpect(status().isUnauthorized());
			login(newIp(), email, "wrong").andExpect(status().isUnauthorized());
			expectRateLimited(login(newIp(), email, PASSWORD));
		}

		@Test
		void 成功登入不算失敗() throws Exception {
			String email = newEmail();
			String ip = newIp();
			register(newIp(), email).andExpect(status().isCreated());
			for (int i = 0; i < 6; i++) {
				login(ip, email, PASSWORD).andExpect(status().isOk());
			}
		}

		@Test
		void 欄位沒填不算失敗() throws Exception {
			String ip = newIp();
			for (int i = 0; i < 6; i++) {
				mvc.perform(post("/auth/login").with(from(ip)).contentType(MediaType.APPLICATION_JSON).content("{}"))
					.andExpect(status().isBadRequest());
			}
			login(ip, newEmail(), "wrong").andExpect(status().isUnauthorized());
		}

	}

	@Nested
	class 註冊 {

		@Test
		void 同一個IP註冊3次後擋下() throws Exception {
			String ip = newIp();
			register(ip, newEmail()).andExpect(status().isCreated());
			register(ip, newEmail()).andExpect(status().isCreated());
			register(ip, newEmail()).andExpect(status().isCreated());
			expectRateLimited(register(ip, newEmail()));

			// 其他 IP 不受影響
			register(newIp(), newEmail()).andExpect(status().isCreated());
		}

		@Test
		void Email已註冊的失敗也算_擋住大量試Email() throws Exception {
			String taken = newEmail();
			register(newIp(), taken).andExpect(status().isCreated());

			String ip = newIp();
			register(ip, taken).andExpect(status().isConflict());
			register(ip, taken).andExpect(status().isConflict());
			register(ip, taken).andExpect(status().isConflict());
			expectRateLimited(register(ip, newEmail()));
		}

	}

}
