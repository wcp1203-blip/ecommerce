package com.ecommerce.common.error;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ProblemDetail;

/**
 * 預期中的業務錯誤，例如找不到商品、庫存不足。由 {@link GlobalExceptionHandler} 轉成 Problem 回應。
 *
 * <pre>
 * throw new ApiException(ErrorCode.NOT_FOUND, "找不到商品 " + slug);
 *
 * throw new ApiException(ErrorCode.OUT_OF_STOCK, "庫存不足")
 *         .with("items", List.of(Map.of("variantId", 12, "available", 1)));
 * </pre>
 *
 * detail 會原樣回給前端，不要放密碼、token、SQL 或其他內部資訊。
 */
public class ApiException extends RuntimeException {

	private final ErrorCode code;

	private final Map<String, Object> properties = new LinkedHashMap<>();

	public ApiException(ErrorCode code, String detail) {
		super(detail);
		this.code = code;
	}

	/** 在 Problem 回應加上額外欄位，例如 OUT_OF_STOCK 的 items。 */
	public ApiException with(String name, Object value) {
		properties.put(name, value);
		return this;
	}

	public ErrorCode getCode() {
		return code;
	}

	/** 轉成 Problem 格式。Spring Security 的 401／403 處理器也可以用它，讓格式一致。 */
	public ProblemDetail toProblemDetail() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), getMessage());
		problem.setProperty("code", code.name());
		properties.forEach(problem::setProperty);
		return problem;
	}

}
