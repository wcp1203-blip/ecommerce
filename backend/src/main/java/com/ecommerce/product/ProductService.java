package com.ecommerce.product;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;

/** 前台商品的商業邏輯：只給客人看上架中的商品和啟用中的規格。 */
@Service
public class ProductService {

	private final ProductRepository products;

	private final ProductImageRepository images;

	/** 依賴注入：Spring 建立 ProductService 時，自動把兩個 repository 傳進來 */
	ProductService(ProductRepository products, ProductImageRepository images) {
		this.products = products;
		this.images = images;
	}

	/**
	 * 商品列表與搜尋。
	 *
	 * @param q 搜尋關鍵字，比對名稱和描述，不分大小寫；null 或空白 = 不搜尋
	 * @param sort newest、price_asc、price_desc（價格依最低價排序）
	 */
	@Transactional(readOnly = true)
	public Page<ProductSummaryResponse> listActiveProducts(String q, String sort, int page, int size) {
		Page<ProductSummaryRow> rows = products.findActiveSummaries(toLikePattern(q), sort,
				PageRequest.of(page, size));

		// 一次查出這一頁所有商品的封面，避免 N+1
		Map<Long, ProductImage> covers = images.findCovers(rows.map(ProductSummaryRow::id).getContent());

		return rows.map(row -> {
			ProductImage cover = covers.get(row.id());
			return new ProductSummaryResponse(row.id(), row.slug(), row.name(), row.priceMin(), row.priceMax(),
					cover == null ? null : ProductImageResponse.from(cover), row.inStock());
		});
	}

	/**
	 * 依指定順序回傳上架商品的摘要（熱門排行用，#41）。下架、找不到的略過。
	 */
	@Transactional(readOnly = true)
	public List<ProductSummaryResponse> activeSummariesInOrder(List<Long> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		Map<Long, ProductSummaryRow> rows = new HashMap<>();
		products.findActiveSummariesByIds(ids).forEach(row -> rows.put(row.id(), row));
		Map<Long, ProductImage> covers = images.findCovers(rows.keySet());
		return ids.stream().filter(rows::containsKey).map(id -> {
			ProductSummaryRow row = rows.get(id);
			ProductImage cover = covers.get(id);
			return new ProductSummaryResponse(row.id(), row.slug(), row.name(), row.priceMin(), row.priceMax(),
					cover == null ? null : ProductImageResponse.from(cover), row.inStock());
		}).toList();
	}

	/** 商品詳細頁。找不到或沒上架都回 404，不透露「這個商品存在但沒上架」。 */
	@Transactional(readOnly = true)
	public ProductDetailResponse getActiveProduct(String slug) {
		Product product = products.findBySlugAndStatus(slug, ProductStatus.ACTIVE)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "找不到商品 " + slug));

		// getVariants()、getImages() 這時才去資料庫查（lazy loading），所以要在 @Transactional 裡面
		List<ProductVariantResponse> variants = product.getVariants()
			.stream()
			.filter(ProductVariant::isActive)
			.map(ProductVariantResponse::from)
			.toList();
		List<ProductImageResponse> productImages = product.getImages()
			.stream()
			.map(ProductImageResponse::from)
			.toList();

		return new ProductDetailResponse(product.getId(), product.getSlug(), product.getName(),
				product.getDescription(), productImages, variants);
	}

	/**
	 * 把搜尋字轉成 LIKE 用的格式：轉小寫、跳脫 LIKE 的特殊字元（! 是跳脫字元），前後加 %。
	 * 例如「100%」→「%100!%%」，搜尋的是「100%」這幾個字，而不是「100 開頭的任何字」。
	 */
	static String toLikePattern(String q) {
		if (q == null || q.isBlank()) {
			return "%";
		}
		String escaped = q.strip()
			.toLowerCase(Locale.ROOT)
			.replace("!", "!!")
			.replace("%", "!%")
			.replace("_", "!_");
		return "%" + escaped + "%";
	}

}
