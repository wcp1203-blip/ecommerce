package com.ecommerce.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * 被 Spring Security 擋下時，回 openapi.yaml 規定的 Problem 格式（application/problem+json）。
 *
 * <ul>
 * <li>沒登入 → 401，code {@code UNAUTHENTICATED}</li>
 * <li>沒權限或 CSRF token 錯誤 → 403，code {@code FORBIDDEN}</li>
 * </ul>
 *
 * <p>
 * 內容是固定字串，不放任何請求內容或例外訊息，避免洩漏內部資訊。
 */
@Component
class ProblemAuthenticationHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response,
			AuthenticationException authException) throws IOException {
		write(response, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "請先登入。");
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
			AccessDeniedException accessDeniedException) throws IOException {
		write(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "沒有權限執行這個操作。");
	}

	private static void write(HttpServletResponse response, HttpStatus status, String code, String detail)
			throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.getWriter().write("""
				{"type":"about:blank","title":"%s","status":%d,"detail":"%s","code":"%s"}"""
			.formatted(status.getReasonPhrase(), status.value(), detail, code));
	}

}
