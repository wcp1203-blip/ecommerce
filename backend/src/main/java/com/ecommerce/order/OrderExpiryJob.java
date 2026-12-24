package com.ecommerce.order;

import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 排程：取消逾時未付款的訂單並回補庫存（#21）。
 *
 * <p>
 * {@code @Scheduled(fixedDelayString = ...)}：上一次跑完後，隔 {@code app.orders.cancel-interval} 再跑下一次。
 * 每次最多處理 100 張，還有剩就下一次再處理，避免一次跑太久。
 *
 * <p>
 * 部署時後端只有一台（Render free），所以不用擔心兩台同時跑。之後變成多台也沒關係：
 * 每張訂單取消前都會鎖住並重新確認狀態，同一張不會被取消兩次。
 *
 * <p>
 * 注意：Render free 的服務閒置會休眠，休眠時排程不會跑，下次有人連進來醒來後才會補做。
 * 這段時間逾時訂單的庫存會晚一點回補，但付款 API 會檢查 expiresAt，逾時的訂單還是不能付款。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty("app.orders.cancel-job-enabled")
class OrderExpiryJob {

	private static final Logger log = LoggerFactory.getLogger(OrderExpiryJob.class);

	private static final int BATCH_SIZE = 100;

	private final OrderService orderService;

	private final OrderProperties properties;

	OrderExpiryJob(OrderService orderService, OrderProperties properties) {
		this.orderService = orderService;
		this.properties = properties;
	}

	@Scheduled(fixedDelayString = "${app.orders.cancel-interval}", initialDelayString = "${app.orders.cancel-interval}")
	void cancelOverdueOrders() {
		cancelOverdue(Instant.now().minus(properties.cancelGrace()));
	}

	/** 取消 expiresAt 早於 before 的待付款訂單，回傳取消了幾張 */
	int cancelOverdue(Instant before) {
		List<Long> ids = orderService.findOverdue(before, BATCH_SIZE);
		int cancelled = 0;
		for (Long id : ids) {
			try {
				if (orderService.cancelIfOverdue(id, before)) {
					cancelled++;
				}
			}
			catch (RuntimeException ex) {
				// 一張失敗不要影響其他張，下次排程會再試
				log.error("自動取消訂單失敗，id={}", id, ex);
			}
		}
		return cancelled;
	}

}
