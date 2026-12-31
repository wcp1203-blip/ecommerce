package com.ecommerce.order;

import java.net.URI;

import com.ecommerce.auth.AuthenticatedUser;
import com.ecommerce.security.ClientIpResolver;
import com.ecommerce.security.ratelimit.OrderRateLimits;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 會員的訂單 API（openapi.yaml 的 Orders 標籤，#17、#68）。全部要登入，只能看、改自己的訂單。
 * 付款表單 POST /orders/{orderNo}/payment 在張的 PaymentController。
 */
@RestController
@RequestMapping("/orders")
class OrderController {

	/** 同 openapi.yaml 的 OrderNo */
	private static final String ORDER_NO = "^[A-Za-z0-9]{1,20}$";

	private final OrderService orderService;

	private final OrderRateLimits rateLimits;

	private final ClientIpResolver clientIp;

	OrderController(OrderService orderService, OrderRateLimits rateLimits, ClientIpResolver clientIp) {
		this.orderService = orderService;
		this.rateLimits = rateLimits;
		this.clientIp = clientIp;
	}

	/** 201 Created ＋ Location header（新訂單的網址）。同一個帳號或 IP 下單太多次回 429（#137） */
	@PostMapping
	ResponseEntity<OrderResponse> create(@AuthenticationPrincipal AuthenticatedUser me,
			@Valid @RequestBody CreateOrderRequest request, HttpServletRequest http) {
		rateLimits.createOrder(me.id(), clientIp.resolve(http));
		OrderResponse order = orderService.create(me.id(), request);
		return ResponseEntity.created(URI.create("/orders/" + order.orderNo())).body(order);
	}

	@GetMapping
	PagedModel<OrderSummaryResponse> list(@AuthenticationPrincipal AuthenticatedUser me,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return new PagedModel<>(orderService.list(me.id(), page, size));
	}

	@GetMapping("/{orderNo}")
	OrderResponse get(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable @Pattern(regexp = ORDER_NO) String orderNo) {
		return orderService.get(me.id(), orderNo);
	}

	@PostMapping("/{orderNo}/cancel")
	OrderResponse cancel(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Pattern(regexp = ORDER_NO) String orderNo) {
		return orderService.cancel(me.id(), orderNo);
	}

}
