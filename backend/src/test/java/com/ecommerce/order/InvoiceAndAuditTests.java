package com.ecommerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.audit.AuditLog;
import com.ecommerce.audit.AuditLogger;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/** 發票選項（#75、#147）和稽核紀錄（#136） */
@SpringBootTest(properties = "app.rate-limit.registrations-per-ip.limit=10000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class InvoiceAndAuditTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	AuditLogger audit;

	@Autowired
	TransactionTemplate transaction;

	TestShop shop;

	Cookie member;

	@BeforeEach
	void setUp() throws Exception {
		shop = new TestShop(mvc, jdbc);
		member = shop.register();
	}

	Map<String, Object> invoiceRow(String orderNo) {
		return jdbc.queryForMap("SELECT i.* FROM invoices i JOIN orders o ON o.id = i.order_id WHERE o.order_no = ?",
				orderNo);
	}

	String orderWithInvoice(String invoiceJson) throws Exception {
		shop.addToCart(member, shop.variant(100, 10), 1);
		String body = shop.createOrder(member, TestShop.orderBody(", \"invoice\": " + invoiceJson))
			.andExpect(status().isCreated())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return JsonPath.read(body, "$.orderNo");
	}

	@Nested
	class 發票選項 {

		@Test
		void 沒帶是綠界會員載具_建立待開立的發票() throws Exception {
			String orderNo = shop.placeOrder(member, shop.variant(100, 10), 1);
			Map<String, Object> row = invoiceRow(orderNo);
			assertThat(row).containsEntry("relate_number", orderNo)
				.containsEntry("carrier_type", "1")
				.containsEntry("donation", false)
				.containsEntry("status", "PENDING");
			shop.as(member, get("/orders/{no}", orderNo))
				.andExpect(jsonPath("$.invoice.type").value("MEMBER_CARRIER"))
				.andExpect(jsonPath("$.invoice.status").value("PENDING"))
				.andExpect(jsonPath("$.invoice.invoiceNo").isEmpty());
		}

		@Test
		void 手機條碼_轉大寫存起來() throws Exception {
			String orderNo = orderWithInvoice("{\"type\": \"MOBILE_BARCODE\", \"carrierNum\": \"/abc+1.2\"}");
			assertThat(invoiceRow(orderNo)).containsEntry("carrier_type", "3").containsEntry("carrier_num", "/ABC+1.2");
		}

		@Test
		void 自然人憑證_捐贈_統編() throws Exception {
			assertThat(invoiceRow(orderWithInvoice("{\"type\": \"CITIZEN_CERT\", \"carrierNum\": \"AB12345678901234\"}")))
				.containsEntry("carrier_type", "2");
			assertThat(invoiceRow(orderWithInvoice("{\"type\": \"DONATION\", \"loveCode\": \"168001\"}")))
				.containsEntry("donation", true)
				.containsEntry("love_code", "168001")
				.containsEntry("carrier_type", null);
			Map<String, Object> company = invoiceRow(orderWithInvoice("{\"type\": \"COMPANY\", \"taxId\": \"04595257\"}"));
			assertThat(company).containsEntry("customer_identifier", "04595257").containsEntry("carrier_type", null);
		}

		@ParameterizedTest
		@ValueSource(strings = { "{\"type\": \"MOBILE_BARCODE\"}", //
				"{\"type\": \"MOBILE_BARCODE\", \"carrierNum\": \"ABC1234\"}", // 少了 /
				"{\"type\": \"MOBILE_BARCODE\", \"carrierNum\": \"/ABC12345\"}", // 太長
				"{\"type\": \"CITIZEN_CERT\", \"carrierNum\": \"A123456789012345\"}", //
				"{\"type\": \"DONATION\", \"loveCode\": \"12\"}", //
				"{\"type\": \"DONATION\", \"loveCode\": \"168001\", \"taxId\": \"04595257\"}", // 捐贈不能有統編
				"{\"type\": \"COMPANY\", \"taxId\": \"1234567\"}", //
				"{\"type\": \"COMPANY\", \"taxId\": \"12345678\"}", // 檢查碼不對
				"{\"type\": \"MEMBER_CARRIER\", \"loveCode\": \"168001\"}", // 多填
				"{\"type\": \"PAPER\"}", "{}" })
		void 格式不對回400_不會建立訂單(String invoice) throws Exception {
			long v = shop.variant(100, 10);
			shop.addToCart(member, v, 1);
			shop.createOrder(member, TestShop.orderBody(", \"invoice\": " + invoice)).andExpect(status().isBadRequest());
			assertThat(shop.stockOf(v)).isEqualTo(10);
		}

		@Test
		void 統一編號檢查碼_第7碼是7的特例() {
			assertThat(com.ecommerce.invoice.TaxIdsAccessor.isValid("04595257")).isTrue();
			assertThat(com.ecommerce.invoice.TaxIdsAccessor.isValid("12345675")).isTrue(); // 第 7 碼 7，算 1 時能被 5 整除
			assertThat(com.ecommerce.invoice.TaxIdsAccessor.isValid("12345678")).isFalse();
			assertThat(com.ecommerce.invoice.TaxIdsAccessor.isValid("0459525")).isFalse();
		}

	}

	@Nested
	class 稽核紀錄 {

		List<AuditLog> history(String type, Object id) {
			return transaction.execute(tx -> audit.history(type, id));
		}

		@Test
		void 後台改商品和規格_記錄是誰改的和改前改後() throws Exception {
			Cookie admin = TestRequests.adminSession(mvc, jdbc);
			long adminId = TestRequests.userIdOf(mvc, admin);

			String created = shop.json(admin, post("/admin/products"), "{\"name\": \"帽子\", \"slug\": \"audit-hat-"
					+ System.nanoTime() + "\"}").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
			long productId = ((Number) JsonPath.read(created, "$.id")).longValue();
			shop.json(admin, patch("/admin/products/{id}", productId), "{\"name\": \"毛帽\"}").andExpect(status().isOk());
			// 沒有真的改到東西就不記
			shop.json(admin, patch("/admin/products/{id}", productId), "{\"name\": \"毛帽\"}").andExpect(status().isOk());

			List<AuditLog> logs = history("PRODUCT", productId);
			assertThat(logs).extracting(AuditLog::getAction).containsExactly("PRODUCT_UPDATED", "PRODUCT_CREATED");
			assertThat(logs).allSatisfy(log -> assertThat(log.getActorId()).isEqualTo(adminId));
			assertThat(logs.get(0).getBefore()).containsEntry("name", "帽子");
			assertThat(logs.get(0).getAfter()).containsEntry("name", "毛帽");

			String variant = shop.json(admin, post("/admin/products/{id}/variants", productId),
					"{\"sku\": \"AUDIT-" + System.nanoTime() + "\", \"name\": \"F\", \"price\": 300, \"stock\": 5}")
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
			long variantId = ((Number) JsonPath.read(variant, "$.id")).longValue();
			shop.json(admin, patch("/admin/variants/{id}", variantId), "{\"version\": 0, \"price\": 250, \"stock\": 2}")
				.andExpect(status().isOk());
			AuditLog update = history("VARIANT", variantId).get(0);
			assertThat(update.getAction()).isEqualTo("VARIANT_UPDATED");
			assertThat(update.getBefore()).containsEntry("price", 300).containsEntry("stock", 5);
			assertThat(update.getAfter()).containsEntry("price", 250).containsEntry("stock", 2);
		}

		@Test
		void 會員取消訂單有紀錄() throws Exception {
			String orderNo = shop.placeOrder(member, shop.variant(100, 10), 1);
			shop.as(member, post("/orders/{no}/cancel", orderNo)).andExpect(status().isOk());
			AuditLog log = history("ORDER", orderNo).get(0);
			assertThat(log.getAction()).isEqualTo("ORDER_CANCELLED_BY_CUSTOMER");
			assertThat(log.getActorId()).isNotNull();
			assertThat(log.getAfter()).containsEntry("status", "CANCELLED");
		}

		@Test
		void 紀錄不能改_不能刪_密碼電話之類的欄位不存() {
			transaction.executeWithoutResult(tx -> audit.record(1L, "TEST", "TEST", "redact", null,
					Map.of("name", "王小明", "password", "secret!", "recipientPhone", "0912345678",
							"nested", Map.of("token", "abc", "ok", 1))));
			AuditLog log = history("TEST", "redact").get(0);
			assertThat(log.getAfter()).containsOnlyKeys("name", "nested");
			assertThat(log.getAfter().get("nested")).isEqualTo(Map.of("ok", 1));

			assertThatThrownBy(() -> jdbc.update("UPDATE audit_logs SET action = 'X' WHERE id = ?", log.getId()))
				.hasMessageContaining("只能新增");
			assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_logs WHERE id = ?", log.getId()))
				.hasMessageContaining("只能新增");
			assertThatThrownBy(() -> jdbc.execute("TRUNCATE audit_logs")).hasMessageContaining("只能新增");
		}

		@Test
		void 一定要在transaction裡寫() {
			assertThatThrownBy(() -> audit.record(1L, "TEST", "TEST", "x", null, null))
				.isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
		}

	}

}
