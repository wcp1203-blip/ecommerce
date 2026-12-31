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

	@Test
	void 沒設定金鑰_不送出請求() {
		var client = client("");
		assertEcpayError(() -> client.mobileBarcodeExists("/ABC1234"));
		assertThat(request).isNull();
	}

}
