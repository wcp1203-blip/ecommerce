package com.ecommerce.invoice;

/** 測試用：TaxIds 是 package-private，讓其他 package 的測試也能呼叫 */
public final class TaxIdsAccessor {

	private TaxIdsAccessor() {
	}

	public static boolean isValid(String taxId) {
		return TaxIds.isValid(taxId);
	}

}
