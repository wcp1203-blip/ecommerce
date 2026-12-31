package com.ecommerce.invoice;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

/** 發票的資料存取。張的開立、作廢（#25、#31）也用這個 */
public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

	Optional<Invoice> findByOrderId(Long orderId);

}
