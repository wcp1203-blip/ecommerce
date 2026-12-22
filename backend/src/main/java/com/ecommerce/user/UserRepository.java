package com.ecommerce.user;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 會員的資料存取。 */
public interface UserRepository extends JpaRepository<User, Long> {

	/**
	 * 用 Email 找會員，不分大小寫。
	 *
	 * <p>
	 * 寫成 lower(email) 才用得到資料表的唯一索引 users_email_key（建在 lower(email) 上）。 Spring Data 的
	 * findByEmailIgnoreCase 會產生 upper(email)，用不到索引。
	 */
	@Query("select u from User u where lower(u.email) = lower(:email)")
	Optional<User> findByEmail(@Param("email") String email);

	@Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
	boolean existsByEmail(@Param("email") String email);

}
