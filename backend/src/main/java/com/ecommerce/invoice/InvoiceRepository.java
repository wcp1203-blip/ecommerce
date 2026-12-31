package com.ecommerce.invoice;

import java.util.List;
import java.util.Optional;

import com.ecommerce.order.Order;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** 發票的資料存取。張的開立、作廢（#25、#31）也用這個 */
public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

	Optional<Invoice> findByOrderId(Long orderId);

	/** 要開立的發票：還沒開，而且訂單已付款（退款的不開）。先付款的先開 */
	@Query("""
			SELECT i.id FROM Invoice i JOIN CustomerOrder o ON o.id = i.orderId
			WHERE i.status = PENDING AND o.status IN (PAID, SHIPPED, COMPLETED)
			ORDER BY o.paidAt, i.id
			""")
	List<Long> findIdsToIssue();

	/** 開發票要的訂單內容（只讀）；訂單已經不是付款狀態時是 empty */
	@Query("""
			SELECT o FROM CustomerOrder o LEFT JOIN FETCH o.items
			WHERE o.id = :orderId AND o.status IN (PAID, SHIPPED, COMPLETED)
			""")
	Optional<Order> findOrderToInvoice(Long orderId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT i FROM Invoice i WHERE i.id = :id")
	Optional<Invoice> findAndLockById(Long id);

}
