package com.ecommerce.order;

import java.util.Arrays;
import java.util.List;

import com.ecommerce.logistics.ShippingMethod;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /shipping-methods：結帳頁顯示的運送方式和運費。不用登入（SecurityConfig 已開放） */
@RestController
class ShippingMethodController {

	private final OrderProperties properties;

	ShippingMethodController(OrderProperties properties) {
		this.properties = properties;
	}

	@GetMapping("/shipping-methods")
	List<ShippingOptionResponse> list() {
		return Arrays.stream(ShippingMethod.values())
			.map(method -> new ShippingOptionResponse(method, displayName(method), properties.shippingFee(),
					properties.freeShippingThreshold()))
			.toList();
	}

	private static String displayName(ShippingMethod method) {
		return switch (method) {
			case CVS_711 -> "7-ELEVEN 取貨";
			case CVS_FAMILY -> "全家取貨";
			case CVS_HILIFE -> "萊爾富取貨";
		};
	}

}
