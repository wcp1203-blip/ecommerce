package com.ecommerce.order;

import com.ecommerce.invoice.InvoiceRequest;
import com.ecommerce.logistics.ShippingMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * POST /orders 的 body（openapi.yaml 的 CreateOrderRequest）。品項和價格不從前端拿，一律用購物車和資料庫的價格。
 *
 * @param expectedTotal 結帳頁顯示給客人的總額，可以不帶。有帶而且和後端算的不同就回 409 TOTAL_CHANGED
 * @param invoice 發票選項（#147），不帶 = 綠界會員載具
 */
record CreateOrderRequest(@Valid @NotNull Recipient recipient, @Valid @NotNull Shipping shipping,
		@Min(0) Integer expectedTotal, @Valid InvoiceRequest invoice) {

	/** 沒帶發票選項時用預設（綠界會員載具） */
	InvoiceRequest invoiceOrDefault() {
		return invoice == null ? InvoiceRequest.DEFAULT : invoice;
	}

	/**
	 * 收件人。規則照綠界超商物流（#146），不符合的話付款後才會建物流單失敗，所以下單時就擋：
	 * <ul>
	 * <li>姓名：中文 2–5 字，或英文 4–10 字（字母，中間可以有空格），不能有數字、符號、emoji。
	 * 取貨時超商會核對證件姓名</li>
	 * <li>手機：09 開頭 10 碼</li>
	 * </ul>
	 * {@code \p{IsHan}} 是「漢字」，{@code (?=.{4,10}$)} 是「先確認總長度 4–10」再比對英文字母。
	 */
	record Recipient(
			@NotNull @Pattern(regexp = "^(?:\\p{IsHan}{2,5}|(?=.{4,10}$)[A-Za-z]+(?: [A-Za-z]+)*)$",
					message = "請填證件上的姓名：中文 2–5 字或英文 4–10 字，不能有數字或符號") String name,
			@NotNull @Pattern(regexp = "^09\\d{8}$", message = "請填 09 開頭的 10 碼手機號碼") String phone,
			@NotBlank @Email @Size(max = 254) String email) {
	}

	/** 運送方式和取貨門市。method 只接受 openapi.yaml 列的三家超商，其他值（例如 CVS_OK）回 400 */
	record Shipping(@NotNull ShippingMethod method, @Valid @NotNull Store store) {
	}

	/**
	 * 從綠界電子地圖帶回來的門市。綠界不保證一定回傳名稱、地址（#144），所以只有 id 必填；
	 * 沒帶、null、空白都當作「沒有」，存成 NULL。
	 */
	record Store(@NotBlank @Size(max = 20) String id, @Size(max = 100) String name, @Size(max = 200) String address) {

		/**
		 * compact constructor：record 建立時先執行這裡，可以整理欄位的值。
		 * 前端沒有名稱時會送空字串 ""，在這裡統一換成 null。
		 */
		Store {
			name = blankToNull(name);
			address = blankToNull(address);
		}

		private static String blankToNull(String value) {
			return value == null || value.isBlank() ? null : value.strip();
		}

	}

}
