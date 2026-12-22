package com.ecommerce.security;

import java.util.List;

import jakarta.servlet.http.Cookie;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfLogoutHandler;

/**
 * Spring Security 設定（#57、#14、#13）。路徑和規則以 api/openapi.yaml 為準。
 *
 * <ul>
 * <li>公開：註冊、登入、登出、商品列表與詳細頁、運送方式、綠界回呼、健康檢查</li>
 * <li>{@code /admin/**}：限 ADMIN 角色</li>
 * <li>其他路徑：一律要登入（預設拒絕，新 API 忘了設定也不會意外公開）</li>
 * <li>CSRF：cookie {@code XSRF-TOKEN} → header {@code X-XSRF-TOKEN}；綠界回呼不檢查，改驗 CheckMacValue</li>
 * <li>CORS：不開。前端透過 Next.js rewrites 走同網域（#62），瀏覽器不會發跨網域請求</li>
 * <li>登入：server 端 session（#46），由 {@code com.ecommerce.auth.AuthController} 處理，這裡提供它需要的元件</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

	/**
	 * 綠界回呼：付款／物流通知是 server-to-server，選門市結果是從綠界頁面 POST 回來。兩者都拿不到我們的 CSRF token，
	 * 所以不檢查 CSRF，改驗 CheckMacValue（#18、#61、#145）。
	 */
	private static final String ECPAY_CALLBACKS = "/ecpay/**";

	@Bean
	SecurityFilterChain apiSecurity(HttpSecurity http, ProblemAuthenticationHandlers problems,
			CookieCsrfTokenRepository csrfTokens, SecurityContextRepository securityContextRepository)
			throws Exception {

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
			// 登入的人存在 session 裡（AuthController 登入時存進去，之後每個請求從這裡讀）
			.securityContext(context -> context.securityContextRepository(securityContextRepository))
			.exceptionHandling(ex -> ex
				.authenticationEntryPoint(problems)
				.accessDeniedHandler(problems))
			// 前後端分離：不要 Spring 內建的登入頁、Basic 登入和登出頁，登入登出 API 在 AuthController
			.formLogin(form -> form.disable())
			.httpBasic(basic -> basic.disable())
			.logout(logout -> logout.disable())
			// 未登入被擋時不要記住原本的網址，API 不需要「登入後跳回去」
			.requestCache(cache -> cache.disable());

		return http.build();
	}

	@Bean
	CookieCsrfTokenRepository csrfTokenRepository(@Value("${app.security.secure-cookies}") boolean secureCookies) {
		CookieCsrfTokenRepository csrfTokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
		csrfTokens.setCookieCustomizer(cookie -> cookie.sameSite("Lax").secure(secureCookies));
		return csrfTokens;
	}

	/**
	 * 密碼雜湊：bcrypt。存進資料庫的格式是 {@code {bcrypt}$2a$10$...}，前面的 {bcrypt} 標明演算法，
	 * 之後要換更強的演算法時，舊密碼仍然能驗證。
	 */
	@Bean
	PasswordEncoder passwordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	/** 用 Email＋密碼登入：從 users 表找會員（AccountUserDetailsService），比對密碼雜湊。 */
	@Bean
	AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder passwordEncoder) {
		DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
		provider.setPasswordEncoder(passwordEncoder);
		return new ProviderManager(provider);
	}

	@Bean
	SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	/** 登入成功時：換新的 session ID（防 session fixation）、換新的 CSRF token。 */
	@Bean
	SessionAuthenticationStrategy sessionAuthenticationStrategy(CookieCsrfTokenRepository csrfTokens) {
		return new CompositeSessionAuthenticationStrategy(
				List.of(new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(csrfTokens)));
	}

	/**
	 * 登出時：刪掉 server 端的 session、清掉登入狀態，並讓瀏覽器刪掉 SESSION 和 XSRF-TOKEN cookie。 要刪的 cookie
	 * 屬性要和設定時一樣（Secure、SameSite），瀏覽器才會刪。
	 */
	@Bean
	LogoutHandler logoutHandler(CookieCsrfTokenRepository csrfTokens,
			SecurityContextRepository securityContextRepository,
			@Value("${server.servlet.session.cookie.name}") String sessionCookieName,
			@Value("${app.security.secure-cookies}") boolean secureCookies) {
		SecurityContextLogoutHandler sessionLogout = new SecurityContextLogoutHandler();
		sessionLogout.setSecurityContextRepository(securityContextRepository);

		Cookie expiredSession = new Cookie(sessionCookieName, "");
		expiredSession.setPath("/");
		expiredSession.setMaxAge(0);
		expiredSession.setHttpOnly(true);
		expiredSession.setSecure(secureCookies);
		expiredSession.setAttribute("SameSite", "Lax");

		return new CompositeLogoutHandler(sessionLogout, new CsrfLogoutHandler(csrfTokens),
				new CookieClearingLogoutHandler(expiredSession));
	}

}
