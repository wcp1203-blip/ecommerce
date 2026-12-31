package com.ecommerce.product;

import java.net.URI;

import com.ecommerce.auth.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 後台商品管理 API（openapi.yaml 的 Admin Products 標籤，圖片相關的在 #12）。
 *
 * <p>
 * 只有 ADMIN 能呼叫：由 SecurityConfig 的 {@code /admin/**} 規則在進到這裡之前檢查（#14）。
 * 修改都會寫稽核紀錄（#136），所以要知道是誰：{@code @AuthenticationPrincipal}。
 */
@RestController
@RequestMapping("/admin")
class AdminProductController {

	private final AdminProductService adminProductService;

	AdminProductController(AdminProductService adminProductService) {
		this.adminProductService = adminProductService;
	}

	/** GET /admin/products?q=&status=&page=&size= */
	@GetMapping("/products")
	PagedModel<AdminProductSummaryResponse> listProducts(
			@RequestParam(required = false) @Size(max = 100) String q,
			@RequestParam(required = false) ProductStatus status,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return new PagedModel<>(adminProductService.listProducts(q, status, page, size));
	}

	/**
	 * POST /admin/products。@Valid：檢查請求內容上的 @NotNull、@Size 等標註。
	 * 回 201 Created，並在 Location header 告訴前端新商品的網址。
	 */
	@PostMapping("/products")
	ResponseEntity<AdminProductResponse> createProduct(@AuthenticationPrincipal AuthenticatedUser me,
			@Valid @RequestBody AdminProductCreateRequest request) {
		AdminProductResponse created = adminProductService.createProduct(me.id(), request);
		return ResponseEntity.created(URI.create("/admin/products/" + created.id())).body(created);
	}

	@GetMapping("/products/{productId}")
	AdminProductResponse getProduct(@PathVariable @Min(1) long productId) {
		return adminProductService.getProduct(productId);
	}

	/** PATCH：只改有送來的欄位 */
	@PatchMapping("/products/{productId}")
	AdminProductResponse updateProduct(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Min(1) long productId, @Valid @RequestBody AdminProductUpdateRequest request) {
		return adminProductService.updateProduct(me.id(), productId, request);
	}

	@PostMapping("/products/{productId}/variants")
	ResponseEntity<AdminVariantResponse> createVariant(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Min(1) long productId, @Valid @RequestBody AdminVariantCreateRequest request) {
		// openapi.yaml 沒有「讀取單一規格」的 API，沒有網址可以放 Location，只回 201
		return ResponseEntity.status(HttpStatus.CREATED).body(adminProductService.createVariant(me.id(), productId, request));
	}

	@PatchMapping("/variants/{variantId}")
	AdminVariantResponse updateVariant(@AuthenticationPrincipal AuthenticatedUser me,
			@PathVariable @Min(1) long variantId, @Valid @RequestBody AdminVariantUpdateRequest request) {
		return adminProductService.updateVariant(me.id(), variantId, request);
	}

}
