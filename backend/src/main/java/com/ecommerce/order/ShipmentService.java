package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.ecpay.EcpayLogisticsClient;
import com.ecommerce.ecpay.EcpayLogisticsClient.CreateRequest;
import com.ecommerce.ecpay.EcpayLogisticsClient.CreatedShipment;
import com.ecommerce.ecpay.EcpayProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 綠界物流單：後台按出貨時建立、收到綠界通知時更新狀態（#76）。
 *
 * <p>
 * 都先鎖訂單再讀物流資料，和後台改狀態（#27）、付款、取消的順序一樣，不會互相卡住。
 */
@Service
class ShipmentService {

	private static final Logger log = LoggerFactory.getLogger(ShipmentService.class);

	private static final Set<ReturnStatus> ACTIVE_RETURNS = Set.of(ReturnStatus.REQUESTED, ReturnStatus.APPROVED,
			ReturnStatus.REFUNDED);

	private final OrderRepository orders;

	private final ShipmentRepository shipments;

	private final ReturnRequestRepository returns;

	private final EcpayLogisticsClient ecpay;

	private final boolean production;

	private final AuditLogger audit;

	private final TransactionTemplate transaction;

	ShipmentService(OrderRepository orders, ShipmentRepository shipments, ReturnRequestRepository returns,
			EcpayLogisticsClient ecpay, EcpayProperties properties, AuditLogger audit, TransactionTemplate transaction) {
		this.orders = orders;
		this.shipments = shipments;
		this.returns = returns;
		this.ecpay = ecpay;
		this.production = properties.production();
		this.audit = audit;
		this.transaction = transaction;
	}

	// ───────────── 建立物流單 ─────────────

	/** 呼叫綠界時不開資料庫交易，避免綠界慢的時候佔住連線、鎖住訂單 */
	void create(long adminId, String orderNo) {
		CreateRequest request = this.transaction.execute(status -> prepare(orderNo));
		CreatedShipment created = this.ecpay.create(request);
		OrderStatus after = this.transaction.execute(status -> save(adminId, orderNo, created));
		if (after != OrderStatus.PAID) {
			// 呼叫綠界的這幾秒內訂單被改了。物流單已經存起來，但要提醒管理員不要照常寄出
			log.error("【需要人工處理】物流單 {} 建好時，訂單 {} 已經變成 {}", created.logisticsId(), orderNo, after);
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE,
					"物流單已建立，但訂單剛剛變成 " + after + "，請先確認要不要寄出");
		}
	}

	private CreateRequest prepare(String orderNo) {
		Order order = this.orders.lockByOrderNo(orderNo)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "找不到這張訂單"));
		if (order.getStatus() != OrderStatus.PAID) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "訂單狀態是 " + order.getStatus() + "，只有已付款的訂單可以出貨");
		}
		if (this.returns.existsByOrderIdAndStatusIn(order.getId(), ACTIVE_RETURNS)) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "客人申請了退貨，請先處理退貨再出貨");
		}
		Shipment shipment = shipmentOf(order);
		if (shipment.getStatus() != ShipmentStatus.PENDING) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "已經建立過物流單，寄貨編號 " + shipment.getTrackingNo());
		}
		// 測試環境是綠界公開的共用帳號，誰都看得到，不能送客人的姓名、電話
		return new CreateRequest(orderNo, shipment.getMethod().c2cSubType(), shipment.getStoreId(), order.getSubtotal(),
				goodsName(order.getItems()), this.production ? order.getRecipientName() : "測試收件",
				this.production ? order.getRecipientPhone() : "0912345678");
	}

	private static String goodsName(List<OrderItem> items) {
		int count = items.stream().mapToInt(OrderItem::getQuantity).sum();
		String first = items.getFirst().getProductName();
		// 先截短品名，後面的件數才不會被切掉
		String name = first.codePointCount(0, first.length()) > 18 ? first.substring(0, first.offsetByCodePoints(0, 18))
				: first;
		return count == 1 ? name : name + " 等 " + count + " 件";
	}

	/** 同時按兩次時兩次都會走到這裡，綠界給的是同一張，第二次什麼都不改 */
	private OrderStatus save(long adminId, String orderNo, CreatedShipment created) {
		Order order = this.orders.lockByOrderNo(orderNo).orElseThrow();
		Shipment shipment = shipmentOf(order);
		if (shipment.getLogisticsId() == null) {
			ShipmentStatus before = shipment.getStatus();
			shipment.markCreated(created.logisticsId(), created.trackingNo());
			this.audit.record(adminId, "SHIPMENT_CREATED", "ORDER", orderNo, Map.of("shipmentStatus", before),
					Map.of("shipmentStatus", shipment.getStatus(), "logisticsId", created.logisticsId()));
		}
		return order.getStatus();
	}

	// ───────────── 物流狀態通知 ─────────────

	enum NotifyResult {

		OK("1|OK"), BAD_SIGNATURE("0|CheckMacValue Error"), NOT_FOUND("0|Shipment Not Found");

		private final String body;

		NotifyResult(String body) {
			this.body = body;
		}

		/** 給綠界的回覆，不能有 HTML 或換行 */
		String body() {
			return this.body;
		}

	}

	/** 處理通知，步驟照 openapi.yaml 的順序。同一則可能收到很多次，重複處理結果不變 */
	NotifyResult handleNotification(Map<String, String> params) {
		if (!this.ecpay.isFromEcpay(params)) {
			log.warn("物流通知驗章失敗或 MerchantID 不對：{}", summary(params));
			return NotifyResult.BAD_SIGNATURE;
		}
		return this.transaction.execute(status -> {
			// 只先查訂單 id，鎖住訂單後才讀物流資料，讀到的才是最新的
			Long orderId = this.shipments.findOrderIdByLogisticsId(params.getOrDefault("AllPayLogisticsID", ""))
				.orElse(null);
			if (orderId == null) {
				// 建單的回應還沒存好、通知就先到時也會這樣，綠界會重送
				log.error("物流通知找不到對應的物流單：{}", summary(params));
				return NotifyResult.NOT_FOUND;
			}
			Order order = this.orders.lockById(orderId).orElseThrow();
			update(order, shipmentOf(order), params);
			return NotifyResult.OK;
		});
	}

	private void update(Order order, Shipment shipment, Map<String, String> params) {
		ShipmentStatus next = statusOf(params.get("RtnCode"));
		if (next == null || !shipment.advanceTo(next, Instant.now().truncatedTo(ChronoUnit.MICROS))) {
			log.info("物流通知不改狀態（目前 {}）：{}", shipment.getStatus(), summary(params));
			return;
		}
		log.info("訂單 {} 物流狀態改成 {}：{}", order.getOrderNo(), next, summary(params));
		if (next == ShipmentStatus.RETURNED) {
			log.warn("【需要人工處理】訂單 {} 逾期未取，包裹會退回寄件門市", order.getOrderNo());
		}
		// 通知可能漏掉中間的，所以直接到店、取貨時也要補上「已出貨」
		if (order.getStatus() == OrderStatus.PAID) {
			changeOrder(order, OrderStatus.SHIPPED);
		}
		if (next == ShipmentStatus.PICKED_UP && order.getStatus() == OrderStatus.SHIPPED) {
			changeOrder(order, OrderStatus.COMPLETED);
		}
	}

	private void changeOrder(Order order, OrderStatus next) {
		OrderStatus before = order.getStatus();
		order.changeStatus(next);
		this.audit.record(AuditLogger.SYSTEM, "ORDER_STATUS_CHANGED", "ORDER", order.getOrderNo(),
				Map.of("status", before), Map.of("status", next));
	}

	/**
	 * 綠界 C2C 的物流狀態代碼（docs/ecpay/README.md）。7-ELEVEN 是 2 開頭，全家、萊爾富是 3 開頭，不會重複。
	 * 其他代碼回 null。
	 */
	private static ShipmentStatus statusOf(String rtnCode) {
		return switch (rtnCode == null ? "" : rtnCode) {
			case "2030", "3024" -> ShipmentStatus.SHIPPED;
			case "2073", "2098", "3018" -> ShipmentStatus.ARRIVED;
			case "2067", "3022" -> ShipmentStatus.PICKED_UP;
			case "2074", "3020" -> ShipmentStatus.RETURNED;
			default -> null;
		};
	}

	private Shipment shipmentOf(Order order) {
		return this.shipments.findFirstByOrderIdOrderByIdAsc(order.getId()).orElseThrow();
	}

	/** log 用：不印收件人個資。驗章失敗的內容不可信，去掉換行並截短 */
	private static String summary(Map<String, String> params) {
		return "AllPayLogisticsID=" + forLog(params.get("AllPayLogisticsID")) + ", MerchantTradeNo="
				+ forLog(params.get("MerchantTradeNo")) + ", RtnCode=" + forLog(params.get("RtnCode"));
	}

	private static String forLog(String value) {
		if (value == null) {
			return "null";
		}
		String cleaned = value.replaceAll("\\p{Cntrl}", "?");
		return cleaned.length() > 40 ? cleaned.substring(0, 40) + "…" : cleaned;
	}

}
