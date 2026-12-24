package com.ecommerce.product;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 給訂單模組用的庫存操作（#20、#21）。訂單模組不直接改 product_variants，統一從這裡。
 *
 * <p>
 * {@code Propagation.MANDATORY}：一定要在呼叫端的 transaction 裡執行，沒有就直接報錯。
 * 扣庫存必須和建立訂單一起成功或一起失敗，不能單獨執行。
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ProductStock {

	private final ProductVariantRepository variants;

	ProductStock(ProductVariantRepository variants) {
		this.variants = variants;
	}

	/** 扣庫存，成功回 true；庫存不夠或規格停用回 false（什麼都沒改） */
	public boolean decrease(long variantId, int quantity) {
		return variants.decreaseStock(variantId, quantity, now()) == 1;
	}

	/** 回補庫存。規格已經被刪掉（order_items.variant_id 變成 NULL）時不用呼叫 */
	public void increase(long variantId, int quantity) {
		variants.increaseStock(variantId, quantity, now());
	}

	/** 目前庫存，扣庫存失敗時告訴前端還剩幾件。規格停用或找不到回 0 */
	public int available(long variantId) {
		return variants.findById(variantId).filter(ProductVariant::isActive).map(ProductVariant::getStock).orElse(0);
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

}
