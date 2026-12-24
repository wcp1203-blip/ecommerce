package com.ecommerce.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;

/**
 * 會員註冊、登入、登出、/me（#13），照 openapi.yaml 的 Auth 標籤。 用真的 PostgreSQL（Testcontainers），每個測試用不同的
 * Email，互不影響。
 */
// 這裡的測試都從同一個 IP 大量註冊、登入，放寬次數限制；限制本身在 AuthRateLimitTests 測
@SpringBootTest(properties = { "app.rate-limit.registrations-per-ip.limit=10000",
		"app.rate-limit.login-failures-per-ip.limit=10000" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthApiTests {

	static final String PASSWORD = "correct-horse-battery";

	@Autowired
	MockMvc mvc;

	@Autowired
	SessionRepository<? extends Session> sessions;

	@Autowired
	JdbcTemplate jdbc;

	/** 和 SecurityConfigTests 一樣模擬前端：先拿 XSRF-TOKEN cookie，寫入時原樣放進 header。 */
	/** 像前端一樣帶 CSRF（見 TestRequests） */
	RequestPostProcessor xsrf() throws Exception {
		return TestRequests.xsrf(mvc);
	}

	static String newEmail() {
		return "user-" + UUID.randomUUID() + "@example.com";
	}

	static String registerJson(String email, String password) {
		return """
				{"email": "%s", "password": "%s", "name": "王小明", "phone": "0912345678"}
				""".formatted(email, password);
	}

	static String loginJson(String email, String password) {
		return """
				{"email": "%s", "password": "%s"}
				""".formatted(email, password);
	}

	/** 註冊一個帳號，回傳註冊後（已登入）的 SESSION cookie。 */
	Cookie register(String email) throws Exception {
		MvcResult result = mvc
			.perform(post("/auth/register").with(xsrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content(registerJson(email, PASSWORD)))
			.andExpect(status().isCreated())
			.andReturn();
		return TestRequests.sessionCookie(result);
	}

	/** 登入，回傳登入後的 SESSION cookie。 */
	Cookie login(String email, String password) throws Exception {
		MvcResult result = mvc
			.perform(post("/auth/login").with(xsrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content(loginJson(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return TestRequests.sessionCookie(result);
	}

	@Nested
	class 註冊 {

		@Test
		void 成功後回201並且已登入() throws Exception {
			String email = newEmail();
			MvcResult result = mvc
				.perform(post("/auth/register").with(xsrf())
					.contentType(MediaType.APPLICATION_JSON)
					.content(registerJson(email, PASSWORD)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").isNumber())
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.name").value("王小明"))
				.andExpect(jsonPath("$.phone").value("0912345678"))
				.andExpect(jsonPath("$.role").value("CUSTOMER"))
				.andExpect(jsonPath("$.createdAt").isString())
				// 回應裡絕對不能有密碼或雜湊
				.andExpect(jsonPath("$.password").doesNotExist())
				.andExpect(jsonPath("$.passwordHash").doesNotExist())
				.andReturn();

			Cookie session = TestRequests.sessionCookie(result);
			mvc.perform(get("/me").cookie(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email));
		}

		@Test
		void 請求帶role_ADMIN也只會是CUSTOMER() throws Exception {
			// #138：防止 mass assignment 自己註冊成管理員
			String email = newEmail();
			mvc.perform(post("/auth/register").with(xsrf()).contentType(MediaType.APPLICATION_JSON).content("""
					{"email": "%s", "password": "%s", "name": "壞人", "role": "ADMIN"}
					""".formatted(email, PASSWORD)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.role").value("CUSTOMER"));

			assertThat(jdbc.queryForObject("SELECT role FROM users WHERE email = ?", String.class, email))
				.isEqualTo("CUSTOMER");
		}

		@Test
		void 密碼用bcrypt雜湊不存明碼() throws Exception {
			String email = newEmail();
			register(email);

			String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
			assertThat(hash).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
		}

		@Test
		void Email不分大小寫和前後空白() throws Exception {
			String email = newEmail();
			mvc.perform(post("/auth/register").with(xsrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content(registerJson("  " + email.toUpperCase() + " ", PASSWORD)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.email").value(email));

			// 同一個 Email 換個大小寫再註冊 → 409
			mvc.perform(post("/auth/register").with(xsrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content(registerJson(email, PASSWORD)))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
		}

		@Test
		void 欄位錯誤回400並列出每個欄位() throws Exception {
			mvc.perform(post("/auth/register").with(xsrf()).contentType(MediaType.APPLICATION_JSON).content("""
					{"email": "not-an-email", "password": "short", "name": "", "phone": "0812345678"}
					"""))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[*].field").value(hasItem("email")))
				.andExpect(jsonPath("$.errors[*].field").value(hasItem("password")))
				.andExpect(jsonPath("$.errors[*].field").value(hasItem("name")))
				.andExpect(jsonPath("$.errors[*].field").value(hasItem("phone")));
		}

		@Test
		void 密碼超過72_bytes回400() throws Exception {
			// 25 個中文字 = 25 個字元，但 UTF-8 是 75 bytes，超過 bcrypt 的上限
			String tooLong = "密".repeat(25);
			mvc.perform(post("/auth/register").with(xsrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content(registerJson(newEmail(), tooLong)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[*].field").value(hasItem("password")));
		}

		@Test
		void 沒帶CSRF回403() throws Exception {
			mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content(registerJson(newEmail(), PASSWORD)))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}

	}

	@Nested
	class 登入 {

		@Test
		void 成功後可以用me取得自己() throws Exception {
			String email = newEmail();
			register(email);

			Cookie session = login(email, PASSWORD);
			mvc.perform(get("/me").cookie(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.role").value("CUSTOMER"));
		}

		@Test
		void Email大小寫不同也能登入() throws Exception {
			String email = newEmail();
			register(email);
			login(" " + email.toUpperCase(), PASSWORD);
		}

		@Test
		void 密碼錯和帳號不存在回一樣的錯誤() throws Exception {
			String email = newEmail();
			register(email);

			String wrongPassword = mvc
				.perform(post("/auth/login").with(xsrf())
					.contentType(MediaType.APPLICATION_JSON)
					.content(loginJson(email, "wrong-password")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
				.andReturn()
				.getResponse()
				.getContentAsString();

			String noSuchUser = mvc
				.perform(post("/auth/login").with(xsrf())
					.contentType(MediaType.APPLICATION_JSON)
					.content(loginJson(newEmail(), "wrong-password")))
				.andExpect(status().isUnauthorized())
				.andReturn()
				.getResponse()
				.getContentAsString();

			// 不能從回應看出「這個 Email 有沒有註冊」
			assertThat(noSuchUser).isEqualTo(wrongPassword);
		}

		@Test
		void 密碼超過72_bytes回401不是500() throws Exception {
			mvc.perform(post("/auth/login").with(xsrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content(loginJson(newEmail(), "密".repeat(25))))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
		}

		@Test
		void 登入時換新的CSRF_token() throws Exception {
			String email = newEmail();
			register(email);
			mvc.perform(post("/auth/login").with(xsrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content(loginJson(email, PASSWORD)))
				.andExpect(status().isOk())
				.andExpect(cookie().exists("XSRF-TOKEN"));
		}

		@Test
		void 沒帶CSRF回403() throws Exception {
			mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(loginJson(newEmail(), PASSWORD)))
				.andExpect(status().isForbidden());
		}

		@Test
		void 沒填欄位回400() throws Exception {
			mvc.perform(post("/auth/login").with(xsrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		}

	}

	@Nested
	class 登出 {

		@Test
		void 登出後session失效() throws Exception {
			String email = newEmail();
			Cookie session = register(email);

			mvc.perform(post("/auth/logout").with(xsrf()).cookie(session))
				.andExpect(status().isNoContent())
				.andExpect(cookie().maxAge("SESSION", 0));

			// server 端（Redis）的 session 已刪除
			String sessionId = new String(Base64.getDecoder().decode(session.getValue()), StandardCharsets.UTF_8);
			assertThat(sessions.findById(sessionId)).isNull();
			mvc.perform(get("/me").cookie(session)).andExpect(status().isUnauthorized());
		}

		@Test
		void 沒登入也回204() throws Exception {
			mvc.perform(post("/auth/logout").with(xsrf())).andExpect(status().isNoContent());
		}

		@Test
		void 沒帶CSRF回403() throws Exception {
			// 不然別的網站可以偷偷讓使用者登出
			mvc.perform(post("/auth/logout")).andExpect(status().isForbidden());
		}

	}

	@Nested
	class 目前會員與角色 {

		@Test
		void 沒登入回401() throws Exception {
			mvc.perform(get("/me"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		}

		@Test
		void 一般會員進不了後台() throws Exception {
			Cookie session = register(newEmail());
			mvc.perform(get("/admin/products").cookie(session)).andExpect(status().isForbidden());
		}

		@Test
		void 資料庫指定為ADMIN的帳號登入後可以進後台() throws Exception {
			String email = newEmail();
			register(email);
			// ADMIN 只能在資料庫手動指定（#138）
			jdbc.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", email);

			Cookie session = login(email, PASSWORD);
			int status = mvc.perform(get("/admin/products").cookie(session)).andReturn().getResponse().getStatus();
			assertThat(status).isNotIn(401, 403);
			mvc.perform(get("/me").cookie(session)).andExpect(jsonPath("$.role").value("ADMIN"));
		}

		@Test
		void session裡不存密碼雜湊() throws Exception {
			String email = newEmail();
			register(email);
			Cookie session = login(email, PASSWORD);

			// session 存在 Redis：用 cookie 裡的 session ID（Base64 編碼）去 Redis 讀出來檢查
			String sessionId = new String(Base64.getDecoder().decode(session.getValue()), StandardCharsets.UTF_8);
			SecurityContext context = sessions.findById(sessionId).getAttribute("SPRING_SECURITY_CONTEXT");
			AuthenticatedUser principal = (AuthenticatedUser) context.getAuthentication().getPrincipal();
			assertThat(principal.getPassword()).isNull();
			assertThat(context.getAuthentication().getCredentials()).isNull();
			assertThat(principal.getAuthorities()).extracting(GrantedAuthority::getAuthority).contains("ROLE_CUSTOMER");
			assertThat(principal.toString()).doesNotContain(email);
		}

	}

}
