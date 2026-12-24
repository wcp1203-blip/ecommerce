package com.ecommerce.common.error;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 把所有 Controller 丟出的例外轉成 api/openapi.yaml 的 Problem 格式（RFC 9457 + code）。
 *
 * <ul>
 * <li>{@link ApiException}：照它帶的 {@link ErrorCode} 回應</li>
 * <li>Spring MVC 的錯誤（JSON 格式錯、網址不存在、HTTP 方法不對…）：父類別已轉成 Problem，這裡補上 code</li>
 * <li>欄位驗證失敗：code = VALIDATION_FAILED，加上 errors 列出每個欄位</li>
 * <li>其他沒預期到的錯誤：回 500 INTERNAL_ERROR，細節只寫進 log，不回給前端</li>
 * </ul>
 *
 * 注意：Spring Security 的 401／403 發生在 filter，到不了這裡，要在 Security 設定裡另外處理（#57）。
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(ApiException.class)
	ResponseEntity<ProblemDetail> handleApiException(ApiException ex, HttpServletRequest request) {
		ProblemDetail problem = ex.toProblemDetail();
		// Spring Boot 4.2 起不再自動填 instance，這裡自己補上發生錯誤的路徑
		if (problem.getInstance() == null) {
			problem.setInstance(instanceOf(request));
		}
		return ResponseEntity.status(ex.getCode().status()).body(problem);
	}

	/** 請求的路徑（不含 query string，避免把搜尋字串等使用者輸入原樣放進錯誤回應）。 */
	private static URI instanceOf(HttpServletRequest request) {
		try {
			return URI.create(request.getRequestURI());
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	/** JPA 樂觀鎖：送來的 version 和資料庫不一致，代表別人先改過了。 */
	@ExceptionHandler(ObjectOptimisticLockingFailureException.class)
	ResponseEntity<ProblemDetail> handleOptimisticLock(ObjectOptimisticLockingFailureException ex,
			HttpServletRequest request) {
		return handleApiException(new ApiException(ErrorCode.VERSION_CONFLICT, "資料已被其他人修改，請重新整理後再試"), request);
	}

	/** 沒有預期到的錯誤：完整錯誤寫進 log 方便除錯，回應只說伺服器錯誤，避免洩漏內部資訊。 */
	@ExceptionHandler(Exception.class)
	ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
		log.error("未處理的例外：{} {}", request.getMethod(), request.getRequestURI(), ex);
		return handleApiException(new ApiException(ErrorCode.INTERNAL_ERROR, "伺服器發生錯誤，請稍後再試"), request);
	}

	/** @Valid @RequestBody 驗證失敗，例如必填欄位沒填。 */
	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<Map<String, String>> errors = new ArrayList<>();
		ex.getBindingResult().getFieldErrors().forEach(e -> errors.add(fieldError(e)));
		ex.getBindingResult().getGlobalErrors().forEach(e -> errors.add(globalError(e)));
		return validationFailed(ex, errors, headers, status, request);
	}

	/** 方法參數驗證失敗，例如 @PathVariable @Min(1) Long id 收到 0。 */
	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<Map<String, String>> errors = new ArrayList<>();
		for (ParameterValidationResult result : ex.getParameterValidationResults()) {
			if (result instanceof ParameterErrors parameterErrors) {
				parameterErrors.getFieldErrors().forEach(e -> errors.add(fieldError(e)));
				parameterErrors.getGlobalErrors().forEach(e -> errors.add(globalError(e)));
			}
			else {
				String field = result.getMethodParameter().getParameterName();
				result.getResolvableErrors()
					.forEach(e -> errors.add(Map.of("field", String.valueOf(field), "message",
							String.valueOf(e.getDefaultMessage()))));
			}
		}
		return validationFailed(ex, errors, headers, status, request);
	}

	/**
	 * 父類別處理的每一種錯誤最後都會經過這裡，在這裡補上 code。
	 * 例如送了壞掉的 JSON 是 400 → VALIDATION_FAILED，網址不存在是 404 → NOT_FOUND。
	 */
	@Override
	protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		if (body instanceof ProblemDetail problem
				&& (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
			problem.setProperty("code", codeFor(statusCode));
		}
		return super.createResponseEntity(body, headers, statusCode, request);
	}

	private ResponseEntity<Object> validationFailed(Exception ex, List<Map<String, String>> errors,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, "欄位驗證失敗");
		problem.setProperty("code", ErrorCode.VALIDATION_FAILED.name());
		problem.setProperty("errors", errors);
		return handleExceptionInternal(ex, problem, headers, status, request);
	}

	private static Map<String, String> fieldError(FieldError error) {
		return Map.of("field", error.getField(), "message", String.valueOf(error.getDefaultMessage()));
	}

	private static Map<String, String> globalError(ObjectError error) {
		return Map.of("field", error.getObjectName(), "message", String.valueOf(error.getDefaultMessage()));
	}

	/**
	 * 框架錯誤沒有自己的 code，用 HTTP 狀態對應。
	 * 規格有定義的用規格的代碼；其他（例如 405）用 HTTP 狀態名稱，例如 METHOD_NOT_ALLOWED。
	 */
	private static String codeFor(HttpStatusCode statusCode) {
		return switch (statusCode.value()) {
			case 400 -> ErrorCode.VALIDATION_FAILED.name();
			case 401 -> ErrorCode.UNAUTHENTICATED.name();
			case 403 -> ErrorCode.FORBIDDEN.name();
			case 404 -> ErrorCode.NOT_FOUND.name();
			case 500 -> ErrorCode.INTERNAL_ERROR.name();
			default -> {
				HttpStatus status = HttpStatus.resolve(statusCode.value());
				yield (status != null) ? status.name() : ErrorCode.INTERNAL_ERROR.name();
			}
		};
	}

}
