package com.ecommerce.ecpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.ecpay.EcpayLogisticsClient.CreateRequest;
import com.ecommerce.ecpay.EcpayLogisticsClient.CreatedShipment;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 建立物流單（#76）。用本機的假伺服器代替綠界，回應格式照 2026-12-31 在測試環境實際收到的 */
class EcpayLogisticsClientTests {

	static final String HASH_KEY = "XBERn1YOvpM9nfZc"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String HASH_IV = "h1ONHk4P4yqbl5LK"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final CheckMacValue SIGNER = new CheckMacValue(HASH_KEY, HASH_IV, CheckMacValue.Algorithm.MD5);

	static final CreateRequest ORDER = new CreateRequest("EC123", "UNIMARTC2C", "131386", 100, "黑色 T 恤", "王小明",
			"0912345678");

	record Reply(int status, String body) {
	}

	HttpServer server;

	final Map<String, Reply> replies = new HashMap<>();

	final List<String> paths = new ArrayList<>();

	Map<String, String> sent;

	@BeforeEach
	void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/", exchange -> {
			String path = exchange.getRequestURI().getPath();
			paths.add(path);
			sent = parse(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			Reply reply = replies.get(path);
			byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	static Map<String, String> parse(String form) {
		Map<String, String> result = new TreeMap<>();
		for (String pair : form.split("&")) {
			String[] parts = pair.split("=", 2);
			result.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
		}
		return result;
	}

	EcpayLogisticsClient client(String senderName) {
		return new EcpayLogisticsClient(
				new EcpayProperties.Logistics("2000933", HASH_KEY, HASH_IV, senderName, "0987654321"),
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"),
				"https://shop.example/api/ecpay/logistics/notify",
				Clock.fixed(Instant.parse("2026-12-31T12:28:02Z"), ZoneOffset.UTC));
	}

	static String signed(String tradeNo, String amount, String paymentNo, String validationNo) {
		Map<String, String> fields = new TreeMap<>(Map.of("AllPayLogisticsID", "3950665", "MerchantTradeNo", tradeNo,
				"GoodsAmount", amount, "CVSPaymentNo", paymentNo, "CVSValidationNo", validationNo, "BookingNote", "",
				"ReceiverName", "王小明", "RtnMsg", "訂單處理中(綠界已收到訂單資料)", "UpdateStatusDate", "2026/12/31 20:28:02"));
		fields.put(CheckMacValue.PARAM, SIGNER.sign(fields));
		return fields.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("&"));
	}

	void create(int status, String body) {
		replies.put("/Express/Create", new Reply(status, body));
	}

	void query(int status, String body) {
		replies.put("/Helper/QueryLogisticsTradeInfo/V5", new Reply(status, body));
	}

	void assertEcpayError(String detail) {
		assertThatThrownBy(() -> client("張大明").create(ORDER)).isInstanceOfSatisfying(ApiException.class, ex -> {
			assertThat(ex.getCode()).isEqualTo(ErrorCode.ECPAY_ERROR);
			assertThat(ex.toProblemDetail().getDetail()).contains(detail);
		});
	}

	@Test
	void 建單_送出的欄位和結果() {
		create(200, "1|" + signed("EC123", "100", "D8880234", "2324"));
		// 7-ELEVEN 的寄貨代碼是兩段接起來
		assertThat(client("張大明").create(ORDER)).isEqualTo(new CreatedShipment("3950665", "D88802342324"));
		assertThat(SIGNER.verify(sent)).isTrue();
		assertThat(sent).containsEntry("MerchantID", "2000933")
			.containsEntry("MerchantTradeNo", "EC123")
			.containsEntry("MerchantTradeDate", "2026/12/31 20:28:02")
			.containsEntry("LogisticsType", "CVS")
			.containsEntry("LogisticsSubType", "UNIMARTC2C")
			.containsEntry("GoodsAmount", "100")
			.containsEntry("IsCollection", "N")
			.containsEntry("GoodsName", "黑色 T 恤")
			.containsEntry("SenderName", "張大明")
			.containsEntry("SenderCellPhone", "0987654321")
			.containsEntry("ReceiverName", "王小明")
			.containsEntry("ReceiverCellPhone", "0912345678")
			.containsEntry("ReceiverStoreID", "131386")
			.containsEntry("ServerReplyURL", "https://shop.example/api/ecpay/logistics/notify");
	}

	@Test
	void 編號重複_查回原本那張() {
		create(200, "0|廠商訂單編號重覆，請重新設定");
		query(200, signed("EC123", "100", "16000601112", ""));
		assertThat(client("張大明").create(ORDER)).isEqualTo(new CreatedShipment("3950665", "16000601112"));
		assertThat(paths).containsExactly("/Express/Create", "/Helper/QueryLogisticsTradeInfo/V5");
	}

	@Test
	void 綠界拒絕_帶綠界的訊息() {
		create(200, "0|門市不存在，請重新選擇取貨門市");
		query(500, "0|找不到訂單");
		assertEcpayError("門市不存在");
		create(200, "10500040|商品金額有誤");
		assertEcpayError("商品金額有誤");
	}

	@Test
	void 回應被改過_對不上訂單_看不懂_都是失敗() {
		create(200, "1|" + signed("EC123", "100", "D8880234", "2324").replace("3950665", "9999999"));
		assertEcpayError("連不上綠界物流");
		create(200, "1|" + signed("EC999", "100", "D8880234", "2324"));
		assertEcpayError("對不上");
		create(200, "0|廠商訂單編號重覆，請重新設定");
		query(200, signed("EC123", "999", "D8880234", "2324"));
		assertEcpayError("對不上");
		create(503, "<html>maintenance</html>");
		assertEcpayError("連不上綠界物流");
		create(200, "");
		assertEcpayError("連不上綠界物流");
		server.stop(0);
		assertEcpayError("連不上綠界物流");
	}

	@Test
	void 沒設定寄件人_不送出請求() {
		assertThatThrownBy(() -> client("").create(ORDER)).isInstanceOf(ApiException.class);
		assertThat(paths).isEmpty();
	}

	@Test
	void 商品名稱_去掉綠界禁止的符號並截短() {
		assertThat(EcpayLogisticsClient.goodsName("A&B <T恤> 100% #1_新")).isEqualTo("A B T恤 100 1 新");
		assertThat(EcpayLogisticsClient.goodsName("🎁")).isEqualTo("商品");
		assertThat(EcpayLogisticsClient.goodsName("恤".repeat(60))).isEqualTo("恤".repeat(25));
	}

}
