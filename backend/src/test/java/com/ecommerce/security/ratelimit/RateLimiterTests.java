package com.ecommerce.security.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** RateLimiter 本身的規則，用可以手動前進的時鐘測時間窗，不需要真的等。 */
class RateLimiterTests {

	/** 測試用的時鐘：呼叫 advance() 才會前進。 */
	static final class TestClock extends Clock {

		private Instant now = Instant.parse("2026-12-21T00:00:00Z");

		void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

	}

	final TestClock clock = new TestClock();

	RateLimiter limiter(int limit) {
		return new RateLimiter("test", limit, Duration.ofMinutes(15), 1000, clock);
	}

	@Test
	void 上限之內都可以_超過就丟例外() {
		RateLimiter limiter = limiter(3);
		limiter.acquire("1.2.3.4");
		limiter.acquire("1.2.3.4");
		limiter.acquire("1.2.3.4");

		assertThatThrownBy(() -> limiter.acquire("1.2.3.4")).isInstanceOf(RateLimitedException.class);
		// 被擋下的那次不算進去
		assertThat(limiter.countOf("1.2.3.4")).contains(3);
	}

	@Test
	void 每個key分開算() {
		RateLimiter limiter = limiter(1);
		limiter.acquire("1.2.3.4");
		assertThatCode(() -> limiter.acquire("5.6.7.8")).doesNotThrowAnyException();
	}

	@Test
	void 時間窗過了就歸零() {
		RateLimiter limiter = limiter(2);
		limiter.acquire("k");
		limiter.acquire("k");

		clock.advance(Duration.ofMinutes(14));
		assertThatThrownBy(() -> limiter.check("k")).isInstanceOf(RateLimitedException.class);

		clock.advance(Duration.ofMinutes(1));
		assertThatCode(() -> limiter.acquire("k")).doesNotThrowAnyException();
		assertThat(limiter.countOf("k")).contains(1);
	}

	@Test
	void Retry_After是到時間窗結束還有幾秒() {
		RateLimiter limiter = limiter(1);
		limiter.acquire("k");
		clock.advance(Duration.ofMinutes(10).plusMillis(500));

		assertThatThrownBy(() -> limiter.acquire("k")).isInstanceOfSatisfying(RateLimitedException.class,
				// 還剩 4 分 59.5 秒 → 無條件進位成 300 秒
				ex -> assertThat(ex.getRetryAfterSeconds()).isEqualTo(300));
	}

	@Test
	void check不計數_record才計數() {
		RateLimiter limiter = limiter(1);
		limiter.check("k");
		limiter.check("k");
		assertThat(limiter.countOf("k")).isEmpty();

		limiter.record("k");
		assertThatThrownBy(() -> limiter.check("k")).isInstanceOf(RateLimitedException.class);
	}

	@Test
	void reset後重新計算() {
		RateLimiter limiter = limiter(1);
		limiter.record("k");
		limiter.reset("k");
		assertThatCode(() -> limiter.check("k")).doesNotThrowAnyException();
	}

	@Test
	void 記住的key有上限_先清掉過期的() {
		RateLimiter limiter = new RateLimiter("test", 5, Duration.ofMinutes(1), 2, clock);
		limiter.record("a");
		limiter.record("b");

		// 已經記了 2 個且都沒過期：新的 key 不記，避免記憶體被塞爆
		limiter.record("c");
		assertThat(limiter.size()).isEqualTo(2);
		assertThat(limiter.countOf("c")).isEmpty();

		// 原本的 key 照樣計數
		limiter.record("a");
		assertThat(limiter.countOf("a")).contains(2);

		// 過期之後會先清掉舊的，再記新的
		clock.advance(Duration.ofMinutes(1));
		limiter.record("c");
		assertThat(limiter.size()).isEqualTo(1);
		assertThat(limiter.countOf("c")).contains(1);
	}

	@Test
	void 不合理的設定直接拒絕() {
		assertThatThrownBy(() -> new RateLimiter("bad", 0, Duration.ofMinutes(1), 10, clock))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new RateLimiter("bad", 1, Duration.ZERO, 10, clock))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
