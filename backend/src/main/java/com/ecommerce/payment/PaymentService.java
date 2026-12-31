package com.ecommerce.payment;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.ecpay.CheckMacValue;
import com.ecommerce.ecpay.EcpayForm;
import com.ecommerce.ecpay.EcpayProperties;
import com.ecommerce.payment.OrderPayments.MarkPaidResult;
import com.ecommerce.payment.OrderPayments.PayableOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 綠界金流（全方位金流 AIO，#18）：產生付款表單、處理付款結果通知。規則以 openapi.yaml 和 docs/ecpay/README.md 為準。
 */
@Service
@EnableConfigurationProperties(EcpayProperties.class)
public class PaymentService {

	private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

	static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

	/** 綠界的時間格式（MerchantTradeDate、PaymentDate），台灣時間 */
	static final DateTimeFormatter ECPAY_TIME = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");

	private static final DateTimeFormatter TRADE_NO_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");

	private static final char[] ALPHANUMERIC = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

	/** ItemName 上限 400 字（超過綠界會截斷，可能變亂碼導致驗章失敗） */
	static final int MAX_ITEM_NAME = 400;

	/** {@code #} 是綠界的品項分隔符號；控制字元不該出現 */
	private static final Pattern ITEM_NAME_UNSAFE = Pattern.compile("[#\\p{Cntrl}]");

	/** 綠界回應給它的固定字串（openapi.yaml） */
	public static final String OK = "1|OK";

	private final EcpayProperties ecpay;

	private final ObjectProvider<OrderPayments> orders;

	private final PaymentRepository payments;

	private final Clock clock;

	private final AuditLogger audit;

	private final SecureRandom random = new SecureRandom();

	public PaymentService(EcpayProperties ecpay, ObjectProvider<OrderPayments> orders, PaymentRepository payments,
			ObjectProvider<Clock> clock, AuditLogger audit) {
		this.ecpay = ecpay;
		this.orders = orders;
		this.payments = payments;
		this.clock = clock.getIfAvailable(Clock::systemUTC);
		this.audit = audit;
		if (!ecpay.payment().configured()) {
			log.warn("綠界金流金鑰沒有設定（ECPAY_PAYMENT_*），付款功能停用");
		}
	}

	// ───────────── 付款表單 ─────────────

	/**
	 * 產生付款表單（POST /orders/{orderNo}/payment）。每次呼叫都是一筆新的付款嘗試、新的 MerchantTradeNo。
	 *
	 * @throws ApiException NOT_FOUND（不是自己的或不存在）、INVALID_ORDER_STATE（不是待付款或已逾時）
	 */
	@Transactional
	public EcpayForm createPaymentForm(String orderNo, long userId) {
		OrderPayments orderPayments = requireAvailable();
		PayableOrder order = orderPayments.findForPayment(orderNo, userId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "找不到訂單 " + orderNo));
		Instant now = this.clock.instant();
		if (!PayableOrder.PENDING_PAYMENT.equals(order.status()) || !order.expiresAt().isAfter(now)) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "這筆訂單目前不能付款");
		}
		if (order.total() <= 0) {
			throw new ApiException(ErrorCode.INVALID_ORDER_STATE, "訂單金額不正確");
		}

		Payment payment = this.payments.save(Payment.pending(order.id(), newMerchantTradeNo(now), order.total()));

		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("MerchantID", this.ecpay.payment().merchantId());
		fields.put("MerchantTradeNo", payment.getMerchantTradeNo());
		fields.put("MerchantTradeDate", ECPAY_TIME.format(now.atZone(TAIPEI)));
		fields.put("PaymentType", "aio");
		fields.put("TotalAmount", Integer.toString(order.total()));
		fields.put("TradeDesc", "flover 線上購物");
		fields.put("ItemName", itemName(order.itemNames(), order.orderNo()));
		// 經過前端的 /api 轉給後端，只要設定 FRONTEND_URL 一個網址（和選門市一樣）
		fields.put("ReturnURL", this.ecpay.frontendUrl("/api/ecpay/payment/notify"));
		fields.put("ChoosePayment", "Credit");
		fields.put("EncryptType", "1");
		fields.put("ClientBackURL", this.ecpay.frontendUrl("/orders/" + order.orderNo() + "/result"));
		// 退款（#29）查詢明細要用
		fields.put("NeedExtraPaidInfo", "Y");
		fields.put(CheckMacValue.PARAM, signer().sign(fields));
		return new EcpayForm(this.ecpay.paymentUrl(), fields);
	}

	/**
	 * 20 碼英數字、不可重複：{@code P} + 台灣時間 yyMMddHHmmss（12 碼）+ 7 碼亂數。
	 * 亂數用不會看錯的字（沒有 0、O、1、I），客服對帳時唸得出來。資料表有 UNIQUE 擋重複。
	 */
	String newMerchantTradeNo(Instant now) {
		StringBuilder no = new StringBuilder("P").append(TRADE_NO_TIME.format(now.atZone(TAIPEI)));
		while (no.length() < 20) {
			no.append(ALPHANUMERIC[this.random.nextInt(ALPHANUMERIC.length)]);
		}
		return no.toString();
	}

	/** 品名用 # 分隔；去掉品名裡的 # 和控制字元，整串不超過 400 字（以字為單位，不會切壞中文） */
	static String itemName(List<String> names, String orderNo) {
		StringJoiner joined = new StringJoiner("#");
		int length = 0;
		for (String raw : names) {
			String name = ITEM_NAME_UNSAFE.matcher(raw == null ? "" : raw).replaceAll(" ").strip();
			if (name.isEmpty()) {
				continue;
			}
			int nameLength = name.codePointCount(0, name.length());
			int needed = (length == 0 ? 0 : 1) + nameLength;
			if (length + needed > MAX_ITEM_NAME) {
				if (length == 0) {
					// 第一個品名就太長：截斷
					joined.add(name.substring(0, name.offsetByCodePoints(0, MAX_ITEM_NAME)));
				}
				break;
			}
			joined.add(name);
			length += needed;
		}
		return length == 0 && joined.length() == 0 ? "flover 訂單 " + orderNo : joined.toString();
	}

	// ───────────── 付款結果通知 ─────────────

	/** 給綠界的回覆：HTTP 狀態碼和純文字內容 */
	public record NotifyReply(int status, String body) {

		static NotifyReply ok() {
			return new NotifyReply(200, OK);
		}

		static NotifyReply error(int status, String message) {
			return new NotifyReply(status, "0|" + message);
		}

	}

	/**
	 * 處理付款結果通知（POST /ecpay/payment/notify），步驟照 openapi.yaml 的順序。
	 * 同一則通知可能收到很多次，重複處理結果不變。
	 */
	@Transactional
	public NotifyReply handleNotification(Map<String, String> params) {
		if (!this.ecpay.payment().configured() || this.orders.getIfAvailable() == null) {
			// 回 0| 讓綠界之後重送，不要回 1|OK 把通知吃掉
			log.error("收到付款通知，但付款功能還沒啟用（金鑰或訂單功能未就緒）：{}", summary(params));
			return NotifyReply.error(503, "Service Unavailable");
		}

		// 1. 驗章：用收到的全部欄位
		if (!signer().verify(params)) {
			log.warn("付款通知驗章失敗：{}", summary(params));
			return NotifyReply.error(400, "CheckMacValue Error");
		}
		if (!this.ecpay.payment().merchantId().equals(params.get("MerchantID"))) {
			log.warn("付款通知的 MerchantID 不是我們的：{}", summary(params));
			return NotifyReply.error(400, "MerchantID Error");
		}

		// 2. 找這筆付款（鎖住，重複通知同時到也只會處理一次）
		Payment payment = this.payments.findByMerchantTradeNo(params.getOrDefault("MerchantTradeNo", "")).orElse(null);
		if (payment == null) {
			log.error("【需要對帳】付款通知找不到對應的付款：{}", summary(params));
			return NotifyReply.error(400, "Order Not Found");
		}

		// 3. 綠界後台的模擬付款：沒有真的付款，只留紀錄
		if ("1".equals(params.get("SimulatePaid"))) {
			log.info("收到模擬付款通知（不改狀態）：{}", summary(params));
			if (payment.getStatus() == Payment.Status.PENDING) {
				payment.recordNotification(params);
			}
			return NotifyReply.ok();
		}

		// 6.（提前）已經收到錢：不管這次通知說什麼都不再改（失敗的重送不能把 PAID 蓋成 FAILED）。
		// FAILED 不算處理完：「結果待確認」（10300066）也記成 FAILED，之後同一筆可能再通知付款成功（#22）
		if (payment.getStatus() == Payment.Status.PAID || payment.getStatus() == Payment.Status.REFUNDED) {
			log.info("重複的付款通知（付款已是 {}）：{}", payment.getStatus(), summary(params));
			return NotifyReply.ok();
		}

		// 4. 付款失敗或待確認
		if (!"1".equals(params.get("RtnCode"))) {
			log.info("付款未成功：{}", summary(params));
			payment.markFailed(params.get("PaymentType"), params);
			return NotifyReply.ok();
		}

		// 5. 金額要和建立付款時一樣
		if (!Integer.toString(payment.getAmount()).equals(params.get("TradeAmt"))) {
			log.error("【需要人工處理】付款金額不符：應付 {}，綠界通知 {}：{}", payment.getAmount(), params.get("TradeAmt"),
					summary(params));
			payment.recordNotification(params);
			return NotifyReply.ok();
		}

		// 8. 標記已付款（7. 訂單狀態不對時由 markPaid 回報，不自動恢復訂單）
		Instant paidAt = parsePaymentDate(params.get("PaymentDate"));
		payment.markPaid(params.get("TradeNo"), params.get("PaymentType"), paidAt, params);
		MarkPaidResult result = this.orders.getObject().markPaid(payment.getOrderId(), paidAt);
		switch (result) {
			case MARKED -> log.info("付款成功：{}", summary(params));
			// 錢已經收了，付款照實記成 PAID，但不恢復訂單（庫存可能已經賣給別人）。
			// 後台從 GET /admin/payments/needing-refund 看到要退哪幾筆（#22）
			case ALREADY_PAID, NOT_PAYABLE -> {
				log.error("【需要退款，#22】訂單{}，卻又收到付款：{}",
						(result == MarkPaidResult.ALREADY_PAID) ? "已經付過款" : "已取消或不能付款", summary(params));
				this.audit.record(AuditLogger.SYSTEM, "PAYMENT_NEEDS_REFUND", "PAYMENT", payment.getMerchantTradeNo(),
						null, Map.of("orderId", payment.getOrderId(), "amount", payment.getAmount(), "result", result));
			}
		}
		return NotifyReply.ok();
	}

	/** 綠界的 PaymentDate 是台灣時間 yyyy/MM/dd HH:mm:ss；格式不對就用收到通知的時間 */
	Instant parsePaymentDate(String value) {
		if (value != null) {
			try {
				return LocalDateTime.parse(value.strip(), ECPAY_TIME).atZone(TAIPEI).toInstant();
			}
			catch (DateTimeParseException ex) {
				log.warn("付款時間格式不對：{}", value);
			}
		}
		return this.clock.instant();
	}

	/**
	 * log 用：只印對帳需要的欄位，不印卡號末四碼、授權碼等。
	 * 驗章失敗的通知也會印，內容不可信：去掉換行（防 log injection）並截短。
	 */
	static String summary(Map<String, String> params) {
		return "MerchantTradeNo=" + forLog(params.get("MerchantTradeNo")) + ", TradeNo=" + forLog(params.get("TradeNo"))
				+ ", RtnCode=" + forLog(params.get("RtnCode")) + ", TradeAmt=" + forLog(params.get("TradeAmt"))
				+ ", SimulatePaid=" + forLog(params.get("SimulatePaid"));
	}

	private static String forLog(String value) {
		if (value == null) {
			return "null";
		}
		String cleaned = value.replaceAll("\\p{Cntrl}", "?");
		return cleaned.length() > 40 ? cleaned.substring(0, 40) + "…" : cleaned;
	}

	private OrderPayments requireAvailable() {
		OrderPayments orderPayments = this.orders.getIfAvailable();
		if (!this.ecpay.payment().configured() || orderPayments == null) {
			throw new ApiException(ErrorCode.ECPAY_ERROR, "付款功能暫時無法使用");
		}
		return orderPayments;
	}

	private CheckMacValue signer() {
		EcpayProperties.Payment config = this.ecpay.payment();
		return new CheckMacValue(config.hashKey(), config.hashIv(), CheckMacValue.Algorithm.SHA256);
	}

}
