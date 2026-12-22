package com.ecommerce.security.ratelimit;

import java.net.URI;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 429 回應：和其他錯誤一樣是 Problem 格式，另外加上 Retry-After header（openapi.yaml 的 RateLimited）。
 *
 * <p>
 * 要排在 GlobalExceptionHandler 前面（HIGHEST_PRECEDENCE）：RateLimitedException 是 ApiException 的子類別，
 * 不然會先被那邊的 ApiException handler 接走，少了 Retry-After。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class RateLimitExceptionHandler {

	@ExceptionHandler(RateLimitedException.class)
	ResponseEntity<ProblemDetail> handle(RateLimitedException ex, HttpServletRequest request) {
		ProblemDetail problem = ex.toProblemDetail();
		try {
			problem.setInstance(URI.create(request.getRequestURI()));
		}
		catch (IllegalArgumentException ignored) {
			// 路徑不是合法的 URI 就不填 instance
		}
		return ResponseEntity.status(ex.getCode().status())
			.header(HttpHeaders.RETRY_AFTER, Long.toString(ex.getRetryAfterSeconds()))
			.body(problem);
	}

}
