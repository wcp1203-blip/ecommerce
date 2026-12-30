package com.ecommerce.invoice;

/**
 * 統一編號檢查碼（財政部規則，2023 年起「能被 5 整除」）。
 *
 * <p>
 * 做法：8 個數字分別乘上 1,2,1,2,1,2,4,1，每個乘積的十位數和個位數相加，再全部加總。
 * 總和能被 5 整除就是正確的。特例：第 7 碼是 7 時，4 × 7 = 28 → 2 + 8 = 10，
 * 這一位可以算 1（1+0）也可以算 0，總和任一種能被 5 整除就算正確。
 */
final class TaxIds {

	private static final int[] WEIGHTS = { 1, 2, 1, 2, 1, 2, 4, 1 };

	private TaxIds() {
	}

	static boolean isValid(String taxId) {
		if (taxId == null || !taxId.matches("^\\d{8}$")) {
			return false;
		}
		int sum = 0;
		for (int i = 0; i < 8; i++) {
			int product = (taxId.charAt(i) - '0') * WEIGHTS[i];
			sum += product / 10 + product % 10;
		}
		if (sum % 5 == 0) {
			return true;
		}
		// 上面那一位加了 10；算 0 時是 sum - 10（和 sum 一樣被 5 整除），算 1 時是 sum - 9（等於檢查 sum + 1）
		return taxId.charAt(6) == '7' && (sum + 1) % 5 == 0;
	}

}
