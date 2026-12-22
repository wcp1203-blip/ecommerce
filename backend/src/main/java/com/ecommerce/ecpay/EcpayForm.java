package com.ecommerce.ecpay;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 要讓瀏覽器自動送出到綠界的表單（openapi.yaml 的 EcpayForm）。前端每個 field 建一個 hidden input，POST 到 action。
 *
 * @param action 綠界網址
 * @param fields 表單欄位，照放進去的順序輸出
 */
public record EcpayForm(URI action, Map<String, String> fields) {

	public EcpayForm {
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

}
