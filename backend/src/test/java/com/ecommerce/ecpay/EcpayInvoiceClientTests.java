package com.ecommerce.ecpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 綠界發票 API 的加密與回應處理（#147）。用本機的假伺服器代替綠界，不會連到外面。 */
class EcpayInvoiceClientTests {

	static final String HASH_KEY = "ejCk326UnaZWKisg"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String HASH_IV = "q9jcZX8Ib9LM8wYk"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final EcpayAes AES = new EcpayAes(HASH_KEY, HASH_IV);

	final JsonMapper json = new JsonMapper();

	HttpServer server;

	int status = 200;

	String response;

	String path;

	JsonNode request;

	@BeforeEach
	void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/", exchange -> {
			path = exchange.getRequestURI().getPath();
			request = json.readTree(exchange.getRequestBody().readAllBytes());
			byte[] body = response.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	EcpayInvoiceClient client(String merchantId) {
		return new EcpayInvoiceClient(new EcpayProperties.Invoice(merchantId, HASH_KEY, HASH_IV),
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/B2CInvoice/"), json,
				Clock.fixed(Instant.ofEpochSecond(1_800_000_000L), ZoneOffset.UTC));
	}

	void reply(String data) {
		response = json.writeValueAsString(
				Map.of("TransCode", 1, "TransMsg", "Success", "Data", AES.encrypt(data)));
	}

	void assertEcpayError(ThrowingCallable call) {
		assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
				ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.ECPAY_ERROR));
	}

	@Test
	void 加解密符合綠界官方範例() {
		String plain = "{\"Name\":\"Test\",\"ID\":\"A123456789\"}";
		String upper = "uvI4yrErM37XNQkXGAgRgJAgHn2t72jahaMZzYhWL1HmvH4WV18VJDP2i9pTbC+tby5nxVExLLFyAkbjbS2Dvg==";
		String lower = "ZD/z07UvdmL3aYz0tsVo+bFXF5VldNcns6ezyfea777KOmLiizrUNDYe+v1bh2QTT4AySf1NICgXxWXB6f7c6A==";
		assertThat(AES.encrypt(plain)).isEqualTo(upper);
		assertThat(AES.decrypt(upper)).isEqualTo(plain);
		assertThat(AES.decrypt(lower)).isEqualTo(plain);
		assertThat(AES.decrypt(AES.encrypt("綠界 +/%&"))).isEqualTo("綠界 +/%&");
	}

	@Test
	void 手機條碼_送出的格式和結果() {
		reply("{\"RtnCode\":1,\"RtnMsg\":\"\",\"IsExist\":\"Y\"}");
		assertThat(client("2000132").mobileBarcodeExists("/ABC+1.2")).isTrue();
		assertThat(path).isEqualTo("/B2CInvoice/CheckBarcode");
		assertThat(request.path("MerchantID").asString()).isEqualTo("2000132");
		assertThat(request.path("RqHeader").path("Timestamp").asLong()).isEqualTo(1_800_000_000L);
		JsonNode data = json.readTree(AES.decrypt(request.path("Data").asString()));
		assertThat(data.path("MerchantID").asString()).isEqualTo("2000132");
		assertThat(data.path("BarCode").asString()).isEqualTo("/ABC+1.2");

		reply("{\"RtnCode\":1,\"RtnMsg\":\"\",\"IsExist\":\"N\"}");
		assertThat(client("2000132").mobileBarcodeExists("/ABC+1.2")).isFalse();
	}

	@Test
	void 捐贈碼_回受贈單位名稱() {
		reply("{\"RtnCode\":1,\"RtnMsg\":\"成功\",\"IsExist\":\"Y\",\"OrganName\":\"綠界科技\"}");
		assertThat(client("2000132").loveCode("168001")).isEqualTo(new EcpayInvoiceClient.LoveCode(true, "綠界科技"));
		assertThat(path).isEqualTo("/B2CInvoice/CheckLoveCode");

		reply("{\"RtnCode\":1,\"RtnMsg\":\"成功\",\"IsExist\":\"N\",\"OrganName\":\"\"}");
		assertThat(client("2000132").loveCode("0000000")).isEqualTo(new EcpayInvoiceClient.LoveCode(false, null));
	}

	@Test
	void 綠界失敗或回應看不懂_是ECPAY_ERROR_不會當成不存在() {
		var client = client("2000132");
		reply("{\"RtnCode\":9000001,\"RtnMsg\":\"系統維護\",\"IsExist\":\"N\"}");
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		reply("{\"RtnCode\":1,\"RtnMsg\":\"\"}");
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		response = "{\"TransCode\":0,\"TransMsg\":\"Fail\",\"Data\":\"\"}";
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		response = "{\"TransCode\":1,\"TransMsg\":\"\",\"Data\":\"not-encrypted\"}";
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		response = "<html>maintenance</html>";
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		response = "";
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		status = 500;
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		server.stop(0);
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
	}

	static final EcpayInvoiceClient.IssueRequest ORDER = new EcpayInvoiceClient.IssueRequest("EC1", "a@example.com",
			"04595257", null, "1", null, 260, List.of(new EcpayInvoiceClient.Item("T 恤 XL", 2, "件", 100),
					new EcpayInvoiceClient.Item("運費", 1, "式", 60)));

	@Test
	void 開立發票_送出的欄位和結果() {
		reply("{\"RtnCode\":1,\"RtnMsg\":\"開立發票成功\",\"InvoiceNo\":\"UV11100012\","
				+ "\"InvoiceDate\":\"2026/12/31 20:08:42\",\"RandomNumber\":\"0866\"}");
		assertThat(client("2000132").issue(ORDER)).isEqualTo(
				new EcpayInvoiceClient.IssuedInvoice("UV11100012", Instant.parse("2026-12-31T12:08:42Z"), "0866"));
		assertThat(path).isEqualTo("/B2CInvoice/Issue");
		JsonNode data = json.readTree(AES.decrypt(request.path("Data").asString()));
		assertThat(data).isEqualTo(json.readTree("""
				{"MerchantID": "2000132", "RelateNumber": "EC1", "CustomerIdentifier": "04595257",
				 "CustomerEmail": "a@example.com", "Print": "0", "Donation": "0", "LoveCode": "", "CarrierType": "1",
				 "CarrierNum": "", "TaxType": "1", "SalesAmount": 260, "InvType": "07", "vat": "1", "Items": [
				  {"ItemSeq": 1, "ItemName": "T 恤 XL", "ItemCount": 2, "ItemWord": "件", "ItemPrice": 100, "ItemAmount": 200},
				  {"ItemSeq": 2, "ItemName": "運費", "ItemCount": 1, "ItemWord": "式", "ItemPrice": 60, "ItemAmount": 60}]}
				"""));
	}

	@Test
	void 開立被拒絕_帶綠界的代碼_成功但沒有號碼也算失敗() {
		reply("{\"RtnCode\":5070357,\"RtnMsg\":\"自訂編號重覆\"}");
		assertThatThrownBy(() -> client("2000132").issue(ORDER)).isInstanceOfSatisfying(EcpayRejectedException.class,
				ex -> assertThat(ex.getRtnCode()).isEqualTo(EcpayInvoiceClient.DUPLICATE_RELATE_NUMBER));
		reply("{\"RtnCode\":1,\"InvoiceNo\":\"\",\"InvoiceDate\":\"2026-12-31 20:08:42\"}");
		assertEcpayError(() -> client("2000132").issue(ORDER));
		reply("{\"RtnCode\":1,\"InvoiceNo\":\"UV11100012\",\"InvoiceDate\":\"\"}");
		assertEcpayError(() -> client("2000132").issue(ORDER));
	}

	@Test
	void 用訂單編號查發票_作廢的不算有效() {
		String found = "{\"RtnCode\":1,\"IIS_Number\":\"OQ33010605\",\"IIS_Create_Date\":\"2026-12-31 20:08:42\","
				+ "\"IIS_Random_Number\":\"6113\",\"IIS_Sales_Amount\":100,\"IIS_Issue_Status\":\"1\",\"IIS_Invalid_Status\":\"0\"}";
		reply(found);
		assertThat(client("2000132").findByRelateNumber("EC1")).isEqualTo(new EcpayInvoiceClient.FoundInvoice(
				new EcpayInvoiceClient.IssuedInvoice("OQ33010605", Instant.parse("2026-12-31T12:08:42Z"), "6113"), 100, true));
		assertThat(path).isEqualTo("/B2CInvoice/GetIssue");
		reply(found.replace("Invalid_Status\":\"0", "Invalid_Status\":\"1"));
		assertThat(client("2000132").findByRelateNumber("EC1").valid()).isFalse();
	}

	@Test
	void 沒設定金鑰_不送出請求() {
		var client = client("");
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		assertThat(request).isNull();
	}

}
