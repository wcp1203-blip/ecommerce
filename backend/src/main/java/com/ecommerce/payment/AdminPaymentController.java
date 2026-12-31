package com.ecommerce.payment;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 後台付款（/admin/** 限 ADMIN，SecurityConfig）。 */
@RestController
class AdminPaymentController {

	private final PaymentRepository payments;

	AdminPaymentController(PaymentRepository payments) {
		this.payments = payments;
	}

	/** 收了錢但訂單不成立、需要退款的付款（#22），先收到的在前 */
	@GetMapping("/admin/payments/needing-refund")
	PagedModel<PaymentNeedingRefund> needingRefund(@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return new PagedModel<>(this.payments.findNeedingRefund(PageRequest.of(page, size)));
	}

}
