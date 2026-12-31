package com.ecommerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.ecpay.EcpayInvoiceClient;
import com.ecommerce.ecpay.EcpayInvoiceClient.FoundInvoice;
import com.ecommerce.ecpay.EcpayInvoiceClient.IssueRequest;
import com.ecommerce.ecpay.EcpayInvoiceClient.IssuedInvoice;
import com.ecommerce.ecpay.EcpayInvoiceClient.Item;
import com.ecommerce.ecpay.EcpayRejectedException;
import com.ecommerce.invoice.InvoiceIssuer;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 付款後自動開立發票（#25）。綠界用假的 */
@SpringBootTest(properties = "app.rate-limit.registrations-per-ip.limit=10000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class InvoiceIssuerTests {

	static final Instant ISSUED_AT = Instant.parse("2026-12-31T12:08:42Z");

	static int next = 10000000;

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	InvoiceIssuer issuer;

	@MockitoBean
	EcpayInvoiceClient ecpay;

	TestShop shop;

	Cookie member;

	@BeforeEach
	void setUp() throws Exception {
		shop = new TestShop(mvc, jdbc);
		member = shop.register();
		// 前一個測試留下的訂單不要再開發票
		jdbc.update("UPDATE orders SET status = 'CANCELLED'");
		when(ecpay.configured()).thenReturn(true);
	}

	static IssuedInvoice invoice() {
		return new IssuedInvoice("AB" + next++, ISSUED_AT, "0866");
	}

	Map<String, Object> row(String orderNo) {
		return jdbc.queryForMap("SELECT * FROM invoices WHERE relate_number = ?", orderNo);
	}

	@Test
	void 已付款的訂單_開立並存號碼_寫稽核紀錄_只開一次() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 2);
		IssuedInvoice issued = invoice();
		when(ecpay.issue(any())).thenReturn(issued);

		assertThat(issuer.issueDue()).isEqualTo(1);
		assertThat(issuer.issueDue()).isZero();

		ArgumentCaptor<IssueRequest> sent = ArgumentCaptor.forClass(IssueRequest.class);
		verify(ecpay, times(1)).issue(sent.capture());
		// 含運費；測試環境不送客人的 Email
		assertThat(sent.getValue()).isEqualTo(new IssueRequest(orderNo, "test@example.com", null, null, "1", null, 260,
				List.of(new Item("黑色 T 恤 XL", 2, "件", 100), new Item("運費", 1, "式", 60))));
		assertThat(row(orderNo)).containsEntry("status", "ISSUED")
			.containsEntry("invoice_no", issued.invoiceNo())
			.containsEntry("random_number", "0866");
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM audit_logs WHERE action = 'INVOICE_ISSUED' AND actor_id IS NULL
				AND after ->> 'orderNo' = ? AND after ->> 'invoiceNo' = ?
				""", Integer.class, orderNo, issued.invoiceNo())).isEqualTo(1);
	}

	@Test
	void 還沒付款_已退款_沒設定金鑰_都不開() throws Exception {
		shop.placeOrder(member, shop.variant(100, 10), 1);
		String refunded = shop.paidOrder(member, shop.variant(100, 10), 1);
		jdbc.update("UPDATE orders SET status = 'REFUNDED' WHERE order_no = ?", refunded);
		assertThat(issuer.issueDue()).isZero();

		shop.paidOrder(member, shop.variant(100, 10), 1);
		when(ecpay.configured()).thenReturn(false);
		assertThat(issuer.issueDue()).isZero();
		verify(ecpay, never()).issue(any());
	}

	@Test
	void 舊的統編發票沒有存載具_還是用會員載具開() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 1);
		jdbc.update("UPDATE invoices SET customer_identifier = '04595257', carrier_type = NULL WHERE relate_number = ?",
				orderNo);
		when(ecpay.issue(any())).thenReturn(invoice());
		assertThat(issuer.issueDue()).isEqualTo(1);
		ArgumentCaptor<IssueRequest> sent = ArgumentCaptor.forClass(IssueRequest.class);
		verify(ecpay).issue(sent.capture());
		assertThat(sent.getValue().taxId()).isEqualTo("04595257");
		assertThat(sent.getValue().carrierType()).isEqualTo("1");
	}

	@Test
	void 上次逾時但其實開成功_查回原本那張() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 1);
		when(ecpay.issue(any())).thenThrow(new ApiException(ErrorCode.ECPAY_ERROR, "逾時"))
			.thenThrow(new EcpayRejectedException(EcpayInvoiceClient.DUPLICATE_RELATE_NUMBER, "自訂編號重覆"));
		IssuedInvoice issued = invoice();
		when(ecpay.findByRelateNumber(orderNo)).thenReturn(new FoundInvoice(issued, 160, true));

		assertThat(issuer.issueDue()).isZero();
		assertThat(row(orderNo)).containsEntry("status", "PENDING");
		assertThat(issuer.issueDue()).isEqualTo(1);
		assertThat(row(orderNo)).containsEntry("status", "ISSUED").containsEntry("invoice_no", issued.invoiceNo());
	}

	@Test
	void 重複編號但金額不同或已作廢_不會認錯發票() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 1);
		String other = shop.paidOrder(member, shop.variant(100, 10), 1);
		when(ecpay.issue(any()))
			.thenThrow(new EcpayRejectedException(EcpayInvoiceClient.DUPLICATE_RELATE_NUMBER, "自訂編號重覆"));
		when(ecpay.findByRelateNumber(orderNo)).thenReturn(new FoundInvoice(invoice(), 999, true));
		when(ecpay.findByRelateNumber(other)).thenReturn(new FoundInvoice(invoice(), 160, false));
		assertThat(issuer.issueDue()).isZero();
		assertThat(row(orderNo)).containsEntry("status", "PENDING").containsEntry("invoice_no", null);
		assertThat(row(other)).containsEntry("status", "PENDING").containsEntry("invoice_no", null);
	}

	@Test
	void 一張被拒絕_不影響其他張_也不會馬上重試() throws Exception {
		String bad = shop.paidOrder(member, shop.variant(100, 10), 1);
		String good = shop.paidOrder(member, shop.variant(100, 10), 1);
		when(ecpay.issue(any())).thenAnswer(call -> {
			if (call.<IssueRequest>getArgument(0).relateNumber().equals(bad)) {
				throw new EcpayRejectedException(5070350, "查無可使用字軌或發票號碼");
			}
			return invoice();
		});
		assertThat(issuer.issueDue()).isEqualTo(1);
		assertThat(row(bad)).containsEntry("status", "PENDING");
		assertThat(row(good)).containsEntry("status", "ISSUED");
		assertThat(issuer.issueDue()).isZero();
		verify(ecpay, times(2)).issue(any());
	}

	@Test
	void 連不上綠界_這次就停() throws Exception {
		shop.paidOrder(member, shop.variant(100, 10), 1);
		shop.paidOrder(member, shop.variant(100, 10), 1);
		when(ecpay.issue(any())).thenThrow(new ApiException(ErrorCode.ECPAY_ERROR, "連不上"));
		assertThat(issuer.issueDue()).isZero();
		verify(ecpay, times(1)).issue(any());
	}

}
