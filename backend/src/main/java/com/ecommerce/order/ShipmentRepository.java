package com.ecommerce.order;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface ShipmentRepository extends JpaRepository<Shipment, Long> {

	/** 一張訂單目前只有一筆物流資料（之後有退貨重寄再說） */
	Optional<Shipment> findFirstByOrderIdOrderByIdAsc(Long orderId);

}
