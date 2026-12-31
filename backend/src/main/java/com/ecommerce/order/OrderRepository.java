package com.ecommerce.order;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface OrderRepository extends JpaRepository<Order, Long> {

	/** 只找這個會員自己的訂單。別人的訂單和不存在一樣回 empty（API 回 404） */
	Optional<Order> findByOrderNoAndUserId(String orderNo, Long userId);

	/** 同上，但鎖住這張訂單到 transaction 結束（取消時用，避免同時被付款） */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT o FROM CustomerOrder o WHERE o.orderNo = :orderNo AND o.userId = :userId")
	Optional<Order> lockByOrderNoAndUserId(@Param("orderNo") String orderNo, @Param("userId") Long userId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT o FROM CustomerOrder o WHERE o.id = :id")
	Optional<Order> lockById(@Param("id") Long id);

	/**
	 * 我的訂單列表，新的在前。itemCount 用子查詢加總每張訂單的件數，一次查完，
	 * 不用每張訂單再查一次品項（避免 N+1 查詢）。
	 */
	@Query(value = """
			SELECT new com.ecommerce.order.OrderSummaryResponse(
			    o.orderNo, o.status, o.total,
			    (SELECT COALESCE(SUM(i.quantity), 0) FROM OrderItem i WHERE i.order = o),
			    o.createdAt)
			FROM CustomerOrder o
			WHERE o.userId = :userId
			ORDER BY o.createdAt DESC, o.id DESC
			""", countQuery = "SELECT COUNT(o) FROM CustomerOrder o WHERE o.userId = :userId")
	Page<OrderSummaryResponse> findSummaries(@Param("userId") Long userId, Pageable pageable);

	/**
	 * 標記已付款（#69）：只有還是 PENDING_PAYMENT 才改。回傳 1 = 改了，0 = 狀態不對。
	 * 和取消一樣用「條件寫在 WHERE 裡」：同時有付款通知和逾時取消時，只會有一個成功。
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			UPDATE CustomerOrder o
			SET o.status = com.ecommerce.order.OrderStatus.PAID, o.paidAt = :paidAt, o.updatedAt = :now
			WHERE o.id = :id AND o.status = com.ecommerce.order.OrderStatus.PENDING_PAYMENT
			""")
	int markPaid(@Param("id") long id, @Param("paidAt") Instant paidAt, @Param("now") Instant now);

	/** 這個會員有幾筆待付款訂單（包含已逾時、還在寬限時間內的：它們還占著庫存） */
	long countByUserIdAndStatus(Long userId, OrderStatus status);

	@Query("SELECT o.status FROM CustomerOrder o WHERE o.id = :id")
	Optional<OrderStatus> findStatus(@Param("id") long id);

	/** 逾時未付款的訂單 id，最早到期的在前。一次最多 pageable 指定的筆數 */
	@Query("""
			SELECT o.id FROM CustomerOrder o
			WHERE o.status = com.ecommerce.order.OrderStatus.PENDING_PAYMENT AND o.expiresAt < :before
			ORDER BY o.expiresAt
			""")
	List<Long> findOverdueIds(@Param("before") Instant before, Pageable pageable);

}
