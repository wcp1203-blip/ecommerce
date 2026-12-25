package com.ecommerce.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.security.ClientIpResolver;
import com.ecommerce.security.ratelimit.AuthRateLimits;
import com.ecommerce.user.User;

/**
 * 會員註冊、登入、登出、目前會員（#13），規格見 openapi.yaml 的 Auth 標籤。
 *
 * <p>
 * 登入狀態存在 server 端 session（#46），瀏覽器只拿到 httpOnly 的 SESSION cookie。 這裡只用 Spring 標準的
 * HttpSession：#40 加上 Spring Session Redis 後，session 會自動改存 Redis，這支程式不用改。
 */
@RestController
class AuthController {

	private final AuthService auth;

	private final AuthenticationManager authenticationManager;

	private final SessionAuthenticationStrategy sessionStrategy;

	private final SecurityContextRepository securityContextRepository;

	private final LogoutHandler logoutHandler;

	private final AuthRateLimits rateLimits;

	private final ClientIpResolver clientIp;

	private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

	AuthController(AuthService auth, AuthenticationManager authenticationManager,
			SessionAuthenticationStrategy sessionStrategy, SecurityContextRepository securityContextRepository,
			LogoutHandler logoutHandler, AuthRateLimits rateLimits, ClientIpResolver clientIp) {
		this.auth = auth;
		this.authenticationManager = authenticationManager;
		this.sessionStrategy = sessionStrategy;
		this.securityContextRepository = securityContextRepository;
		this.logoutHandler = logoutHandler;
		this.rateLimits = rateLimits;
		this.clientIp = clientIp;
	}

	/** 註冊成功直接視為已登入。同一個 IP 註冊太多次回 429（#140）。 */
	@PostMapping("/auth/register")
	ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		rateLimits.register(clientIp.resolve(request));
		User user = auth.register(body);
		AuthenticatedUser principal = AuthenticatedUser.of(user);
		signIn(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()), request,
				response);
		return ResponseEntity.status(HttpStatus.CREATED).body(UserResponse.from(user));
	}

	/**
	 * 登入。Email 不存在、密碼錯誤、密碼超過 bcrypt 上限，一律回同一個 INVALID_CREDENTIALS， 不透露是哪一個錯（避免被拿來探測哪些 Email
	 * 有註冊）。
	 *
	 * <p>
	 * 同一個 IP 或同一個 Email 失敗太多次回 429（#58）。在比對密碼之前就檢查，被限制期間密碼正確也不能登入。
	 */
	@PostMapping("/auth/login")
	UserResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		String ip = clientIp.resolve(request);
		String email = User.normalizeEmail(body.email());
		rateLimits.checkLogin(ip, email);

		if (!BcryptLength.Validator.fits(body.password())) {
			rateLimits.loginFailed(ip, email);
			throw invalidCredentials();
		}
		Authentication result;
		try {
			result = authenticationManager
				.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, body.password()));
		}
		catch (BadCredentialsException ex) {
			rateLimits.loginFailed(ip, email);
			throw invalidCredentials();
		}
		rateLimits.loginSucceeded(email);
		signIn(result, request, response);
		AuthenticatedUser principal = (AuthenticatedUser) result.getPrincipal();
		return UserResponse.from(auth.current(principal.id()));
	}

	/** 登出：刪掉 server 端的 session、清掉 SESSION 和 XSRF-TOKEN cookie。沒登入時呼叫也回 204。 */
	@PostMapping("/auth/logout")
	ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response,
			Authentication authentication) {
		logoutHandler.logout(request, response, authentication);
		return ResponseEntity.noContent().build();
	}

	/** 前端用這支判斷是否已登入：沒登入時 Spring Security 在進到這裡之前就回 401。 */
	@GetMapping("/me")
	UserResponse me(@AuthenticationPrincipal AuthenticatedUser me) {
		return UserResponse.from(auth.current(me.id()));
	}

	/**
	 * 把登入結果存進 session。
	 *
	 * <ol>
	 * <li>sessionStrategy：換一個新的 session ID（防 session fixation：攻擊者先塞給你的 session ID，登入後就失效），並換一組新的
	 * CSRF token</li>
	 * <li>securityContextRepository：把登入的人存進 session，之後的請求就認得</li>
	 * </ol>
	 */
	private void signIn(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
		sessionStrategy.onAuthentication(authentication, request, response);
		SecurityContext context = contextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		contextHolder.setContext(context);
		securityContextRepository.saveContext(context, request, response);
	}

	private static ApiException invalidCredentials() {
		return new ApiException(ErrorCode.INVALID_CREDENTIALS, "Email 或密碼錯誤");
	}

}
