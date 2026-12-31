package com.ecommerce.order;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.ecommerce.auth.AuthenticatedUser;
import com.ecommerce.order.ShipmentService.NotifyResult;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 建立綠界物流單、接收物流狀態通知（#76，張） */
@RestController
class ShipmentController {

	private static final MediaType TEXT_PLAIN_UTF8 = new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);

	private final ShipmentService shipments;

	private final AdminOrderService adminOrders;

	ShipmentController(ShipmentService shipments, AdminOrderService adminOrders) {
		this.shipments = shipments;
		this.adminOrders = adminOrders;
	}

	/** 限 ADMIN（SecurityConfig 的 /admin/**） */
	@PostMapping("/admin/orders/{orderNo}/shipment")
	AdminOrderResponse create(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Pattern(regexp = "^[A-Za-z0-9]{1,20}$") String orderNo) {
		this.shipments.create(me.id(), orderNo);
		return this.adminOrders.get(orderNo);
	}

	/**
	 * 綠界物流狀態通知（server-to-server）。不用登入、不檢查 CSRF（SecurityConfig 的 /ecpay/**），真偽靠 CheckMacValue。
	 */
	@PostMapping(path = "/ecpay/logistics/notify", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
	ResponseEntity<String> notify(@RequestParam Map<String, String> params) {
		NotifyResult result = this.shipments.handleNotification(params);
		return ResponseEntity.status(result == NotifyResult.OK ? 200 : 400)
			.contentType(TEXT_PLAIN_UTF8)
			.body(result.body());
	}

}
