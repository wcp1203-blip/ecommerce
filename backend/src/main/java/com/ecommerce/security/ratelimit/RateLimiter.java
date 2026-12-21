package com.ecommerce.security.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 固定時間窗的次數限制：每個 key（例如 IP 或 Email）在 {@code window} 內最多 {@code limit} 次。
 *
 * <p>
 * 用法分兩種：
 * <ul>
 * <li>每次都算（例如註冊）：{@link #acquire(String)}，超過就丟 {@link RateLimitedException}</li>
 * <li>只算失敗（例如登入）：先 {@link #check(String)}，失敗時 {@link #record(String)}，成功時可以 {@link #reset(String)}</li>
 * </ul>
 *
 * <p>
 * 資料存在這台後端的記憶體裡：後端重開會歸零，多台後端各算各的。目前 staging 只有一台，夠用；
 * 之後要多台時改存 Redis（#40），呼叫的程式不用改。
 */
public final class RateLimiter {

	private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

	private final String name;

	private final int limit;

	private final Duration window;

	private final int maxKeys;

	private final Clock clock;

	private final ConcurrentMap<String, Window> windows = new ConcurrentHashMap<>();

	/**
	 * @param name 規則名稱，只用在 log
	 * @param limit 時間窗內最多幾次
	 * @param window 時間窗長度
	 * @param maxKeys 最多記住幾個 key，避免攻擊者用大量不同的 key 塞爆記憶體
	 */
	public RateLimiter(String name, int limit, Duration window, int maxKeys, Clock clock) {
		if (limit < 1 || window.isNegative() || window.isZero() || maxKeys < 1) {
			throw new IllegalArgumentException("rate limit 設定不合理：" + name);
		}
		this.name = name;
		this.limit = limit;
		this.window = window;
		this.maxKeys = maxKeys;
		this.clock = clock;
	}

	/** 算一次；超過上限就丟 {@link RateLimitedException}（這次不算進去）。 */
	public void acquire(String key) {
		check(key);
		record(key);
	}

	/** 只檢查不計數：已經到上限就丟 {@link RateLimitedException}。 */
	public void check(String key) {
		Instant now = clock.instant();
		Window current = windows.get(key);
		if (current != null && !current.expired(now, window) && current.count >= limit) {
			Duration retryAfter = Duration.between(now, current.start.plus(window));
			log.warn("rate limit：{} 達到上限 {} 次／{}", name, limit, window);
			throw new RateLimitedException(retryAfter);
		}
	}

	/** 記一次。 */
	public void record(String key) {
		Instant now = clock.instant();
		if (!windows.containsKey(key) && windows.size() >= maxKeys) {
			removeExpired(now);
			if (windows.size() >= maxKeys) {
				// 記憶體保護：記不下就不記。其他規則（例如每個 IP）仍然有效
				log.warn("rate limit：{} 記住的 key 已達上限 {}，暫時不記新的 key", name, maxKeys);
				return;
			}
		}
		windows.compute(key, (k, existing) -> {
			if (existing == null || existing.expired(now, window)) {
				return new Window(now, 1);
			}
			return new Window(existing.start, existing.count + 1);
		});
	}

	/** 歸零（例如登入成功後，清掉該 Email 的失敗次數）。 */
	public void reset(String key) {
		windows.remove(key);
	}

	/** 目前記住的 key 數量（測試用）。 */
	int size() {
		return windows.size();
	}

	Optional<Integer> countOf(String key) {
		Window current = windows.get(key);
		if (current == null || current.expired(clock.instant(), window)) {
			return Optional.empty();
		}
		return Optional.of(current.count);
	}

	private void removeExpired(Instant now) {
		windows.entrySet().removeIf(entry -> entry.getValue().expired(now, window));
	}

	/** 一個 key 的時間窗：從第一次開始算，window 之後歸零。不可變，搭配 compute() 不會有並行問題。 */
	private record Window(Instant start, int count) {

		boolean expired(Instant now, Duration window) {
			return !now.isBefore(start.plus(window));
		}

	}

}
