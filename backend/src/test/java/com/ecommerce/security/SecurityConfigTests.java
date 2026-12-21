package com.ecommerce.security;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.ecommerce.TestcontainersConfiguration;

/**
 * 驗證 SecurityConfig 的規則，路徑照 openapi.yaml。
 *
 * <p>
 * 放行或擋下是在 filter 決定的，還沒進到 Controller。所以「被放行」只檢查不是 401／403（{@link #passesSecurity()}），
 * 不管那支 API 寫好了沒有、回 200 還是 404 還是 400，這裡的測試都不受影響。
 *
 * <p>
 * 不要在這裡寫假的 {@code @RestController}：測試類別也會被 component scan 掃到，路徑會和真正的 API 衝突，
 * 讓其他測試全部變成 500（PR #101 踩過）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class SecurityConfigTests {

	@Autowired
	MockMvc mvc;

	/** 通過了 Security 的檢查：不是 401（要登入）也不是 403（沒權限或 CSRF 錯誤）。 */
	static ResultMatcher passesSecurity() {
		return result -> assertThat(result.getResponse().getStatus())
			.as("%s %s 應該通過 Security", result.getRequest().getMethod(), result.getRequest().getRequestURI())
			.isNotIn(401, 403);
	}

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
				.andExpect(passesSecurity());
		}

		@Test
		void ADMIN寫入也要帶CSRF() throws Exception {
			mvc.perform(post("/admin/products").with(user("admin").roles("ADMIN")))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));

			mvc.perform(post("/admin/products").with(user("admin").roles("ADMIN")).with(xsrf()))
				.andExpect(passesSecurity());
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
			mvc.perform(get("/products")).andExpect(passesSecurity());
			mvc.perform(get("/products/black-tee")).andExpect(passesSecurity());
			mvc.perform(get("/shipping-methods")).andExpect(passesSecurity());
		}

		@Test
		void 健康檢查不用登入() throws Exception {
			mvc.perform(get("/actuator/health")).andExpect(status().isOk());
		}

		@Test
		void 登入API不用登入但要帶CSRF() throws Exception {
			mvc.perform(post("/auth/login")).andExpect(status().isForbidden());
			mvc.perform(post("/auth/login").with(xsrf())).andExpect(passesSecurity());
		}

		@Test
		void 綠界回呼不檢查CSRF() throws Exception {
			mvc.perform(post("/ecpay/payment/notify")).andExpect(passesSecurity());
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
			mvc.perform(get("/cart").with(user("customer").roles("CUSTOMER"))).andExpect(passesSecurity());
		}

		@Test
		void 登入後寫入沒帶CSRF回403() throws Exception {
			mvc.perform(delete("/cart/items/1").with(user("customer").roles("CUSTOMER")))
				.andExpect(status().isForbidden());
			mvc.perform(delete("/cart/items/1").with(user("customer").roles("CUSTOMER")).with(xsrf()))
				.andExpect(passesSecurity());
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

}
