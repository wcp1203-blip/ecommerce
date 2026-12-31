package com.ecommerce.ecpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.api.Test;

class EcpayPropertiesTests {

	static final EcpayProperties.Logistics LOGISTICS = new EcpayProperties.Logistics("2000933", null, null, null,
			null);

	@Test
	void 測試環境用stage網址() {
		var props = new EcpayProperties(false, URI.create("http://localhost:3000"), LOGISTICS, null, null);

		assertThat(props.cvsMapUrl()).hasToString("https://logistics-stage.ecpay.com.tw/Express/map");
	}

	@Test
	void 正式環境用正式網址() {
		var props = new EcpayProperties(true, URI.create("https://flover.tw"), LOGISTICS, null, null);

		assertThat(props.cvsMapUrl()).hasToString("https://logistics.ecpay.com.tw/Express/map");
	}

	@Test
	void 前端網址結尾有沒有斜線都一樣() {
		assertThat(new EcpayProperties(false, URI.create("https://flover.tw/"), LOGISTICS, null, null).frontendUrl("/checkout"))
			.isEqualTo("https://flover.tw/checkout");
		assertThat(new EcpayProperties(false, URI.create("https://flover.tw"), LOGISTICS, null, null).frontendUrl("/checkout"))
			.isEqualTo("https://flover.tw/checkout");
	}

	@Test
	void 前端網址要是完整的http網址() {
		assertThatThrownBy(() -> new EcpayProperties(false, URI.create("/checkout"), LOGISTICS, null, null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new EcpayProperties(false, URI.create("javascript:alert(1)"), LOGISTICS, null, null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void 正式環境的前端網址一定要https() {
		assertThatThrownBy(() -> new EcpayProperties(true, URI.create("http://flover.tw"), LOGISTICS, null, null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void 金流金鑰沒設定時付款停用_toString不印出金鑰() {
		var none = new EcpayProperties(false, URI.create("https://flover.tw"), LOGISTICS, null, null);
		assertThat(none.payment().configured()).isFalse();

		var payment = new EcpayProperties.Payment("3002607", "secret-key-value", "secret-iv-value");
		assertThat(payment.configured()).isTrue();
		assertThat(payment.toString()).contains("3002607").doesNotContain("secret-key-value").doesNotContain("secret-iv-value");
		assertThat(new EcpayProperties(true, URI.create("https://flover.tw"), LOGISTICS, payment, null).toString())
			.doesNotContain("secret-key-value");
	}

	@Test
	void 發票金鑰沒設定時停用_toString不印出金鑰_網址依環境切換() {
		var none = new EcpayProperties(false, URI.create("https://flover.tw"), LOGISTICS, null, null);
		assertThat(none.invoice().configured()).isFalse();
		assertThat(none.invoiceUrl()).hasToString("https://einvoice-stage.ecpay.com.tw/B2CInvoice/");

		var invoice = new EcpayProperties.Invoice("2000132", "secret-key-value", "secret-iv-value");
		var production = new EcpayProperties(true, URI.create("https://flover.tw"), LOGISTICS, null, invoice);
		assertThat(production.invoice().configured()).isTrue();
		assertThat(production.toString()).contains("2000132")
			.doesNotContain("secret-key-value")
			.doesNotContain("secret-iv-value");
		assertThat(production.invoiceUrl()).hasToString("https://einvoice.ecpay.com.tw/B2CInvoice/");
	}

	@Test
	void 金流網址依環境切換() {
		assertThat(new EcpayProperties(false, URI.create("https://flover.tw"), LOGISTICS, null, null).paymentUrl())
			.hasToString("https://payment-stage.ecpay.com.tw/Cashier/AioCheckOut/V5");
		assertThat(new EcpayProperties(true, URI.create("https://flover.tw"), LOGISTICS, null, null).paymentUrl())
			.hasToString("https://payment.ecpay.com.tw/Cashier/AioCheckOut/V5");
	}

	@Test
	void 物流金鑰或寄件人沒設定就不能建單_toString不印出金鑰和個資() {
		assertThat(LOGISTICS.configured()).isFalse();
		assertThat(new EcpayProperties.Logistics("2000933", "key", "iv", " ", "0912345678").configured()).isFalse();
		var logistics = new EcpayProperties.Logistics("2000933", "secret-key", "secret-iv", "王大明", "0912345678");
		assertThat(logistics.configured()).isTrue();
		assertThat(logistics.toString()).contains("2000933").doesNotContain("secret", "王大明", "0912345678");
	}

	@Test
	void 沒有物流特店編號就啟動失敗() {
		assertThatThrownBy(() -> new EcpayProperties(false, URI.create("https://flover.tw"),
				new EcpayProperties.Logistics(" ", null, null, null, null), null, null))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
