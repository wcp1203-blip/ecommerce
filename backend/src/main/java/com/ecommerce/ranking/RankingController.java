package com.ecommerce.ranking;

import java.util.List;

import com.ecommerce.product.ProductSummaryResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /products/ranking：熱門商品（#41）。不用登入（SecurityConfig 開放 GET /products/*）。
 *
 * <p>
 * 和 GET /products/{slug} 的網址長得一樣，Spring 會優先選完全符合的 /products/ranking，
 * 所以商品的 slug 不能叫 ranking（openapi.yaml 有寫）。
 */
@RestController
class RankingController {

	private final SalesRanking ranking;

	RankingController(SalesRanking ranking) {
		this.ranking = ranking;
	}

	@GetMapping("/products/ranking")
	List<ProductSummaryResponse> top(@RequestParam(defaultValue = "10") @Min(1) @Max(20) int limit) {
		return ranking.top(limit);
	}

}
