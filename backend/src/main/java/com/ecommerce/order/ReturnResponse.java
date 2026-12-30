package com.ecommerce.order;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/** openapi.yaml 的 ReturnRequest。userId、reviewerId 只有後台會看到（前台的是 null，不輸出） */
record ReturnResponse(long id, String orderNo, ReturnStatus status, String reason, String reviewNote,
		Instant createdAt, Instant reviewedAt, Instant refundedAt,
		@JsonInclude(Include.NON_NULL) Long userId,
		@JsonInclude(Include.NON_NULL) Long reviewerId) {

	static ReturnResponse forCustomer(ReturnRequest r, String orderNo) {
		return new ReturnResponse(r.getId(), orderNo, r.getStatus(), r.getReason(), r.getReviewNote(),
				r.getCreatedAt(), r.getReviewedAt(), r.getRefundedAt(), null, null);
	}

	static ReturnResponse forAdmin(ReturnRequest r, String orderNo) {
		return new ReturnResponse(r.getId(), orderNo, r.getStatus(), r.getReason(), r.getReviewNote(),
				r.getCreatedAt(), r.getReviewedAt(), r.getRefundedAt(), r.getUserId(), r.getReviewerId());
	}

}
