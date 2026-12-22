package com.ecommerce.ecpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.api.Test;

class EcpayPropertiesTests {

	static final EcpayProperties.Logistics LOGISTICS = new EcpayProperties.Logistics("2000933");

	@Test
	void 測試環境用stage網址() {
		var props = new EcpayProperties(false, URI.create("http://localhost:3000"), LOGISTICS);

		assertThat(props.cvsMapUrl()).hasToString("https://logistics-stage.ecpay.com.tw/Express/map");
	}

	@Test
	void 正式環境用正式網址() {
		var props = new EcpayProperties(true, URI.create("https://flover.tw"), LOGISTICS);

		assertThat(props.cvsMapUrl()).hasToString("https://logistics.ecpay.com.tw/Express/map");
	}

	@Test
	void 前端網址結尾有沒有斜線都一樣() {
		assertThat(new EcpayProperties(false, URI.create("https://flover.tw/"), LOGISTICS).frontendUrl("/checkout"))
			.isEqualTo("https://flover.tw/checkout");
		assertThat(new EcpayProperties(false, URI.create("https://flover.tw"), LOGISTICS).frontendUrl("/checkout"))
			.isEqualTo("https://flover.tw/checkout");
	}

	@Test
	void 前端網址要是完整的http網址() {
		assertThatThrownBy(() -> new EcpayProperties(false, URI.create("/checkout"), LOGISTICS))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new EcpayProperties(false, URI.create("javascript:alert(1)"), LOGISTICS))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void 正式環境的前端網址一定要https() {
		assertThatThrownBy(() -> new EcpayProperties(true, URI.create("http://flover.tw"), LOGISTICS))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void 沒有物流特店編號就啟動失敗() {
		assertThatThrownBy(() -> new EcpayProperties(false, URI.create("https://flover.tw"),
				new EcpayProperties.Logistics(" ")))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
