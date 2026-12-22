package com.ecommerce.auth;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecommerce.user.UserRepository;

/**
 * 登入時讓 Spring Security 用 Email 找會員。
 *
 * <p>
 * 找不到時丟 UsernameNotFoundException，Spring Security 會把它當成「帳號或密碼錯誤」，
 * 並且照樣跑一次密碼雜湊比對，讓「帳號不存在」和「密碼錯誤」花的時間差不多，無法用回應時間探測哪些 Email 有註冊。
 */
@Service
class AccountUserDetailsService implements UserDetailsService {

	private final UserRepository users;

	AccountUserDetailsService(UserRepository users) {
		this.users = users;
	}

	@Override
	@Transactional(readOnly = true)
	public UserDetails loadUserByUsername(String email) {
		return users.findByEmail(email.strip())
			.map(AuthenticatedUser::forLogin)
			.orElseThrow(() -> new UsernameNotFoundException("帳號或密碼錯誤"));
	}

}
