package com.ecommerce.order;

import java.time.Instant;

import com.ecommerce.auth.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.data.web.PagedModel;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 後台訂單 API（openapi.yaml 的 Admin Orders，#27）。限 ADMIN（SecurityConfig 的 /admin/**）。
 * 建立綠界物流單 POST /admin/orders/{orderNo}/shipment 在 {@link ShipmentController}（#76，張）。
 */
@RestController
@RequestMapping("/admin/orders")
class AdminOrderController {

	private static final String ORDER_NO = "^[A-Za-z0-9]{1,20}$";

	private final AdminOrderService adminOrderService;

	AdminOrderController(AdminOrderService adminOrderService) {
		this.adminOrderService = adminOrderService;
	}

	/** GET /admin/orders?q=&status=&from=&to=&page=&size= */
	@GetMapping
	PagedModel<AdminOrderSummaryResponse> list(@RequestParam(required = false) @Size(max = 100) String q,
			@RequestParam(required = false) OrderStatus status, @RequestParam(required = false) Instant from,
			@RequestParam(required = false) Instant to, @RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return new PagedModel<>(adminOrderService.list(q, status, from, to, page, size));
	}

	@GetMapping("/{orderNo}")
	AdminOrderResponse get(@PathVariable @Pattern(regexp = ORDER_NO) String orderNo) {
		return adminOrderService.get(orderNo);
	}

	@PostMapping("/{orderNo}/status")
	AdminOrderResponse changeStatus(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Pattern(regexp = ORDER_NO) String orderNo, @Valid @RequestBody StatusChange request) {
		return adminOrderService.changeStatus(me.id(), orderNo, request.status());
	}

	/** 只能改成 SHIPPED、COMPLETED、CANCELLED（openapi.yaml 的 enum），其他值回 400 */
	record StatusChange(@NotNull OrderStatus status) {

		@AssertTrue(message = "只能改成 SHIPPED、COMPLETED 或 CANCELLED")
		boolean isAllowedTarget() {
			return status == null || status == OrderStatus.SHIPPED || status == OrderStatus.COMPLETED
					|| status == OrderStatus.CANCELLED;
		}

	}

}
