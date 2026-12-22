package com.ecommerce.user;

/** 會員角色，對應 users.role 的 CHECK 限制和 openapi.yaml 的 User.role。 */
public enum Role {

	CUSTOMER,

	/** 可以使用 /admin/** 的後台 API（#14）。只能在資料庫手動指定（#138）。 */
	ADMIN

}
