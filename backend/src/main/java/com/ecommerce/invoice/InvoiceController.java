package com.ecommerce.invoice;

import java.time.Clock;
import java.time.Duration;

import com.ecommerce.auth.AuthenticatedUser;
import com.ecommerce.ecpay.EcpayInvoiceClient;
import com.ecommerce.security.ratelimit.RateLimitProperties;
import com.ecommerce.security.ratelimit.RateLimiter;
import jakarta.validation.Valid;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 結帳時檢查手機條碼、捐贈碼是否真的存在（#147）。
 *
 * <p>
 * 用 POST 而不是 GET：手機條碼是個資，放在網址會留在 log。只給結帳頁提示用，建立訂單時不會再查一次：
 * 綠界掛掉時不能擋住下單。填了不存在的號碼，開立發票（#25）時綠界會拒絕。
 */
@RestController
class InvoiceController {

	private final EcpayInvoiceClient ecpay;

	/** 每次檢查都會打綠界，避免被拿來大量試號碼 */
	private final RateLimiter perUser;

	InvoiceController(EcpayInvoiceClient ecpay, RateLimitProperties limits) {
		this.ecpay = ecpay;
		this.perUser = new RateLimiter("發票資料檢查／帳號", 20, Duration.ofMinutes(10), limits.maxKeys(), Clock.systemUTC());
	}

	/** @param organName 受贈單位名稱，只有捐贈碼存在時才有 */
	record InvoiceCheck(boolean valid, String organName) {
	}

	@PostMapping("/invoices/check")
	InvoiceCheck check(@Valid @RequestBody InvoiceRequest request, @AuthenticationPrincipal AuthenticatedUser user) {
		return switch (request.type()) {
			case MOBILE_BARCODE -> {
				this.perUser.acquire(String.valueOf(user.id()));
				yield new InvoiceCheck(this.ecpay.mobileBarcodeExists(request.carrierNum()), null);
			}
			case DONATION -> {
				this.perUser.acquire(String.valueOf(user.id()));
				var loveCode = this.ecpay.loveCode(request.loveCode());
				yield new InvoiceCheck(loveCode.exists(), loveCode.organName());
			}
			// 綠界沒有可以查的 API，格式（@Valid）對就好
			case MEMBER_CARRIER, CITIZEN_CERT, COMPANY -> new InvoiceCheck(true, null);
		};
	}

}
