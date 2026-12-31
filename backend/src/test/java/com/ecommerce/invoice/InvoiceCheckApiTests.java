package com.ecommerce.invoice;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.ecpay.EcpayInvoiceClient;
import com.ecommerce.ecpay.EcpayInvoiceClient.LoveCode;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** POST /invoices/check（#147） */
@SpringBootTest(properties = "app.rate-limit.registrations-per-ip.limit=10000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class InvoiceCheckApiTests {

	static final String BARCODE = "{\"type\": \"MOBILE_BARCODE\", \"carrierNum\": \"/abc1234\"}";

	@Autowired
	MockMvc mvc;

	@MockitoBean
	EcpayInvoiceClient ecpay;

	Cookie member;

	@BeforeEach
	void register() throws Exception {
		member = newMember();
	}

	Cookie newMember() throws Exception {
		return TestRequests.sessionCookie(mvc
			.perform(post("/auth/register").with(TestRequests.xsrf(mvc))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"inv-" + UUID.randomUUID()
						+ "@example.com\", \"password\": \"correct-horse-battery\", \"name\": \"王小明\"}"))
			.andExpect(status().isCreated())
			.andReturn());
	}

	ResultActions check(Cookie who, String body) throws Exception {
		return mvc.perform(post("/invoices/check").cookie(who)
			.with(TestRequests.xsrf(mvc))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	@Test
	void 手機條碼_轉大寫後問綠界() throws Exception {
		when(ecpay.mobileBarcodeExists("/ABC1234")).thenReturn(true);
		check(member, BARCODE).andExpect(status().isOk())
			.andExpect(jsonPath("$.valid").value(true))
			.andExpect(jsonPath("$.organName").isEmpty());

		when(ecpay.mobileBarcodeExists("/ABC1234")).thenReturn(false);
		check(member, BARCODE).andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(false));
	}

	@Test
	void 捐贈碼_回受贈單位() throws Exception {
		when(ecpay.loveCode("168001")).thenReturn(new LoveCode(true, "某基金會"));
		check(member, "{\"type\": \"DONATION\", \"loveCode\": \"168001\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.valid").value(true))
			.andExpect(jsonPath("$.organName").value("某基金會"));
	}

	@Test
	void 其他開法不用問綠界_格式不對是400() throws Exception {
		check(member, "{\"type\": \"COMPANY\", \"taxId\": \"04595257\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.valid").value(true));
		check(member, "{\"type\": \"MOBILE_BARCODE\", \"carrierNum\": \"ABC\"}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verifyNoInteractions(ecpay);
	}

	@Test
	void 綠界失敗是502() throws Exception {
		when(ecpay.mobileBarcodeExists(any())).thenThrow(new ApiException(ErrorCode.ECPAY_ERROR, "電子發票服務暫時無法使用"));
		check(member, BARCODE).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("ECPAY_ERROR"));
	}

	@Test
	void 沒登入是401() throws Exception {
		mvc.perform(post("/invoices/check").with(TestRequests.xsrf(mvc))
			.contentType(MediaType.APPLICATION_JSON)
			.content(BARCODE)).andExpect(status().isUnauthorized());
		verify(ecpay, never()).mobileBarcodeExists(any());
	}

	@Test
	void 同一個帳號查太多次是429_不影響別人() throws Exception {
		for (int i = 0; i < 20; i++) {
			check(member, BARCODE).andExpect(status().isOk());
		}
		check(member, BARCODE).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
		check(newMember(), BARCODE).andExpect(status().isOk());
	}

}
