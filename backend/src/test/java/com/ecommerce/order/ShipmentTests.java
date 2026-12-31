package com.ecommerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.ecommerce.TestRequests;
import com.ecommerce.TestcontainersConfiguration;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.ecpay.CheckMacValue;
import com.ecommerce.ecpay.EcpayLogisticsClient;
import com.ecommerce.ecpay.EcpayLogisticsClient.CreateRequest;
import com.ecommerce.ecpay.EcpayLogisticsClient.CreatedShipment;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 建立物流單、物流狀態通知（#76）。建單不會真的呼叫綠界；通知的驗章用真的 */
@SpringBootTest(properties = { "app.rate-limit.registrations-per-ip.limit=10000",
		"app.ecpay.logistics.hash-key=" + ShipmentTests.HASH_KEY, "app.ecpay.logistics.hash-iv=" + ShipmentTests.HASH_IV })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ShipmentTests {

	static final String HASH_KEY = "XBERn1YOvpM9nfZc"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String HASH_IV = "h1ONHk4P4yqbl5LK"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final CheckMacValue ECPAY = new CheckMacValue(HASH_KEY, HASH_IV, CheckMacValue.Algorithm.MD5);

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@MockitoSpyBean
	EcpayLogisticsClient ecpay;

	TestShop shop;

	Cookie member;

	Cookie admin;

	String logisticsId;

	@BeforeEach
	void setUp() throws Exception {
		shop = new TestShop(mvc, jdbc);
		member = shop.register();
		admin = TestRequests.adminSession(mvc, jdbc);
		logisticsId = UUID.randomUUID().toString().substring(0, 18);
		doReturn(new CreatedShipment(logisticsId, "D88802342324")).when(ecpay).create(any());
	}

	ResultActions createShipment(String orderNo) throws Exception {
		return shop.as(admin, post("/admin/orders/{no}/shipment", orderNo));
	}

	String shippedOrder() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 1);
		createShipment(orderNo).andExpect(status().isOk());
		return orderNo;
	}

	Map<String, String> notification(String rtnCode) {
		Map<String, String> params = new TreeMap<>(Map.of("MerchantID", "2000933", "AllPayLogisticsID", logisticsId,
				"MerchantTradeNo", "EC1", "RtnCode", rtnCode, "RtnMsg", "狀態", "ReceiverName", "王小明"));
		params.put(CheckMacValue.PARAM, ECPAY.sign(params));
		return params;
	}

	ResultActions send(Map<String, String> params) throws Exception {
		MockHttpServletRequestBuilder request = post("/ecpay/logistics/notify")
			.contentType(MediaType.APPLICATION_FORM_URLENCODED);
		params.forEach(request::param);
		return mvc.perform(request);
	}

	void notifyOk(String rtnCode) throws Exception {
		send(notification(rtnCode)).andExpect(status().isOk()).andExpect(content().string("1|OK"));
	}

	String shipmentStatus(String orderNo) {
		return jdbc.queryForObject(
				"SELECT s.status FROM shipments s JOIN orders o ON o.id = s.order_id WHERE o.order_no = ?", String.class,
				orderNo);
	}

	@Test
	void 建立物流單_存編號_訂單還是已付款_寫稽核紀錄() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 2);
		createShipment(orderNo).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PAID"))
			.andExpect(jsonPath("$.shipment.status").value("CREATED"))
			.andExpect(jsonPath("$.shipment.trackingNo").value("D88802342324"))
			.andExpect(jsonPath("$.shipment.logisticsId").value(logisticsId));
		// 金額不含運費；測試環境不送客人的姓名、電話
		verify(ecpay).create(new CreateRequest(orderNo, "UNIMARTC2C", "131386", 200, "黑色 T 恤 等 2 件", "測試收件",
				"0912345678"));
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM audit_logs WHERE action = 'SHIPMENT_CREATED' AND target_id = ? AND actor_id IS NOT NULL
				""", Integer.class, orderNo)).isEqualTo(1);

		createShipment(orderNo).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INVALID_ORDER_STATE"));
		verify(ecpay, times(1)).create(any());
	}

	@Test
	void 不能出貨的訂單_不會呼叫綠界() throws Exception {
		createShipment("NOSUCHORDER").andExpect(status().isNotFound());
		String unpaid = shop.placeOrder(member, shop.variant(100, 10), 1);
		createShipment(unpaid).andExpect(status().isConflict());

		String returning = shop.paidOrder(member, shop.variant(100, 10), 1);
		shop.json(member, post("/orders/{no}/returns", returning), "{\"reason\": \"不想要了\"}")
			.andExpect(status().is2xxSuccessful());
		createShipment(returning).andExpect(status().isConflict());

		String paid = shop.paidOrder(member, shop.variant(100, 10), 1);
		shop.as(member, post("/admin/orders/{no}/shipment", paid)).andExpect(status().isForbidden());
		verify(ecpay, never()).create(any());
	}

	@Test
	void 綠界失敗是502_可以再按一次() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 1);
		doThrow(new ApiException(ErrorCode.ECPAY_ERROR, "綠界無法建立物流單：門市不存在")).when(ecpay).create(any());
		createShipment(orderNo).andExpect(status().isBadGateway())
			.andExpect(jsonPath("$.detail").value("綠界無法建立物流單：門市不存在"));
		assertThat(shipmentStatus(orderNo)).isEqualTo("PENDING");

		doReturn(new CreatedShipment(logisticsId, "D1")).when(ecpay).create(any());
		createShipment(orderNo).andExpect(status().isOk());
	}

	@Test
	void 建單途中訂單被退款_存下物流單但提醒管理員() throws Exception {
		String orderNo = shop.paidOrder(member, shop.variant(100, 10), 1);
		doAnswer(call -> {
			jdbc.update("UPDATE orders SET status = 'REFUNDED' WHERE order_no = ?", orderNo);
			return new CreatedShipment(logisticsId, "D1");
		}).when(ecpay).create(any());
		createShipment(orderNo).andExpect(status().isConflict());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM shipments WHERE logistics_id = ?", Integer.class,
				logisticsId)).isEqualTo(1);
		// 之後的通知也不能把已退款的訂單改回已出貨
		notifyOk("2030");
		assertThat(shop.orderStatus(orderNo)).isEqualTo("REFUNDED");
	}

	@ParameterizedTest
	@CsvSource({ "2030,SHIPPED,SHIPPED", "3024,SHIPPED,SHIPPED", "2073,ARRIVED,SHIPPED", "3018,ARRIVED,SHIPPED",
			"2098,ARRIVED,SHIPPED", "2067,PICKED_UP,COMPLETED", "3022,PICKED_UP,COMPLETED", "2074,RETURNED,SHIPPED",
			"3020,RETURNED,SHIPPED", "300,CREATED,PAID", "9999,CREATED,PAID" })
	void 通知代碼對應的狀態(String rtnCode, String shipment, String order) throws Exception {
		String orderNo = shippedOrder();
		notifyOk(rtnCode);
		assertThat(shipmentStatus(orderNo)).isEqualTo(shipment);
		assertThat(shop.orderStatus(orderNo)).isEqualTo(order);
	}

	@Test
	void 狀態只能往前走_重複和舊的通知不改() throws Exception {
		String orderNo = shippedOrder();
		notifyOk("2030");
		notifyOk("2073");
		notifyOk("2067");
		notifyOk("2067");
		notifyOk("2073");
		notifyOk("2074");
		assertThat(shipmentStatus(orderNo)).isEqualTo("PICKED_UP");
		assertThat(shop.orderStatus(orderNo)).isEqualTo("COMPLETED");
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM audit_logs WHERE action = 'ORDER_STATUS_CHANGED' AND target_id = ? AND actor_id IS NULL
				""", Integer.class, orderNo)).isEqualTo(2);
	}

	@Test
	void 假的通知不改狀態() throws Exception {
		String orderNo = shippedOrder();
		Map<String, String> forged = notification("2030");
		forged.put("RtnCode", "2067");
		send(forged).andExpect(status().isBadRequest()).andExpect(content().string("0|CheckMacValue Error"));
		Map<String, String> unsigned = notification("2067");
		unsigned.remove(CheckMacValue.PARAM);
		send(unsigned).andExpect(status().isBadRequest());
		Map<String, String> otherMerchant = notification("2067");
		otherMerchant.put("MerchantID", "2000132");
		otherMerchant.put(CheckMacValue.PARAM, ECPAY.sign(otherMerchant));
		send(otherMerchant).andExpect(status().isBadRequest());
		assertThat(shipmentStatus(orderNo)).isEqualTo("CREATED");

		logisticsId = "NOSUCH";
		send(notification("2067")).andExpect(status().isBadRequest())
			.andExpect(content().string("0|Shipment Not Found"));
	}

}
