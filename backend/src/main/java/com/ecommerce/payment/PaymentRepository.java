package com.ecommerce.payment;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface PaymentRepository extends JpaRepository<Payment, Long> {

	/**
	 * 處理付款通知時用：鎖住這筆付款（SELECT … FOR UPDATE）。
	 * 綠界同時重送兩次時，第二個會等第一個處理完，看到已經是 PAID 就不會再處理一次。
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<Payment> findByMerchantTradeNo(String merchantTradeNo);

}
