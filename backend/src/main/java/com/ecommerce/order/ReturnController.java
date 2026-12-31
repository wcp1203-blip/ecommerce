package com.ecommerce.order;

import java.net.URI;
import java.util.List;

import com.ecommerce.auth.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 退貨 API（#28）：前台申請、查詢；後台列表、核准、駁回（/admin/** 限 ADMIN）。
 */
@RestController
class ReturnController {

	private static final String ORDER_NO = "^[A-Za-z0-9]{1,20}$";

	private final ReturnService returnService;

	ReturnController(ReturnService returnService) {
		this.returnService = returnService;
	}

	/** 申請退貨（整筆）。201 Created */
	@PostMapping("/orders/{orderNo}/returns")
	ResponseEntity<ReturnResponse> request(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Pattern(regexp = ORDER_NO) String orderNo, @Valid @RequestBody ReturnInput input) {
		ReturnResponse created = returnService.request(me.id(), orderNo, input.reason());
		return ResponseEntity.created(URI.create("/orders/" + orderNo + "/returns")).body(created);
	}

	/** 這張訂單的退貨申請（包含被駁回的），新的在前 */
	@GetMapping("/orders/{orderNo}/returns")
	List<ReturnResponse> list(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Pattern(regexp = ORDER_NO) String orderNo) {
		return returnService.listForOrder(me.id(), orderNo);
	}

	/** 後台：退貨申請列表，先申請的在前 */
	@GetMapping("/admin/returns")
	PagedModel<ReturnResponse> adminList(@RequestParam(required = false) ReturnStatus status,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return new PagedModel<>(returnService.adminList(status, page, size));
	}

	@PostMapping("/admin/returns/{returnId}/approve")
	ReturnResponse approve(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable @Min(1) long returnId,
			@Valid @RequestBody(required = false) ReviewInput input) {
		return returnService.review(me.id(), returnId, true, input == null ? null : input.note());
	}

	/** 駁回一定要寫原因，客人看得到 */
	@PostMapping("/admin/returns/{returnId}/reject")
	ReturnResponse reject(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable @Min(1) long returnId,
			@Valid @RequestBody RejectInput input) {
		return returnService.review(me.id(), returnId, false, input.note());
	}

	record ReturnInput(@NotBlank @Size(max = 500) String reason) {
	}

	/** 核准：備註可以不填 */
	record ReviewInput(@Size(max = 500) String note) {

		@AssertTrue(message = "請填寫原因")
		boolean isNoteNotBlankWhenPresent() {
			return note == null || !note.isBlank();
		}

	}

	/** 駁回：一定要寫原因 */
	record RejectInput(@NotBlank @Size(max = 500) String note) {
	}

}
