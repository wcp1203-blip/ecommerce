package com.ecommerce.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecommerce.TestcontainersConfiguration;

/**
 * 驗證 SecurityConfig 的規則。用測試專用的假 API 模擬 openapi.yaml 的各種路徑，
 * 這樣不用等真正的 API 寫好就能測，之後 API 進來也不受影響。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, SecurityConfigTests.FakeApi.class })
class SecurityConfigTests {

	@Autowired
	MockMvc mvc;

	/**
	 * 模擬前端的做法：先打一個 API 拿到 XSRF-TOKEN cookie，之後寫入時把 cookie 值原樣放進 X-XSRF-TOKEN header。
	 *
	 * <p>
	 * 不用 Spring Security 測試工具的 csrf()：它送的是遮罩過的 token，和真正前端送的不一樣。
	 */
	RequestPostProcessor xsrf() throws Exception {
		Cookie token = mvc.perform(get("/products")).andReturn().getResponse().getCookie("XSRF-TOKEN");
		return request -> {
			request.setCookies(token);
			request.addHeader("X-XSRF-TOKEN", token.getValue());
			return request;
		};
	}

	/** 帶了 cookie 但 header 的值不對（例如攻擊者偽造的請求）。 */
	RequestPostProcessor wrongXsrf() throws Exception {
		Cookie token = mvc.perform(get("/products")).andReturn().getResponse().getCookie("XSRF-TOKEN");
		return request -> {
			request.setCookies(token);
			request.addHeader("X-XSRF-TOKEN", "forged-token");
			return request;
		};
	}

	@Nested
	class 後台限ADMIN {

		@Test
		void 沒登入回401() throws Exception {
			mvc.perform(get("/admin/products"))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentTypeCompatibleWith("application/problem+json"))
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
				.andExpect(jsonPath("$.status").value(401));
		}

		@Test
		void 一般會員回403() throws Exception {
			mvc.perform(get("/admin/products").with(user("customer").roles("CUSTOMER")))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}

		@Test
		void ADMIN可以讀取() throws Exception {
			mvc.perform(get("/admin/products").with(user("admin").roles("ADMIN")))
				.andExpect(status().isOk());
		}

		@Test
		void ADMIN寫入也要帶CSRF() throws Exception {
			mvc.perform(post("/admin/products").with(user("admin").roles("ADMIN")))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));

			mvc.perform(post("/admin/products").with(user("admin").roles("ADMIN")).with(xsrf()))
				.andExpect(status().isOk());
		}

		@Test
		void 一般會員帶CSRF也不能寫入() throws Exception {
			mvc.perform(patch("/admin/variants/1").with(user("customer").roles("CUSTOMER")).with(xsrf()))
				.andExpect(status().isForbidden());
		}

	}

	@Nested
	class 公開API {

		@Test
		void 商品列表與詳細頁不用登入() throws Exception {
			mvc.perform(get("/products")).andExpect(status().isOk());
			mvc.perform(get("/products/black-tee")).andExpect(status().isOk());
			mvc.perform(get("/shipping-methods")).andExpect(status().isOk());
		}

		@Test
		void 健康檢查不用登入() throws Exception {
			mvc.perform(get("/actuator/health")).andExpect(status().isOk());
		}

		@Test
		void 登入API不用登入但要帶CSRF() throws Exception {
			mvc.perform(post("/auth/login")).andExpect(status().isForbidden());
			mvc.perform(post("/auth/login").with(xsrf())).andExpect(status().isOk());
		}

		@Test
		void 綠界回呼不檢查CSRF() throws Exception {
			mvc.perform(post("/ecpay/payment/notify")).andExpect(status().isOk());
		}

		@Test
		void 綠界路徑只開放POST() throws Exception {
			mvc.perform(get("/ecpay/payment/notify")).andExpect(status().isUnauthorized());
		}

	}

	@Nested
	class 其他API預設要登入 {

		@Test
		void 購物車和訂單沒登入回401() throws Exception {
			mvc.perform(get("/cart")).andExpect(status().isUnauthorized());
			mvc.perform(get("/orders")).andExpect(status().isUnauthorized());
			mvc.perform(get("/me")).andExpect(status().isUnauthorized());
		}

		@Test
		void 登入後可以讀取() throws Exception {
			mvc.perform(get("/cart").with(user("customer").roles("CUSTOMER"))).andExpect(status().isOk());
		}

		@Test
		void 登入後寫入沒帶CSRF回403() throws Exception {
			mvc.perform(delete("/cart/items/1").with(user("customer").roles("CUSTOMER")))
				.andExpect(status().isForbidden());
			mvc.perform(delete("/cart/items/1").with(user("customer").roles("CUSTOMER")).with(xsrf()))
				.andExpect(status().isOk());
		}

		@Test
		void 不存在的路徑也是先要求登入() throws Exception {
			mvc.perform(get("/no-such-api")).andExpect(status().isUnauthorized());
		}

	}

	@Nested
	class CSRF_cookie {

		@Test
		void 第一次請求就發XSRF_TOKEN給前端() throws Exception {
			mvc.perform(get("/products"))
				.andExpect(cookie().exists("XSRF-TOKEN"))
				.andExpect(cookie().httpOnly("XSRF-TOKEN", false))
				.andExpect(cookie().secure("XSRF-TOKEN", true))
				.andExpect(cookie().sameSite("XSRF-TOKEN", "Lax"));
		}

		@Test
		void header的token不對回403() throws Exception {
			mvc.perform(post("/auth/login").with(wrongXsrf()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}

	}

	@Nested
	class 不開放Spring內建頁面 {

		@Test
		void 沒有內建登入頁和Basic登入() throws Exception {
			mvc.perform(get("/login")).andExpect(status().isUnauthorized());
			mvc.perform(get("/admin/products").header("Authorization", "Basic dXNlcjpwYXNzd29yZA=="))
				.andExpect(status().isUnauthorized());
		}

	}

	/**
	 * 測試用的假 API，路徑照 openapi.yaml。直接放在測試類別裡，Spring Boot 不會把它掃進其他測試。
	 */
	@RestController
	static class FakeApi {

		@GetMapping({ "/admin/products", "/products", "/products/{slug}", "/shipping-methods", "/cart", "/orders",
				"/me" })
		String read() {
			return "ok";
		}

		@PostMapping({ "/admin/products", "/auth/login", "/ecpay/payment/notify" })
		String create() {
			return "ok";
		}

		@PatchMapping("/admin/variants/{id}")
		String update() {
			return "ok";
		}

		@DeleteMapping("/cart/items/{id}")
		String remove() {
			return "ok";
		}

	}

}
