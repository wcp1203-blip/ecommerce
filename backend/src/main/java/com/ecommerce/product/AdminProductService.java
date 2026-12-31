package com.ecommerce.product;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;

/**
 * 後台商品管理（openapi.yaml 的 Admin Products 標籤）。
 * 權限（只有 ADMIN 能用）由 Spring Security 在進到這裡之前檢查（#14），這裡不處理。
 */
@Service
public class AdminProductService {

	private final ProductRepository products;

	private final ProductVariantRepository variants;

	private final ProductImageRepository images;

	private final AuditLogger audit;

	AdminProductService(ProductRepository products, ProductVariantRepository variants,
			ProductImageRepository images, AuditLogger audit) {
		this.products = products;
		this.variants = variants;
		this.images = images;
		this.audit = audit;
	}

	/** 稽核紀錄裡商品存這些欄位（#136） */
	record ProductSnapshot(String name, String slug, String description, ProductStatus status) {
		static ProductSnapshot of(Product p) {
			return new ProductSnapshot(p.getName(), p.getSlug(), p.getDescription(), p.getStatus());
		}
	}

	/** 稽核紀錄裡規格存這些欄位：價格、庫存被改時查得到是誰改的 */
	record VariantSnapshot(Long productId, String sku, String name, int price, int stock, boolean active) {
		static VariantSnapshot of(ProductVariant v) {
			return new VariantSnapshot(v.getProduct().getId(), v.getSku(), v.getName(), v.getPrice(), v.getStock(),
					v.isActive());
		}
	}

	/** 後台商品列表。status 是 null 時列出全部狀態。 */
	@Transactional(readOnly = true)
	public Page<AdminProductSummaryResponse> listProducts(String q, ProductStatus status, int page, int size) {
		Collection<ProductStatus> statuses = status == null ? EnumSet.allOf(ProductStatus.class) : EnumSet.of(status);
		Page<AdminProductSummaryRow> rows = products.findAdminSummaries(ProductService.toLikePattern(q), statuses,
				PageRequest.of(page, size));

		Map<Long, ProductImage> covers = images.findCovers(rows.map(AdminProductSummaryRow::id).getContent());

		return rows.map(row -> {
			ProductImage cover = covers.get(row.id());
			return new AdminProductSummaryResponse(row.id(), row.slug(), row.name(), row.status(),
					cover == null ? null : cover.getUrl(), Math.toIntExact(row.variantCount()),
					Math.toIntExact(row.totalStock()), row.updatedAt());
		});
	}

	/**
	 * 這些 slug 已經被固定網址用掉（例如 GET /products/ranking 是熱門排行），
	 * 商品如果叫這個名字，商品頁會永遠打不開，所以當成「已被使用」。
	 */
	static final java.util.Set<String> RESERVED_SLUGS = java.util.Set.of("ranking");

	@Transactional(readOnly = true)
	public AdminProductResponse getProduct(long productId) {
		return AdminProductResponse.from(findProduct(productId));
	}

	/** 新增商品，一律是草稿（DRAFT） */
	@Transactional
	public AdminProductResponse createProduct(long actorId, AdminProductCreateRequest request) {
		if (RESERVED_SLUGS.contains(request.slug()) || products.existsBySlug(request.slug())) {
			throw slugTaken(request.slug());
		}
		Product product = new Product(request.name(), request.slug(),
				Objects.requireNonNullElse(request.description(), ""));
		products.save(product);
		flush(products);
		audit.record(actorId, "PRODUCT_CREATED", "PRODUCT", product.getId(), null, ProductSnapshot.of(product));
		return AdminProductResponse.from(product);
	}

	/**
	 * 修改商品，只改有送來的欄位（null = 沒送 = 不改）。
	 *
	 * 注意這裡沒有呼叫 save()：在 @Transactional 裡從資料庫讀出來的物件是「被 JPA 管理的」，
	 * 改了它的欄位，JPA 會在交易結束前自動比對、產生 UPDATE（這叫 dirty checking）。
	 */
	@Transactional
	public AdminProductResponse updateProduct(long actorId, long productId, AdminProductUpdateRequest request) {
		Product product = findProduct(productId);
		ProductSnapshot before = ProductSnapshot.of(product);

		if (request.slug() != null && (RESERVED_SLUGS.contains(request.slug())
				|| products.existsBySlugAndIdNot(request.slug(), productId))) {
			throw slugTaken(request.slug());
		}
		if (request.status() == ProductStatus.ACTIVE
				&& product.getVariants().stream().noneMatch(ProductVariant::isActive)) {
			throw new ApiException(ErrorCode.NO_ACTIVE_VARIANT, "商品至少要有一個啟用中的規格才能上架");
		}

		if (request.name() != null) {
			product.setName(request.name());
		}
		if (request.slug() != null) {
			product.setSlug(request.slug());
		}
		if (request.description() != null) {
			product.setDescription(request.description());
		}
		if (request.status() != null) {
			product.setStatus(request.status());
		}

		// 先把 UPDATE 送出去，updatedAt 才會更新（@PreUpdate），回應裡的時間才是新的
		flush(products);
		ProductSnapshot after = ProductSnapshot.of(product);
		if (!after.equals(before)) {
			audit.record(actorId, "PRODUCT_UPDATED", "PRODUCT", productId, before, after);
		}
		return AdminProductResponse.from(product);
	}

	/** 在商品底下新增規格，預設啟用 */
	@Transactional
	public AdminVariantResponse createVariant(long actorId, long productId, AdminVariantCreateRequest request) {
		Product product = findProduct(productId);
		if (variants.existsBySku(request.sku())) {
			throw skuTaken(request.sku());
		}
		ProductVariant variant = new ProductVariant(product, request.sku(), request.name(), request.price(),
				Objects.requireNonNullElse(request.stock(), 0));
		variants.save(variant);
		flush(variants);
		audit.record(actorId, "VARIANT_CREATED", "VARIANT", variant.getId(), null, VariantSnapshot.of(variant));
		return AdminVariantResponse.from(variant);
	}

	/**
	 * 修改規格，只改有送來的欄位，一定要帶 version（樂觀鎖）。
	 *
	 * 樂觀鎖分兩層：
	 * <ol>
	 * <li>這裡先比對前端帶來的 version 和資料庫的是否相同：不同代表前端看到的是舊資料</li>
	 * <li>比對完到真正 UPDATE 之間，如果剛好有人（或訂單扣庫存）先改了，JPA 的 @Version 會擋下來，
	 * GlobalExceptionHandler 把它轉成同樣的 VERSION_CONFLICT</li>
	 * </ol>
	 */
	@Transactional
	public AdminVariantResponse updateVariant(long actorId, long variantId, AdminVariantUpdateRequest request) {
		ProductVariant variant = variants.findById(variantId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "找不到規格 " + variantId));
		VariantSnapshot before = VariantSnapshot.of(variant);

		if (request.version() != variant.getVersion()) {
			throw new ApiException(ErrorCode.VERSION_CONFLICT, "資料已被其他人修改，請重新整理後再試");
		}
		if (request.sku() != null && !request.sku().equals(variant.getSku()) && variants.existsBySku(request.sku())) {
			throw skuTaken(request.sku());
		}

		if (request.sku() != null) {
			variant.setSku(request.sku());
		}
		if (request.name() != null) {
			variant.setName(request.name());
		}
		if (request.price() != null) {
			variant.setPrice(request.price());
		}
		if (request.stock() != null) {
			variant.setStock(request.stock());
		}
		if (request.active() != null) {
			variant.setActive(request.active());
		}

		// version 是在 UPDATE 送出時才加 1，所以要先 flush，回應裡才是新的 version
		flush(variants);
		VariantSnapshot after = VariantSnapshot.of(variant);
		if (!after.equals(before)) {
			audit.record(actorId, "VARIANT_UPDATED", "VARIANT", variantId, before, after);
		}
		return AdminVariantResponse.from(variant);
	}

	private Product findProduct(long productId) {
		return products.findById(productId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "找不到商品 " + productId));
	}

	/**
	 * 立刻把 INSERT／UPDATE 送到資料庫。
	 *
	 * 前面已經先查過 slug、SKU 有沒有重複，但兩個人「同時」新增同一個 SKU 時，兩邊都會查到「沒重複」。
	 * 這時靠資料表的 UNIQUE 限制擋下後送出的那一個，這裡再把它轉成和先查到時一樣的錯誤，而不是 500。
	 */
	private void flush(JpaRepository<?, ?> repository) {
		try {
			repository.flush();
		}
		catch (DataIntegrityViolationException ex) {
			String constraint = ex.getCause() instanceof ConstraintViolationException cve ? cve.getConstraintName()
					: null;
			if ("products_slug_key".equals(constraint)) {
				throw new ApiException(ErrorCode.SLUG_TAKEN, "這個網址代稱已經有其他商品使用");
			}
			if ("product_variants_sku_key".equals(constraint)) {
				throw new ApiException(ErrorCode.SKU_TAKEN, "這個 SKU 已經有其他規格使用");
			}
			throw ex;
		}
	}

	private static ApiException slugTaken(String slug) {
		return new ApiException(ErrorCode.SLUG_TAKEN, "網址代稱 " + slug + " 已經有其他商品使用");
	}

	private static ApiException skuTaken(String sku) {
		return new ApiException(ErrorCode.SKU_TAKEN, "SKU " + sku + " 已經有其他規格使用");
	}

}
