package com.ecommerce.common.error;

import org.springframework.http.HttpStatus;

/**
 * API 錯誤代碼，對應 api/openapi.yaml 的 Problem.code。
 * 前端用 code 判斷錯誤種類，所以新增或改名都要先改 openapi.yaml。
 */
public enum ErrorCode {

	VALIDATION_FAILED(HttpStatus.BAD_REQUEST),

	UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
	INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),

	FORBIDDEN(HttpStatus.FORBIDDEN),

	NOT_FOUND(HttpStatus.NOT_FOUND),

	EMAIL_TAKEN(HttpStatus.CONFLICT),
	SLUG_TAKEN(HttpStatus.CONFLICT),
	SKU_TAKEN(HttpStatus.CONFLICT),
	VERSION_CONFLICT(HttpStatus.CONFLICT),
	NO_ACTIVE_VARIANT(HttpStatus.CONFLICT),
	OUT_OF_STOCK(HttpStatus.CONFLICT),
	INVALID_ORDER_STATE(HttpStatus.CONFLICT),
	CART_EMPTY(HttpStatus.CONFLICT),
	TOTAL_CHANGED(HttpStatus.CONFLICT),
	/** 商品金額超過超商取貨上限（#149） */
	ORDER_TOO_LARGE(HttpStatus.CONFLICT),
	/** 這張訂單已經有進行中或已完成的退貨（#28） */
	RETURN_ALREADY_REQUESTED(HttpStatus.CONFLICT),
	/** 待付款訂單太多（#137），付款或取消後才能再下單 */
	TOO_MANY_PENDING_ORDERS(HttpStatus.CONFLICT),

	/** 太多次請求（#58、#140），回應會帶 Retry-After header */
	RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),

	ECPAY_ERROR(HttpStatus.BAD_GATEWAY),

	/** 沒有預期到的錯誤。細節只寫進 log，不回給前端。 */
	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

	private final HttpStatus status;

	ErrorCode(HttpStatus status) {
		this.status = status;
	}

	public HttpStatus status() {
		return status;
	}

}
