package com.ecommerce.security.ratelimit;

import java.time.Duration;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;

/** 超過次數限制。由 {@link RateLimitExceptionHandler} 轉成 429＋Retry-After。 */
public class RateLimitedException extends ApiException {

	private final long retryAfterSeconds;

	public RateLimitedException(Duration retryAfter) {
		super(ErrorCode.RATE_LIMITED, "嘗試次數太多，請稍後再試");
		// 至少 1 秒；不足 1 秒的部分無條件進位，避免前端太早重試又被擋
		this.retryAfterSeconds = Math.max(1, (retryAfter.toMillis() + 999) / 1000);
	}

	public long getRetryAfterSeconds() {
		return retryAfterSeconds;
	}

}
