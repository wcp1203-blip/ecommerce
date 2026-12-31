package com.ecommerce.order;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ReturnRequestRepository extends JpaRepository<ReturnRequest, Long> {

	List<ReturnRequest> findByOrderIdOrderByIdDesc(Long orderId);

	/** 這張訂單有沒有進行中或已完成的退貨（被駁回的不算） */
	boolean existsByOrderIdAndStatusIn(Long orderId, Collection<ReturnStatus> statuses);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT r FROM ReturnRequest r WHERE r.id = :id")
	Optional<ReturnRequest> lockById(@Param("id") Long id);

	/** 後台列表：舊的在前（先申請的先處理） */
	Page<ReturnRequest> findByStatusInOrderByCreatedAtAscIdAsc(Collection<ReturnStatus> statuses, Pageable pageable);

}
