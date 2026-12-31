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

	@Query("SELECT o.orderNo FROM CustomerOrder o WHERE o.id = :id")
	Optional<String> findOrderNo(@Param("id") long id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT o FROM CustomerOrder o WHERE o.orderNo = :orderNo")
	Optional<Order> lockByOrderNo(@Param("orderNo") String orderNo);

	Optional<Order> findByOrderNo(String orderNo);

	/**
	 * 後台訂單列表（#27）。篩選條件沒給時傳「全部符合」的值（pattern = "%"、全部狀態、很早到很晚的時間），
	 * 避免「參數是 NULL」的寫法在 PostgreSQL 判斷不出型別（同 ProductRepository.findAdminSummaries）。
	 * 搜尋比對訂單編號、收件人姓名、電話、Email。
	 */
	@Query(value = """
			SELECT new com.ecommerce.order.AdminOrderSummaryResponse(
			    o.orderNo, o.status, o.total,
			    (SELECT COALESCE(SUM(i.quantity), 0) FROM OrderItem i WHERE i.order = o),
			    o.createdAt, o.recipientName, s.method, s.status)
			FROM CustomerOrder o JOIN Shipment s ON s.orderId = o.id
			WHERE o.status IN :statuses
			  AND o.createdAt >= :from AND o.createdAt < :to
			  AND (LOWER(o.orderNo) LIKE :pattern ESCAPE '!' OR LOWER(o.recipientName) LIKE :pattern ESCAPE '!'
			       OR o.recipientPhone LIKE :pattern ESCAPE '!' OR LOWER(o.recipientEmail) LIKE :pattern ESCAPE '!')
			ORDER BY o.createdAt DESC, o.id DESC
			""", countQuery = """
			SELECT COUNT(o) FROM CustomerOrder o
			WHERE o.status IN :statuses
			  AND o.createdAt >= :from AND o.createdAt < :to
			  AND (LOWER(o.orderNo) LIKE :pattern ESCAPE '!' OR LOWER(o.recipientName) LIKE :pattern ESCAPE '!'
			       OR o.recipientPhone LIKE :pattern ESCAPE '!' OR LOWER(o.recipientEmail) LIKE :pattern ESCAPE '!')
			""")
	Page<AdminOrderSummaryResponse> findAdminSummaries(@Param("pattern") String pattern,
			@Param("statuses") java.util.Collection<OrderStatus> statuses, @Param("from") Instant from,
			@Param("to") Instant to, Pageable pageable);

	/** 訂單的所有付款嘗試，新的在前（後台訂單詳細用；只讀，付款資料由張的付款模組寫入） */
	@Query("""
			SELECT new com.ecommerce.order.PaymentInfo(
			    p.merchantTradeNo, p.tradeNo, p.paymentType, p.amount, p.status, p.paidAt, p.createdAt)
			FROM Payment p WHERE p.orderId = :orderId
			ORDER BY p.createdAt DESC, p.id DESC
			""")
	List<PaymentInfo> findPayments(@Param("orderId") long orderId);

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
