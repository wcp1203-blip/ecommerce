package com.ecommerce.product;

/** 商品狀態，對應 products.status 的 CHECK 限制。前台只顯示 ACTIVE。 */
public enum ProductStatus {

	/** 草稿：還在編輯，前台看不到 */
	DRAFT,

	/** 上架中 */
	ACTIVE,

	/** 已下架：保留資料給舊訂單參照，前台看不到 */
	ARCHIVED

}
