package com.ecommerce.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/**
 * Spring Security 基本設定（#57、#14）。路徑和規則以 api/openapi.yaml 為準。
 *
 * <ul>
 * <li>公開：註冊、登入、登出、商品列表與詳細頁、運送方式、綠界回呼、健康檢查</li>
 * <li>{@code /admin/**}：限 ADMIN 角色</li>
 * <li>其他路徑：一律要登入（預設拒絕，新 API 忘了設定也不會意外公開）</li>
 * <li>CSRF：cookie {@code XSRF-TOKEN} → header {@code X-XSRF-TOKEN}；綠界回呼不檢查，改驗 CheckMacValue</li>
 * <li>CORS：不開。前端透過 Next.js rewrites 走同網域（#62），瀏覽器不會發跨網域請求</li>
 * </ul>
 *
 * <p>
 * 登入方式（#46）還沒定案，這裡先不設定登入機制；#13 實作登入時再接上。
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

	/**
	 * 綠界回呼：付款／物流通知是 server-to-server，選門市結果是從綠界頁面 POST 回來。兩者都拿不到我們的 CSRF token，
	 * 所以不檢查 CSRF，改驗 CheckMacValue（#18、#61）。
	 */
	private static final String ECPAY_CALLBACKS = "/ecpay/**";

	@Bean
	SecurityFilterChain apiSecurity(HttpSecurity http, ProblemAuthenticationHandlers problems,
			@Value("${app.security.secure-cookies}") boolean secureCookies) throws Exception {

		CookieCsrfTokenRepository csrfTokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
		csrfTokens.setCookieCustomizer(cookie -> cookie.sameSite("Lax").secure(secureCookies));

		http
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/admin/**").hasRole("ADMIN")
				.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
				.requestMatchers(HttpMethod.POST, "/auth/register", "/auth/login", "/auth/logout").permitAll()
				.requestMatchers(HttpMethod.GET, "/products", "/products/*", "/shipping-methods").permitAll()
				.requestMatchers(HttpMethod.POST, ECPAY_CALLBACKS).permitAll()
				// Spring 轉送錯誤時會用 /error，放行才能回正確的錯誤狀態碼
				.requestMatchers("/error").permitAll()
				.anyRequest().authenticated())
			.csrf(csrf -> csrf
				.spa()
				.csrfTokenRepository(csrfTokens)
				.ignoringRequestMatchers(ECPAY_CALLBACKS))
			.exceptionHandling(ex -> ex
				.authenticationEntryPoint(problems)
				.accessDeniedHandler(problems))
			// 前後端分離：不要 Spring 內建的登入頁、Basic 登入和登出頁，登入登出 API 由 #13 實作
			.formLogin(form -> form.disable())
			.httpBasic(basic -> basic.disable())
			.logout(logout -> logout.disable())
			// 未登入被擋時不要記住原本的網址，API 不需要「登入後跳回去」
			.requestCache(cache -> cache.disable());

		return http.build();
	}

	/**
	 * 暫時的帳號來源：拒絕所有帳號。
	 *
	 * <p>
	 * 沒有這個 bean 的話，Spring Boot 會自動建立一個預設帳號並把密碼印在 log 裡。 #13 實作登入時，換成從 users 表查詢的版本。
	 */
	@Bean
	UserDetailsService noUsersYet() {
		return username -> {
			throw new UsernameNotFoundException("登入功能尚未實作（#13）");
		};
	}

}
