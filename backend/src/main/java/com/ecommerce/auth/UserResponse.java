package com.ecommerce.auth;

import java.time.Instant;

import com.ecommerce.user.Role;
import com.ecommerce.user.User;

/** 回給前端的會員資料，對應 openapi.yaml 的 User。不含密碼雜湊。 */
record UserResponse(Long id, String email, String name, String phone, Role role, Instant createdAt) {

	static UserResponse from(User user) {
		return new UserResponse(user.getId(), user.getEmail(), user.getName(), user.getPhone(), user.getRole(),
				user.getCreatedAt());
	}

}
