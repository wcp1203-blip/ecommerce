package com.ecommerce.payment;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

import com.ecommerce.auth.AuthenticatedUser;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.ecpay.EcpayForm;
import com.ecommerce.payment.PaymentService.NotifyReply;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 綠界付款（#18）。
 */
@RestController
class PaymentController {

	/** openapi.yaml 的 OrderNo */
	private static final Pattern ORDER_NO = Pattern.compile("^[A-Za-z0-9]{1,20}$");

	private static final MediaType TEXT_PLAIN_UTF8 = new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);

	private final PaymentService payments;

	PaymentController(PaymentService payments) {
		this.payments = payments;
	}

	/** 取得綠界付款表單：要登入，只能付自己的訂單 */
	@PostMapping("/orders/{orderNo}/payment")
	EcpayForm createPaymentForm(@PathVariable String orderNo, @AuthenticationPrincipal AuthenticatedUser user) {
		if (!ORDER_NO.matcher(orderNo).matches()) {
			throw new ApiException(ErrorCode.NOT_FOUND, "找不到訂單");
		}
		return this.payments.createPaymentForm(orderNo, user.id());
	}

	/**
	 * 綠界付款結果通知（ReturnURL，server-to-server）。不用登入、不檢查 CSRF（SecurityConfig 的 /ecpay/**），
	 * 真偽靠 CheckMacValue。回覆一定是純文字，不能有 HTML 或換行。
	 */
	@PostMapping(path = "/ecpay/payment/notify", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
	ResponseEntity<String> notify(@RequestParam Map<String, String> params) {
		NotifyReply reply = this.payments.handleNotification(params);
		return ResponseEntity.status(reply.status()).contentType(TEXT_PLAIN_UTF8).body(reply.body());
	}

}
