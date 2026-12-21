package com.ecommerce.user;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** 會員帳號，對應 users 資料表。 */
@Entity
@Table(name = "users")
public class User {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** 一律存小寫、去掉前後空白（見 {@link #normalizeEmail}），資料表另有 lower(email) 的唯一索引 */
	private String email;

	/** 雜湊後的密碼（例如 {bcrypt}$2a$10$...），絕對不存明碼 */
	@Column(name = "password_hash")
	private String passwordHash;

	private String name;

	private String phone;

	@Enumerated(EnumType.STRING)
	private Role role;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	/** JPA 需要沒有參數的建構子；protected 讓其他程式不要直接 new 空的會員 */
	protected User() {
	}

	/**
	 * 註冊新會員。角色一律是 CUSTOMER：ADMIN 只能由甫在資料庫手動指定，沒有任何 API 能設定角色（#138）。
	 */
	public static User newCustomer(String email, String passwordHash, String name, String phone) {
		User user = new User();
		user.email = normalizeEmail(email);
		user.passwordHash = passwordHash;
		user.name = name;
		user.phone = phone;
		user.role = Role.CUSTOMER;
		return user;
	}

	/** Email 大小寫和前後空白不同視為同一個帳號，存入和查詢前都要經過這裡。 */
	public static String normalizeEmail(String email) {
		return email.strip().toLowerCase(Locale.ROOT);
	}

	/** 時間截到微秒，和 PostgreSQL timestamptz 的精度一致（同 Product）。 */
	@PrePersist
	void onCreate() {
		createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		updatedAt = createdAt;
	}

	@PreUpdate
	void onUpdate() {
		updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	public Long getId() {
		return id;
	}

	public String getEmail() {
		return email;
	}

	public String getPasswordHash() {
		return passwordHash;
	}

	public String getName() {
		return name;
	}

	public String getPhone() {
		return phone;
	}

	public Role getRole() {
		return role;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

}
