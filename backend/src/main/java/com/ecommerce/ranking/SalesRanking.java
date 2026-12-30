package com.ecommerce.ranking;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.ecommerce.order.OrderPaidEvent;
import com.ecommerce.product.ProductService;
import com.ecommerce.product.ProductSummaryResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 熱門排行：最近 7 天賣最多件的商品（#41）。
 *
 * <p>
 * <b>Redis Sorted Set（有序集合）</b>：每個成員（商品 id）有一個分數（賣了幾件），Redis 會自動依分數排好。
 * {@code ZINCRBY} 把分數加上去，{@code ZUNION} 把好幾個集合的分數加總。
 *
 * <p>
 * 每天一個 key（台灣日期），例如 {@code ecommerce:ranking:sales:2026-12-30}，保留 8 天後自動刪除（TTL）。
 * 查詢時把最近 7 天加總，所以是「滾動的 7 天」，不會每週一突然歸零。
 *
 * <p>
 * Redis 只放可以重建的資料（README 的規則）：Redis 重開、資料不見時，從 PostgreSQL 的 order_items 重算。
 * 用一個「已重建」標記 key 判斷：標記不見了就重算一次，標記一天後過期，所以每天也會用資料庫校正一次
 * （例如退款的訂單會在校正時被扣掉）。
 */
@Service
public class SalesRanking {

	private static final Logger log = LoggerFactory.getLogger(SalesRanking.class);

	static final String PREFIX = "ecommerce:ranking:sales:";

	static final String BUILT_MARKER = PREFIX + "built";

	private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

	private static final int DAYS = 7;

	/** 每天的 key 保留 8 天：多留 1 天，避免跨日時剛好被刪掉 */
	private static final Duration KEY_TTL = Duration.ofDays(DAYS + 1);

	private static final Duration MARKER_TTL = Duration.ofDays(1);

	private final StringRedisTemplate redis;

	private final JdbcTemplate jdbc;

	private final ProductService products;

	SalesRanking(StringRedisTemplate redis, JdbcTemplate jdbc, ProductService products) {
		this.redis = redis;
		this.jdbc = jdbc;
		this.products = products;
	}

	/**
	 * 付款成功、transaction 已經 commit 之後才加分（AFTER_COMMIT）：付款失敗 rollback 的不會被算進去。
	 * Redis 出錯只記 log，不影響付款；下次重建時會從資料庫補回來。
	 */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void onOrderPaid(OrderPaidEvent event) {
		try {
			String key = keyFor(LocalDate.now(TAIPEI));
			for (ProductQuantity row : quantitiesOfOrder(event.orderId())) {
				redis.opsForZSet().incrementScore(key, row.productId().toString(), row.quantity());
			}
			redis.expire(key, KEY_TTL);
		}
		catch (RuntimeException ex) {
			log.warn("更新熱門排行失敗，orderId={}，之後重建時會補回來", event.orderId(), ex);
		}
	}

	/** 前 limit 名的上架商品，賣最多的在前 */
	public List<ProductSummaryResponse> top(int limit) {
		List<Long> ids;
		try {
			rebuildIfNeeded();
			ids = rankedProductIds();
		}
		catch (RuntimeException ex) {
			// Redis 連不上：直接從資料庫算，慢一點但還是有結果
			log.warn("讀取熱門排行失敗，改從資料庫計算", ex);
			ids = fromDatabase().stream()
				.collect(Collectors.groupingBy(ProductQuantity::productId,
						Collectors.summingLong(ProductQuantity::quantity)))
				.entrySet()
				.stream()
				.sorted(Map.Entry.<Long, Long>comparingByValue().reversed()
					.thenComparing(Map.Entry.comparingByKey()))
				.map(Map.Entry::getKey)
				.toList();
		}
		// 下架的商品會被略過，所以多拿一些再截斷
		return products.activeSummariesInOrder(ids.stream().limit(limit * 3L).toList())
			.stream()
			.limit(limit)
			.toList();
	}

	/** 從資料庫重算最近 7 天，覆蓋 Redis 裡的資料 */
	void rebuild() {
		LocalDate today = LocalDate.now(TAIPEI);
		List<String> keys = new ArrayList<>();
		for (int i = 0; i < DAYS; i++) {
			keys.add(keyFor(today.minusDays(i)));
		}
		redis.delete(keys);
		for (ProductQuantity row : fromDatabase()) {
			String key = keyFor(row.day());
			redis.opsForZSet().incrementScore(key, row.productId().toString(), row.quantity());
			redis.expire(key, KEY_TTL);
		}
		redis.opsForValue().set(BUILT_MARKER, today.toString(), MARKER_TTL);
		log.info("熱門排行已從資料庫重建");
	}

	private void rebuildIfNeeded() {
		if (!Boolean.TRUE.equals(redis.hasKey(BUILT_MARKER))) {
			rebuild();
		}
	}

	/** 最近 7 天的分數加總，分數高的在前；同分時 id 小的在前（順序固定） */
	private List<Long> rankedProductIds() {
		LocalDate today = LocalDate.now(TAIPEI);
		List<String> others = new ArrayList<>();
		for (int i = 1; i < DAYS; i++) {
			others.add(keyFor(today.minusDays(i)));
		}
		Set<TypedTuple<String>> union = redis.opsForZSet().unionWithScores(keyFor(today), others);
		if (union == null) {
			return List.of();
		}
		return union.stream()
			.filter(t -> t.getValue() != null && t.getScore() != null && t.getScore() > 0)
			.sorted(Comparator.comparing((TypedTuple<String> t) -> t.getScore()).reversed()
				.thenComparing(t -> Long.parseLong(t.getValue())))
			.map(t -> Long.parseLong(t.getValue()))
			.toList();
	}

	/**
	 * 最近 7 天（台灣日期）已付款訂單的銷量，依日期、商品加總。
	 * 已付款以後的狀態都算；取消、退款的不算。
	 */
	private List<ProductQuantity> fromDatabase() {
		LocalDate since = LocalDate.now(TAIPEI).minusDays(DAYS - 1);
		return jdbc.query("""
				SELECT v.product_id, (o.paid_at AT TIME ZONE 'Asia/Taipei')::date AS day, SUM(i.quantity) AS quantity
				FROM orders o
				JOIN order_items i ON i.order_id = o.id
				JOIN product_variants v ON v.id = i.variant_id
				WHERE o.status IN ('PAID', 'SHIPPED', 'COMPLETED')
				  AND o.paid_at >= (?::date AT TIME ZONE 'Asia/Taipei')
				GROUP BY v.product_id, day
				""", (rs, i) -> new ProductQuantity(rs.getLong("product_id"), rs.getObject("day", LocalDate.class),
				rs.getLong("quantity")), since);
	}

	private List<ProductQuantity> quantitiesOfOrder(long orderId) {
		return jdbc.query("""
				SELECT v.product_id, SUM(i.quantity) AS quantity
				FROM order_items i JOIN product_variants v ON v.id = i.variant_id
				WHERE i.order_id = ?
				GROUP BY v.product_id
				""", (rs, i) -> new ProductQuantity(rs.getLong("product_id"), null, rs.getLong("quantity")), orderId);
	}

	static String keyFor(LocalDate day) {
		return PREFIX + day;
	}

	private record ProductQuantity(Long productId, LocalDate day, long quantity) {
	}

}
