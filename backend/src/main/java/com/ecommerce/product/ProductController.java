package com.ecommerce.product;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 前台商品 API（openapi.yaml 的 Products 標籤）。不需要登入。
 * 參數上的 @Min、@Pattern 等驗證失敗時，GlobalExceptionHandler 會回 400 VALIDATION_FAILED。
 */
@RestController
@RequestMapping("/products")
class ProductController {

	private final ProductService productService;

	ProductController(ProductService productService) {
		this.productService = productService;
	}

	/** GET /products?q=&sort=&page=&size= */
	@GetMapping
	PagedModel<ProductSummaryResponse> listProducts(
			@RequestParam(required = false) @Size(max = 100) String q,
			@RequestParam(defaultValue = "newest") @Pattern(regexp = "newest|price_asc|price_desc") String sort,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
		return new PagedModel<>(productService.listActiveProducts(q, sort, page, size));
	}

	/** GET /products/{slug}，slug 格式同 openapi.yaml 的 Slug */
	@GetMapping("/{slug}")
	ProductDetailResponse getProduct(
			@PathVariable @Size(max = 100) @Pattern(regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$") String slug) {
		return productService.getActiveProduct(slug);
	}

}
