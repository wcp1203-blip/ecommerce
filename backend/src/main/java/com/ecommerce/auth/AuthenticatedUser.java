package com.ecommerce.auth;

import java.io.Serial;
import java.util.Collection;
import java.util.List;

import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import com.ecommerce.user.Role;
import com.ecommerce.user.User;

/**
 * 登入後放在 session 裡的使用者資訊。
 *
 * <p>
 * 只放 id、email、角色：session 之後會存到 Redis（#40），要能序列化，也不該放個資。 密碼雜湊只在登入驗證時用到，驗證完 Spring
 * Security 會呼叫 {@link #eraseCredentials()} 清掉，不會跟著存進 session。
 *
 * <p>
 * Controller 用 {@code @AuthenticationPrincipal AuthenticatedUser me} 取得目前登入的會員。 要查會員的最新資料請用
 * {@link #id()} 去資料庫查，不要相信這裡的角色以外的欄位。
 */
public final class AuthenticatedUser implements UserDetails, CredentialsContainer {

	/** UserDetails 本身就是 Serializable，session 存進 Redis 時會用到 */
	@Serial
	private static final long serialVersionUID = 1L;

	private final long id;

	private final String email;

	private final Role role;

	private String passwordHash;

	private AuthenticatedUser(long id, String email, Role role, String passwordHash) {
		this.id = id;
		this.email = email;
		this.role = role;
		this.passwordHash = passwordHash;
	}

	/** 登入驗證用：帶著密碼雜湊，讓 Spring Security 比對。 */
	static AuthenticatedUser forLogin(User user) {
		return new AuthenticatedUser(user.getId(), user.getEmail(), user.getRole(), user.getPasswordHash());
	}

	/** 已經確認身分（例如剛註冊完）：不需要密碼雜湊。 */
	static AuthenticatedUser of(User user) {
		return new AuthenticatedUser(user.getId(), user.getEmail(), user.getRole(), null);
	}

	public long id() {
		return id;
	}

	public Role role() {
		return role;
	}

	/** 角色轉成 Spring Security 的 ROLE_ 權限，SecurityConfig 的 hasRole("ADMIN") 就是看這個。 */
	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
	}

	@Override
	public String getUsername() {
		return email;
	}

	@Override
	public String getPassword() {
		return passwordHash;
	}

	@Override
	public void eraseCredentials() {
		passwordHash = null;
	}

	@Override
	public String toString() {
		return "AuthenticatedUser[id=" + id + ", role=" + role + "]";
	}

}
