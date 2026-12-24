package com.ecommerce.logistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;

/**
 * 超商電子地圖選門市（#24）。
 */
@SpringBootTest(properties = { "app.ecpay.frontend-url=https://shop.example/",
		"app.ecpay.logistics.merchant-id=2000933" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CvsMapTests {

	@Autowired
	MockMvc mvc;

	@Nested
	class 取得地圖表單 {

		@ParameterizedTest
		@CsvSource({ "CVS_711,UNIMARTC2C", "CVS_FAMILY,FAMIC2C", "CVS_HILIFE,HILIFEC2C" })
		void 回傳送到綠界測試環境的表單(String method, String subType) throws Exception {
			mvc.perform(mapForm(method).with(user("a@example.com")).with(TestRequests.xsrf(mvc)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.action").value("https://logistics-stage.ecpay.com.tw/Express/map"))
				.andExpect(jsonPath("$.fields.MerchantID").value("2000933"))
				.andExpect(jsonPath("$.fields.LogisticsType").value("CVS"))
				.andExpect(jsonPath("$.fields.LogisticsSubType").value(subType))
				.andExpect(jsonPath("$.fields.IsCollection").value("N"))
				// 經過前端的 /api 轉址，結尾的 / 不會變成 //
				.andExpect(jsonPath("$.fields.ServerReplyURL")
					.value("https://shop.example/api/ecpay/logistics/cvs-map-reply"))
				.andExpect(jsonPath("$.fields.Device").value("0"))
				// 地圖 API 不用簽章，也不能帶金鑰
				.andExpect(jsonPath("$.fields.CheckMacValue").doesNotExist());
		}

		@Test
		void 手機開的話用手機版地圖() throws Exception {
			mvc.perform(mapForm("CVS_FAMILY").with(user("a@example.com"))
				.with(TestRequests.xsrf(mvc))
				.header(HttpHeaders.USER_AGENT,
						"Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148"))
				.andExpect(jsonPath("$.fields.Device").value("1"));
		}

		@ParameterizedTest
		@ValueSource(strings = { "HOME", "CVS_OK" })
		void 不開放的運送方式回400(String method) throws Exception {
			// OK 超商 C2C 暫停服務（#149）
			mvc.perform(mapForm(method).with(user("a@example.com")).with(TestRequests.xsrf(mvc))).andExpect(status().isBadRequest());
		}

		@Test
		void 沒登入回401() throws Exception {
			mvc.perform(mapForm("CVS_711").with(TestRequests.xsrf(mvc))).andExpect(status().isUnauthorized());
		}

		@Test
		void 沒有CSRF_token回403() throws Exception {
			mvc.perform(mapForm("CVS_711").with(user("a@example.com"))).andExpect(status().isForbidden());
		}

		private MockHttpServletRequestBuilder mapForm(String method) {
			return post("/logistics/cvs-map").contentType(MediaType.APPLICATION_JSON)
				.content("{\"method\": \"" + method + "\"}");
		}

	}

	@Nested
	class 選完門市導回結帳頁 {

		@Test
		void 全家_帶門市名稱和地址導回checkout() throws Exception {
			String location = replyLocation(Map.of("LogisticsSubType", "FAMIC2C", "CVSStoreID", "006598",
					"CVSStoreName", "全家台北信義店", "CVSAddress", "台北市信義區松高路 1 號"));

			assertThat(path(location)).isEqualTo("/checkout");
			assertThat(query(location)).containsExactly(Map.entry("method", "CVS_FAMILY"),
					Map.entry("storeId", "006598"), Map.entry("storeName", "全家台北信義店"),
					Map.entry("storeAddress", "台北市信義區松高路 1 號"));
		}

		@Test
		void _7_ELEVEN_綠界測試環境實際回傳的欄位() throws Exception {
			// 2026-12-22 在 logistics-stage 實際走一次地圖抓到的值（CVSTelephone 是空的）
			String location = replyLocation(Map.of("MerchantID", "2000933", "MerchantTradeNo", "ECPay",
					"LogisticsSubType", "UNIMARTC2C", "CVSStoreID", "238669", "CVSStoreName", "經貿", "CVSAddress",
					"台北市南港區三重路19號1樓", "CVSTelephone", "", "CVSOutSide", "0", "ExtraData", ""));

			assertThat(query(location)).containsExactly(Map.entry("method", "CVS_711"), Map.entry("storeId", "238669"),
					Map.entry("storeName", "經貿"), Map.entry("storeAddress", "台北市南港區三重路19號1樓"));
		}

		@Test
		void 沒有名稱地址時只帶門市代號() throws Exception {
			String location = replyLocation(Map.of("LogisticsSubType", "UNIMARTC2C", "CVSStoreID", "131386",
					"CVSStoreName", "  ", "CVSAddress", ""));

			assertThat(query(location)).containsExactly(Map.entry("method", "CVS_711"), Map.entry("storeId", "131386"));
		}

		@Test
		void 名稱裡的特殊字元不能多塞參數進網址() throws Exception {
			String location = replyLocation(Map.of("LogisticsSubType", "HILIFEC2C", "CVSStoreID", "1328",
					"CVSStoreName", "OK&method=CVS_711&storeId=999999#x", "CVSAddress", "a+b=c\r\nSet-Cookie: x=1"));

			assertThat(location).doesNotContain("\r").doesNotContain("\n").doesNotContain("#");
			Map<String, String> query = query(location);
			assertThat(query).containsEntry("method", "CVS_HILIFE")
				.containsEntry("storeId", "1328")
				.containsEntry("storeName", "OK&method=CVS_711&storeId=999999#x")
				// 換行被拿掉
				.containsEntry("storeAddress", "a+b=cSet-Cookie: x=1")
				.hasSize(4);
		}

		@Test
		void ExtraData等其他欄位不影響轉址目標() throws Exception {
			String location = replyLocation(Map.of("LogisticsSubType", "HILIFEC2C", "CVSStoreID", "4466",
					"ExtraData", "https://evil.example/", "ServerReplyURL", "https://evil.example/"));

			assertThat(location).startsWith("/checkout?").doesNotContain("evil");
		}

		@Test
		void 太長的名稱會截斷() throws Exception {
			String location = replyLocation(Map.of("LogisticsSubType", "FAMIC2C", "CVSStoreID", "006598",
					"CVSStoreName", "店".repeat(500)));

			assertThat(query(location).get("storeName")).hasSize(50);
		}

		@ParameterizedTest
		@ValueSource(strings = { "UNIMART", "FAMI", "HILIFE", "OKMARTC2C", "TCAT", "" })
		void 不是我們開放的C2C子類型回400(String subType) throws Exception {
			mvc.perform(reply(Map.of("LogisticsSubType", subType, "CVSStoreID", "131386")))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
		}

		@ParameterizedTest
		@ValueSource(strings = { "", "1234567", "13-386", "<b>", "１２３" })
		void 門市代號格式不對回400(String storeId) throws Exception {
			mvc.perform(reply(Map.of("LogisticsSubType", "UNIMARTC2C", "CVSStoreID", storeId)))
				.andExpect(status().isBadRequest());
		}

		@Test
		void 沒有門市代號回400() throws Exception {
			mvc.perform(reply(Map.of("LogisticsSubType", "UNIMARTC2C"))).andExpect(status().isBadRequest());
		}

		@Test
		void 不需要登入和CSRF_回應不建立session() throws Exception {
			// reply() 沒有帶 user()、csrf()：綠界跨站 POST 回來本來就沒有
			mvc.perform(reply(Map.of("LogisticsSubType", "FAMIC2C", "CVSStoreID", "006598")))
				.andExpect(status().isFound())
				// XSRF-TOKEN cookie 每個回應都會發（SecurityConfig 的 CSRF 設定），這裡要確認的是沒有建立 session
				.andExpect(cookie().doesNotExist("SESSION"));
		}

		private String replyLocation(Map<String, String> params) throws Exception {
			return mvc.perform(reply(params))
				.andExpect(status().isFound())
				.andReturn()
				.getResponse()
				.getHeader(HttpHeaders.LOCATION);
		}

		private MockHttpServletRequestBuilder reply(Map<String, String> params) {
			MockHttpServletRequestBuilder request = post("/ecpay/logistics/cvs-map-reply")
				.contentType(MediaType.APPLICATION_FORM_URLENCODED);
			params.forEach(request::param);
			return request;
		}

	}

	private static String path(String location) {
		return URI.create(location).getRawPath();
	}

	/** 用和瀏覽器 URLSearchParams 一樣的規則解碼（+ 是空白） */
	private static Map<String, String> query(String location) {
		Map<String, String> result = new LinkedHashMap<>();
		String raw = URI.create(location).getRawQuery();
		for (String pair : raw.split("&")) {
			String[] kv = pair.split("=", 2);
			result.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
					URLDecoder.decode(kv.length > 1 ? kv[1] : "", StandardCharsets.UTF_8));
		}
		return result;
	}

}
