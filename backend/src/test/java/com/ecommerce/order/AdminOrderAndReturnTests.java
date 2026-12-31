package com.ecommerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.audit.AuditLog;
import com.ecommerce.audit.AuditLogger;
import com.ecommerce.order.OrderRefunds.RefundResult;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** 後台訂單（#27）、退貨（#28）、退款完成（#30） */
@SpringBootTest(properties = "app.rate-limit.registrations-per-ip.limit=10000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminOrderAndReturnTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	OrderRefunds refunds;

	@Autowired
	AuditLogger audit;

	@Autowired
	TransactionTemplate transaction;

	TestShop shop;

	Cookie member;

	static Cookie admin;

	@BeforeEach
	void setUp() throws Exception {
		shop = new TestShop(mvc, jdbc);
		member = shop.register();
		if (admin == null) {
			admin = TestRequests.adminSession(mvc, jdbc);
		}
	}

	RefundResult refund(long returnId) {
		return transaction.execute(tx -> refunds.markRefunded(returnId, Instant.now()));
	}

	List<AuditLog> history(String orderNo) {
		return transaction.execute(tx -> audit.history("ORDER", orderNo));
	}

	ResultActions changeStatus(String orderNo, String status) throws Exception {
		return shop.json(admin, post("/admin/orders/{no}/status", orderNo), "{\"status\": \"" + status + "\"}");
	}

	@Nested
	class 後台訂單 {

		@Test
		void 一般會員不能用後台API() throws Exception {
			shop.as(member, get("/admin/orders")).andExpect(status().isForbidden());
			shop.as(member, get("/admin/returns")).andExpect(status().isForbidden());
		}

		@Test
		void 列表可以搜尋和篩選狀態_詳細有付款紀錄和會員id() throws Exception {
			long v = shop.variant(100, 50);
			String pending = shop.placeOrder(member, v, 2);
			String paid = shop.paidOrder(member, v, 1);
			long orderId = jdbc.queryForObject("SELECT id FROM orders WHERE order_no = ?", Long.class, paid);
			jdbc.update("INSERT INTO payments (order_id, merchant_trade_no, amount, status, trade_no, paid_at) "
					+ "VALUES (?, ?, 160, 'PAID', ?, now())", orderId, "P" + System.nanoTime() % 1_000_000_000_000L,
					"T" + System.nanoTime());

			shop.as(admin, get("/admin/orders").param("q", pending.toLowerCase()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content.length()").value(1))
				.andExpect(jsonPath("$.content[0].orderNo").value(pending))
				.andExpect(jsonPath("$.content[0].itemCount").value(2))
				.andExpect(jsonPath("$.content[0].recipientName").value("王小明"))
				.andExpect(jsonPath("$.content[0].shippingMethod").value("CVS_711"))
				.andExpect(jsonPath("$.content[0].shipmentStatus").value("PENDING"));
			shop.as(admin, get("/admin/orders").param("q", paid).param("status", "PENDING_PAYMENT"))
				.andExpect(jsonPath("$.content").isEmpty());
			shop.as(admin, get("/admin/orders").param("q", "100%")).andExpect(status().isOk()); // % 不會變成萬用字元出錯
			shop.as(admin, get("/admin/orders").param("q", paid).param("from", Instant.now().plusSeconds(60).toString()))
				.andExpect(jsonPath("$.content").isEmpty());

			shop.as(admin, get("/admin/orders/{no}", paid))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("PAID"))
				.andExpect(jsonPath("$.userId").isNumber())
				.andExpect(jsonPath("$.payments.length()").value(1))
				.andExpect(jsonPath("$.payments[0].status").value("PAID"))
				.andExpect(jsonPath("$.shipment.logisticsId").isEmpty())
				.andExpect(jsonPath("$.invoice.type").value("MEMBER_CARRIER"));
			shop.as(admin, get("/admin/orders/{no}", "EC000NOPE")).andExpect(status().isNotFound());
		}

		@Test
		void 手動改狀態_只允許規定的轉換_都有稽核紀錄() throws Exception {
			long v = shop.variant(100, 10);
			String orderNo = shop.paidOrder(member, v, 1);

			changeStatus(orderNo, "COMPLETED").andExpect(status().isConflict()); // PAID 不能直接完成
			changeStatus(orderNo, "SHIPPED").andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("SHIPPED"))
				.andExpect(jsonPath("$.shipment.status").value("SHIPPED"))
				.andExpect(jsonPath("$.shipment.shippedAt").isNotEmpty());
			changeStatus(orderNo, "SHIPPED").andExpect(status().isConflict());
			changeStatus(orderNo, "COMPLETED").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
			changeStatus(orderNo, "CANCELLED").andExpect(status().isConflict());
			changeStatus(orderNo, "REFUNDED").andExpect(status().isBadRequest()); // 只能由退款流程
			changeStatus(orderNo, "PAID").andExpect(status().isBadRequest());

			assertThat(history(orderNo))
				.extracting(l -> l.getAfter().get("status"))
				.containsExactly("COMPLETED", "SHIPPED");
		}

		@Test
		void 後台取消待付款訂單_回補庫存() throws Exception {
			long v = shop.variant(100, 10);
			String orderNo = shop.placeOrder(member, v, 3);
			changeStatus(orderNo, "CANCELLED").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
			assertThat(shop.stockOf(v)).isEqualTo(10);
			assertThat(history(orderNo).get(0).getAction())
				.isEqualTo("ORDER_CANCELLED_BY_ADMIN");
		}

	}

	@Nested
	class 退貨 {

		ResultActions requestReturn(Cookie who, String orderNo) throws Exception {
			return shop.json(who, post("/orders/{no}/returns", orderNo), "{\"reason\": \"尺寸不合\"}");
		}

		long returnId(ResultActions result) throws Exception {
			return ((Number) JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
		}

		@Test
		void 已付款才能申請_一張訂單只能有一筆進行中的申請_別人的訂單是404() throws Exception {
			long v = shop.variant(100, 10);
			String pending = shop.placeOrder(member, v, 1);
			requestReturn(member, pending).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_ORDER_STATE"));

			String paid = shop.paidOrder(member, v, 1);
			requestReturn(shop.register(), paid).andExpect(status().isNotFound());
			requestReturn(member, paid).andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("REQUESTED"))
				.andExpect(jsonPath("$.reason").value("尺寸不合"))
				.andExpect(jsonPath("$.userId").doesNotExist()); // 前台不回傳
			requestReturn(member, paid).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("RETURN_ALREADY_REQUESTED"));
			shop.json(member, post("/orders/{no}/returns", paid), "{\"reason\": \"  \"}").andExpect(status().isBadRequest());

			shop.as(member, get("/orders/{no}/returns", paid)).andExpect(jsonPath("$.length()").value(1));
		}

		@Test
		void 駁回要寫原因_駁回後可以重新申請() throws Exception {
			String orderNo = shop.paidOrder(member, shop.variant(100, 10), 1);
			long id = returnId(requestReturn(member, orderNo));

			shop.json(admin, post("/admin/returns/{id}/reject", id), "{}").andExpect(status().isBadRequest());
			shop.json(admin, post("/admin/returns/{id}/reject", id), "{\"note\": \"已超過鑑賞期\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("REJECTED"))
				.andExpect(jsonPath("$.reviewNote").value("已超過鑑賞期"))
				.andExpect(jsonPath("$.reviewerId").isNumber());
			shop.json(admin, post("/admin/returns/{id}/approve", id), "{}").andExpect(status().isConflict());

			requestReturn(member, orderNo).andExpect(status().isCreated());
			shop.as(member, get("/orders/{no}/returns", orderNo))
				.andExpect(jsonPath("$[0].status").value("REQUESTED"))
				.andExpect(jsonPath("$[1].status").value("REJECTED"));
		}

		@Test
		void 核准後退款完成_回補庫存_訂單改REFUNDED_重複呼叫不會補兩次() throws Exception {
			long v = shop.variant(100, 10);
			String orderNo = shop.paidOrder(member, v, 4);
			assertThat(shop.stockOf(v)).isEqualTo(6);
			long id = returnId(requestReturn(member, orderNo));

			// 還沒核准不能退款
			assertThat(refund(id))
				.isEqualTo(RefundResult.NOT_REFUNDABLE);

			mvc.perform(post("/admin/returns/{id}/approve", id).cookie(admin).with(TestRequests.xsrf(mvc)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("APPROVED"));
			shop.as(admin, get("/admin/returns").param("status", "APPROVED"))
				.andExpect(jsonPath("$.content[?(@.id == " + id + ")].orderNo").value(orderNo));

			var refundable = refunds.findForRefund(id).orElseThrow();
			assertThat(refundable.amount()).isEqualTo(460);
			assertThat(refundable.orderNo()).isEqualTo(orderNo);

			assertThat(refund(id))
				.isEqualTo(RefundResult.REFUNDED);
			assertThat(shop.stockOf(v)).isEqualTo(10);
			assertThat(shop.orderStatus(orderNo)).isEqualTo("REFUNDED");
			shop.as(member, get("/orders/{no}/returns", orderNo))
				.andExpect(jsonPath("$[0].status").value("REFUNDED"))
				.andExpect(jsonPath("$[0].refundedAt").isNotEmpty());

			assertThat(refund(id))
				.isEqualTo(RefundResult.ALREADY_REFUNDED);
			assertThat(shop.stockOf(v)).isEqualTo(10);

			// 退款後不能再申請
			requestReturn(member, orderNo).andExpect(status().isConflict());
		}

	}

}
