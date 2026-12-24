package com.ecommerce.auth;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;
import com.ecommerce.user.User;
import com.ecommerce.user.UserRepository;

/** 註冊與查詢目前會員。登入、登出的 session 處理在 {@link AuthController}。 */
@Service
class AuthService {

	private final UserRepository users;

	private final PasswordEncoder passwordEncoder;

	AuthService(UserRepository users, PasswordEncoder passwordEncoder) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
	}

	/**
	 * 建立新會員，角色一律是 CUSTOMER（#138）。
	 *
	 * <p>
	 * 先查 Email 有沒有被用過；兩個人同時用同一個 Email 註冊時，資料表的唯一索引會擋下第二個，一樣回 EMAIL_TAKEN。
	 */
	@Transactional
	User register(RegisterRequest request) {
		String email = User.normalizeEmail(request.email());
		if (users.existsByEmail(email)) {
			throw emailTaken();
		}
		// 前後空白已在 RegisterRequest 去掉
		User user = User.newCustomer(email, passwordEncoder.encode(request.password()), request.name(),
				request.phone());
		try {
			return users.saveAndFlush(user);
		}
		catch (DataIntegrityViolationException ex) {
			throw emailTaken();
		}
	}

	/** 目前登入的會員。帳號已被刪除時視同沒登入。 */
	@Transactional(readOnly = true)
	User current(long userId) {
		return users.findById(userId)
			.orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "請重新登入"));
	}

	private static ApiException emailTaken() {
		return new ApiException(ErrorCode.EMAIL_TAKEN, "這個 Email 已經註冊過");
	}

}
