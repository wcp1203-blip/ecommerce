package com.ecommerce.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.ecpay.CheckMacValue;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 綠界付款（#18）：付款表單、付款結果通知。
 *
 * <p>
 * 訂單功能還沒做（#17、#69），這裡用 {@link FakeOrderPayments} 直接讀寫 orders 表代替甫的實作。
 * HashKey、HashIV 是綠界文件公開的測試金鑰（和 CheckMacValueTests 相同），不是我們的金鑰。
 */
@SpringBootTest(properties = { "app.ecpay.frontend-url=https://shop.example", "app.ecpay.payment.merchant-id=3002607",
		"app.ecpay.payment.hash-key=" + PaymentTests.HASH_KEY, "app.ecpay.payment.hash-iv=" + PaymentTests.HASH_IV,
		"app.rate-limit.registrations-per-ip.limit=10000" })
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, PaymentTests.FakeOrders.class })
class PaymentTests {

	static final String HASH_KEY = "pwFHCqoQZGmho4w6"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String HASH_IV = "EkRm7iFT261dpevs"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final CheckMacValue ECPAY = new CheckMacValue(HASH_KEY, HASH_IV, CheckMacValue.Algorithm.SHA256);

	static final AtomicInteger NEXT = new AtomicInteger(1);

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	FakeOrderPayments orders;

	@Autowired
	PaymentRepository payments;

	/** 測試用的會員：用註冊 API 建立，拿到已登入的 session */
	record Member(long id, Cookie session) {
	}

	Member member() throws Exception {
		MvcResult result = mvc
			.perform(post("/auth/register").with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"pay-" + UUID.randomUUID()
						+ "@example.com\", \"password\": \"correct-horse-battery\", \"name\": \"王小明\"}"))
			.andExpect(status().isCreated())
			.andReturn();
		long id = ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
		return new Member(id, TestRequests.sessionCookie(result));
	}

	/** 建一筆訂單，回傳訂單編號 */
	String order(Member member, String status, int total, Instant expiresAt) {
		String orderNo = "EC" + System.nanoTime() % 1_000_000_000_000L + NEXT.getAndIncrement();
		orderNo = orderNo.length() > 20 ? orderNo.substring(0, 20) : orderNo;
		jdbc.update("""
				INSERT INTO orders (order_no, user_id, status, subtotal, shipping_fee, total,
				                    recipient_name, recipient_phone, recipient_email, expires_at)
				VALUES (?, ?, ?, ?, 60, ?, '王小明', '0912345678', 'a@example.com', ?)
				""", orderNo, member.id(), status, total - 60, total, java.sql.Timestamp.from(expiresAt));
		long orderId = jdbc.queryForObject("SELECT id FROM orders WHERE order_no = ?", Long.class, orderNo);
		jdbc.update("""
				INSERT INTO order_items (order_id, product_name, variant_name, sku, unit_price, quantity)
				VALUES (?, '黑色 T 恤', 'XL', 'TEE-BLK-XL', ?, 1)
				""", orderId, total - 60);
		return orderNo;
	}

	String pendingOrder(Member member, int total) {
		return order(member, "PENDING_PAYMENT", total, Instant.now().plus(30, ChronoUnit.MINUTES));
	}

	String orderStatus(String orderNo) {
		return jdbc.queryForObject("SELECT status FROM orders WHERE order_no = ?", String.class, orderNo);
	}

	/** 跟後端拿付款表單，回傳表單欄位 */
	Map<String, String> paymentForm(Member member, String orderNo) throws Exception {
		MvcResult result = mvc.perform(post("/orders/{orderNo}/payment", orderNo).cookie(member.session()).with(TestRequests.xsrf(mvc)))
			.andExpect(status().isOk())
			.andReturn();
		return JsonPath.read(result.getResponse().getContentAsString(), "$.fields");
	}

	/** 照綠界的格式做一則付款通知（帶正確的 CheckMacValue） */
	static Map<String, String> notification(Map<String, String> form, Map<String, String> overrides) {
		Map<String, String> params = new LinkedHashMap<>();
		params.put("MerchantID", "3002607");
		params.put("MerchantTradeNo", form.get("MerchantTradeNo"));
		params.put("StoreID", "");
		params.put("RtnCode", "1");
		params.put("RtnMsg", "交易成功");
		params.put("TradeNo", "2612221234" + NEXT.getAndIncrement());
		params.put("TradeAmt", form.get("TotalAmount"));
		params.put("PaymentDate", "2026/12/22 10:15:30");
		params.put("PaymentType", "Credit_CreditCard");
		params.put("PaymentTypeChargeFee", "12");
		params.put("TradeDate", "2026/12/22 10:14:00");
		params.put("SimulatePaid", "0");
		params.put("CustomField1", "");
		params.putAll(overrides);
		params.put(CheckMacValue.PARAM, ECPAY.sign(params));
		return params;
	}

	MvcResult sendNotification(Map<String, String> params) throws Exception {
		var request = post("/ecpay/payment/notify").contentType(MediaType.APPLICATION_FORM_URLENCODED);
		params.forEach(request::param);
		// 綠界 server-to-server：沒有登入、沒有 CSRF token
		return mvc.perform(request).andReturn();
	}

	Payment payment(Map<String, String> form) {
		return payments.findAll()
			.stream()
			.filter(p -> p.getMerchantTradeNo().equals(form.get("MerchantTradeNo")))
			.findFirst()
			.orElseThrow();
	}

	@BeforeEach
	void resetCalls() {
		orders.markPaidCalls.clear();
	}

	@Nested
	class 付款表單 {

		@Test
		void 回傳簽好章的綠界表單_金額從資料庫來() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 1060);

			MvcResult result = mvc
				.perform(post("/orders/{orderNo}/payment", orderNo).cookie(member.session()).with(TestRequests.xsrf(mvc)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.action").value("https://payment-stage.ecpay.com.tw/Cashier/AioCheckOut/V5"))
				.andReturn();
			Map<String, String> fields = JsonPath.read(result.getResponse().getContentAsString(), "$.fields");

			assertThat(fields).containsEntry("MerchantID", "3002607")
				.containsEntry("PaymentType", "aio")
				.containsEntry("TotalAmount", "1060")
				.containsEntry("ChoosePayment", "Credit")
				.containsEntry("EncryptType", "1")
				.containsEntry("NeedExtraPaidInfo", "Y")
				.containsEntry("ItemName", "黑色 T 恤 XL x1")
				.containsEntry("ReturnURL", "https://shop.example/api/ecpay/payment/notify")
				.containsEntry("ClientBackURL", "https://shop.example/orders/" + orderNo + "/result");
			assertThat(fields.get("MerchantTradeNo")).matches("^P\\d{12}[A-Z2-9]{7}$");
			assertThat(fields.get("MerchantTradeDate")).matches("^\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}:\\d{2}$");
			// 用綠界的金鑰驗得過，代表綠界也驗得過
			assertThat(ECPAY.verify(fields)).isTrue();

			Payment payment = payment(fields);
			assertThat(payment.getStatus()).isEqualTo(Payment.Status.PENDING);
			assertThat(payment.getAmount()).isEqualTo(1060);
		}

		@Test
		void 每次付款都是新的MerchantTradeNo() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);

			String first = paymentForm(member, orderNo).get("MerchantTradeNo");
			String second = paymentForm(member, orderNo).get("MerchantTradeNo");

			assertThat(first).isNotEqualTo(second);
		}

		@Test
		void 別人的訂單回404() throws Exception {
			String othersOrder = pendingOrder(member(), 500);

			mvc.perform(post("/orders/{orderNo}/payment", othersOrder).cookie(member().session()).with(TestRequests.xsrf(mvc)))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		}

		@Test
		void 不存在或格式不對的訂單編號回404() throws Exception {
			Member member = member();
			for (String orderNo : List.of("EC0000000000", "EC-123", "A".repeat(21))) {
				mvc.perform(post("/orders/{orderNo}/payment", orderNo).cookie(member.session()).with(TestRequests.xsrf(mvc)))
					.andExpect(status().isNotFound());
			}
		}

		@Test
		void 已付款_已取消_已逾時的訂單回409() throws Exception {
			Member member = member();
			Instant later = Instant.now().plus(30, ChronoUnit.MINUTES);
			for (String orderNo : List.of(order(member, "PAID", 500, later), order(member, "CANCELLED", 500, later),
					order(member, "PENDING_PAYMENT", 500, Instant.now().minusSeconds(1)))) {
				mvc.perform(post("/orders/{orderNo}/payment", orderNo).cookie(member.session()).with(TestRequests.xsrf(mvc)))
					.andExpect(status().isConflict())
					.andExpect(jsonPath("$.code").value("INVALID_ORDER_STATE"));
			}
		}

		@Test
		void 沒登入回401_沒有CSRF回403() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);

			mvc.perform(post("/orders/{orderNo}/payment", orderNo).with(TestRequests.xsrf(mvc))).andExpect(status().isUnauthorized());
			mvc.perform(post("/orders/{orderNo}/payment", orderNo).cookie(member.session()))
				.andExpect(status().isForbidden());
		}

	}

	@Nested
	class 付款結果通知 {

		@Test
		void 付款成功_標記付款和訂單已付款_回1OK() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 1060);
			Map<String, String> form = paymentForm(member, orderNo);
			Map<String, String> notify = notification(form, Map.of());

			MvcResult result = sendNotification(notify);

			assertThat(result.getResponse().getStatus()).isEqualTo(200);
			assertThat(result.getResponse().getContentAsString()).isEqualTo("1|OK");
			Payment payment = payment(form);
			assertThat(payment.getStatus()).isEqualTo(Payment.Status.PAID);
			assertThat(payment.getTradeNo()).isEqualTo(notify.get("TradeNo"));
			assertThat(payment.getPaymentType()).isEqualTo("Credit_CreditCard");
			// 2026/12/22 10:15:30 台灣時間 = 02:15:30 UTC
			assertThat(payment.getPaidAt()).isEqualTo(Instant.parse("2026-12-22T02:15:30Z"));
			assertThat(payment.getRawNotification()).containsEntry("RtnMsg", "交易成功");
			assertThat(orderStatus(orderNo)).isEqualTo("PAID");
		}

		@Test
		void 重複通知只處理一次() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> notify = notification(paymentForm(member, orderNo), Map.of());

			sendNotification(notify);
			MvcResult again = sendNotification(notify);

			assertThat(again.getResponse().getContentAsString()).isEqualTo("1|OK");
			assertThat(orders.markPaidCalls).hasSize(1);
		}

		@Test
		void 驗章失敗回400_什麼都不改() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> form = paymentForm(member, orderNo);
			Map<String, String> forged = new LinkedHashMap<>(notification(form, Map.of()));
			// 改金額但沒重算簽章
			forged.put("TradeAmt", "1");

			MvcResult result = sendNotification(forged);

			assertThat(result.getResponse().getStatus()).isEqualTo(400);
			assertThat(result.getResponse().getContentAsString()).isEqualTo("0|CheckMacValue Error");
			assertThat(payment(form).getStatus()).isEqualTo(Payment.Status.PENDING);
			assertThat(orderStatus(orderNo)).isEqualTo("PENDING_PAYMENT");
		}

		@Test
		void 沒有簽章回400() throws Exception {
			Map<String, String> params = new LinkedHashMap<>(notification(Map.of("MerchantTradeNo", "PX", "TotalAmount", "1"), Map.of()));
			params.remove(CheckMacValue.PARAM);

			assertThat(sendNotification(params).getResponse().getContentAsString()).isEqualTo("0|CheckMacValue Error");
		}

		@Test
		void 找不到付款回400() throws Exception {
			Map<String, String> params = notification(Map.of("MerchantTradeNo", "P000000000000NOPE00", "TotalAmount", "500"),
					Map.of());

			MvcResult result = sendNotification(params);

			assertThat(result.getResponse().getStatus()).isEqualTo(400);
			assertThat(result.getResponse().getContentAsString()).isEqualTo("0|Order Not Found");
		}

		@Test
		void 別的特店的通知回400() throws Exception {
			Member member = member();
			Map<String, String> form = paymentForm(member, pendingOrder(member, 500));

			MvcResult result = sendNotification(notification(form, Map.of("MerchantID", "2000132")));

			assertThat(result.getResponse().getStatus()).isEqualTo(400);
			assertThat(payment(form).getStatus()).isEqualTo(Payment.Status.PENDING);
		}

		@Test
		void 模擬付款不改狀態() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> form = paymentForm(member, orderNo);

			MvcResult result = sendNotification(notification(form, Map.of("SimulatePaid", "1")));

			assertThat(result.getResponse().getContentAsString()).isEqualTo("1|OK");
			assertThat(payment(form).getStatus()).isEqualTo(Payment.Status.PENDING);
			assertThat(orderStatus(orderNo)).isEqualTo("PENDING_PAYMENT");
			assertThat(orders.markPaidCalls).isEmpty();
		}

		@Test
		void 付款失敗_付款記為FAILED_訂單不變_可以重新付款() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> failed = paymentForm(member, orderNo);

			sendNotification(notification(failed, Map.of("RtnCode", "10100248", "RtnMsg", "拒絕交易")));

			assertThat(payment(failed).getStatus()).isEqualTo(Payment.Status.FAILED);
			assertThat(orderStatus(orderNo)).isEqualTo("PENDING_PAYMENT");

			// 重新付款成功
			Map<String, String> retry = paymentForm(member, orderNo);
			sendNotification(notification(retry, Map.of()));
			assertThat(orderStatus(orderNo)).isEqualTo("PAID");
		}

		@Test
		void 先收到待確認_之後同一筆付款成功_訂單要變成已付款() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> form = paymentForm(member, orderNo);

			// 10300066：付款結果待確認。之後綠界確認成功，用同一個 MerchantTradeNo 再通知一次
			sendNotification(notification(form, Map.of("RtnCode", "10300066", "RtnMsg", "待確認")));
			assertThat(orderStatus(orderNo)).isEqualTo("PENDING_PAYMENT");
			sendNotification(notification(form, Map.of()));

			assertThat(payment(form).getStatus()).isEqualTo(Payment.Status.PAID);
			assertThat(orderStatus(orderNo)).isEqualTo("PAID");
		}

		@Test
		void 已付款後才到的失敗通知不會蓋掉PAID() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> form = paymentForm(member, orderNo);

			sendNotification(notification(form, Map.of()));
			sendNotification(notification(form, Map.of("RtnCode", "10300066")));

			assertThat(payment(form).getStatus()).isEqualTo(Payment.Status.PAID);
		}

		@Test
		void 金額不符不標記已付款_但留下通知原文() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> form = paymentForm(member, orderNo);

			MvcResult result = sendNotification(notification(form, Map.of("TradeAmt", "1")));

			assertThat(result.getResponse().getContentAsString()).isEqualTo("1|OK");
			Payment payment = payment(form);
			assertThat(payment.getStatus()).isEqualTo(Payment.Status.PENDING);
			assertThat(payment.getRawNotification()).containsEntry("TradeAmt", "1");
			assertThat(orderStatus(orderNo)).isEqualTo("PENDING_PAYMENT");
		}

		@Test
		void 訂單已取消才收到付款_付款記為PAID但訂單不恢復() throws Exception {
			Member member = member();
			String orderNo = pendingOrder(member, 500);
			Map<String, String> form = paymentForm(member, orderNo);
			jdbc.update("UPDATE orders SET status = 'CANCELLED' WHERE order_no = ?", orderNo);

			MvcResult result = sendNotification(notification(form, Map.of()));

			assertThat(result.getResponse().getContentAsString()).isEqualTo("1|OK");
			assertThat(payment(form).getStatus()).isEqualTo(Payment.Status.PAID);
			assertThat(orderStatus(orderNo)).isEqualTo("CANCELLED");
		}

		@Test
		void 取消後才付款和重複付款_後台查得到要退哪幾筆_退款後就不見() throws Exception {
			Member member = member();
			Cookie admin = TestRequests.adminSession(mvc, jdbc);
			// 正常付款：不用退
			String normal = pendingOrder(member, 500);
			sendNotification(notification(paymentForm(member, normal), Map.of()));
			// 取消後才付款
			String cancelled = pendingOrder(member, 600);
			Map<String, String> late = paymentForm(member, cancelled);
			jdbc.update("UPDATE orders SET status = 'CANCELLED' WHERE order_no = ?", cancelled);
			sendNotification(notification(late, Map.of()));
			// 開兩個付款頁都付了：只退後付的那一筆
			String twice = pendingOrder(member, 700);
			Map<String, String> first = paymentForm(member, twice);
			Map<String, String> second = paymentForm(member, twice);
			sendNotification(notification(first, Map.of("PaymentDate", "2026/12/22 10:15:30")));
			sendNotification(notification(second, Map.of("PaymentDate", "2026/12/22 10:16:30")));

			List<Map<String, Object>> found = needingRefund(admin, normal, cancelled, twice);
			assertThat(found).extracting(p -> p.get("merchantTradeNo"), p -> p.get("reason"), p -> p.get("amount"))
				.containsExactlyInAnyOrder(
						tuple(late.get("MerchantTradeNo"), "ORDER_CANCELLED", 600),
						tuple(second.get("MerchantTradeNo"), "DUPLICATE_PAYMENT", 700));
			assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE action = 'PAYMENT_NEEDS_REFUND' AND target_id IN (?, ?)",
					Integer.class, late.get("MerchantTradeNo"), second.get("MerchantTradeNo"))).isEqualTo(2);

			jdbc.update("UPDATE payments SET status = 'REFUNDED' WHERE merchant_trade_no IN (?, ?)",
					late.get("MerchantTradeNo"), second.get("MerchantTradeNo"));
			assertThat(needingRefund(admin, normal, cancelled, twice)).isEmpty();
		}

		/** 後台「需要退款」列表裡，屬於這幾張訂單的（資料庫和其他測試共用） */
		List<Map<String, Object>> needingRefund(Cookie admin, String... orderNos) throws Exception {
			String body = mvc.perform(get("/admin/payments/needing-refund?size=100").cookie(admin))
				.andExpect(status().isOk())
				.andReturn()
				.getResponse()
				.getContentAsString();
			List<Map<String, Object>> content = JsonPath.read(body, "$.content");
			return content.stream().filter(p -> List.of(orderNos).contains(p.get("orderNo"))).toList();
		}

		@Test
		void 需要退款列表限ADMIN() throws Exception {
			mvc.perform(get("/admin/payments/needing-refund")).andExpect(status().isUnauthorized());
			mvc.perform(get("/admin/payments/needing-refund").cookie(member().session())).andExpect(status().isForbidden());
		}

		@Test
		void 回覆是純文字() throws Exception {
			Member member = member();
			Map<String, String> form = paymentForm(member, pendingOrder(member, 500));

			var request = post("/ecpay/payment/notify").contentType(MediaType.APPLICATION_FORM_URLENCODED);
			notification(form, Map.of()).forEach(request::param);
			mvc.perform(request).andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
		}

	}

	@Test
	void ItemName用井號分隔_去掉品名裡的井號_最多400字() {
		assertThat(PaymentService.itemName(List.of("黑色 T 恤 XL x2", "帽T#限量 x1"), "EC1"))
			.isEqualTo("黑色 T 恤 XL x2#帽T 限量 x1");
		assertThat(PaymentService.itemName(List.of(), "EC1")).isEqualTo("flover 訂單 EC1");
		assertThat(PaymentService.itemName(List.of("字".repeat(500)), "EC1")).hasSize(400);
		// 放不下的品項整個不放，不會切一半
		String joined = PaymentService.itemName(List.of("甲".repeat(300), "乙".repeat(150)), "EC1");
		assertThat(joined).isEqualTo("甲".repeat(300));
	}

	/**
	 * 代替甫的訂單模組（#17、#69）：直接讀寫 orders 表。只在測試裡用。
	 */
	static class FakeOrderPayments implements OrderPayments {

		final JdbcTemplate jdbc;

		final List<Long> markPaidCalls = new ArrayList<>();

		FakeOrderPayments(JdbcTemplate jdbc) {
			this.jdbc = jdbc;
		}

		@Override
		public Optional<PayableOrder> findForPayment(String orderNo, long userId) {
			return jdbc.query("SELECT id, order_no, status, total, expires_at FROM orders WHERE order_no = ? AND user_id = ?",
					(rs, i) -> new PayableOrder(rs.getLong("id"), rs.getString("order_no"), rs.getString("status"),
							rs.getInt("total"), rs.getTimestamp("expires_at").toInstant(),
							jdbc.queryForList("""
									SELECT product_name || ' ' || variant_name || ' x' || quantity
									FROM order_items WHERE order_id = ? ORDER BY id
									""", String.class, rs.getLong("id"))),
					orderNo, userId)
				.stream()
				.findFirst();
		}

		@Override
		public MarkPaidResult markPaid(long orderId, Instant paidAt) {
			markPaidCalls.add(orderId);
			int updated = jdbc.update(
					"UPDATE orders SET status = 'PAID', paid_at = ? WHERE id = ? AND status = 'PENDING_PAYMENT'",
					java.sql.Timestamp.from(paidAt), orderId);
			if (updated == 1) {
				return MarkPaidResult.MARKED;
			}
			String status = jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
			return "PAID".equals(status) ? MarkPaidResult.ALREADY_PAID : MarkPaidResult.NOT_PAYABLE;
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class FakeOrders {

		/** 甫的訂單模組（OrderPaymentsImpl）也是 OrderPayments，@Primary 讓付款模組在這個測試用假的 */
		@Bean
		@Primary
		FakeOrderPayments fakeOrderPayments(JdbcTemplate jdbc) {
			return new FakeOrderPayments(jdbc);
		}

	}

}
