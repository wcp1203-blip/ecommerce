package com.ecommerce.order;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ShipmentRepository extends JpaRepository<Shipment, Long> {

	/** 一張訂單目前只有一筆物流資料（之後有退貨重寄再說） */
	Optional<Shipment> findFirstByOrderIdOrderByIdAsc(Long orderId);

	/** 綠界物流通知用：只查 id，不把物流資料先讀進來（要先鎖訂單） */
	@Query("SELECT s.orderId FROM Shipment s WHERE s.logisticsId = :logisticsId")
	Optional<Long> findOrderIdByLogisticsId(@Param("logisticsId") String logisticsId);

}
