package com.ecommerce.payment;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 一次付款嘗試（{@code payments} 資料表）。每次按「付款」產生一筆，有自己的 MerchantTradeNo（#148）。
 */
@Entity
@Table(name = "payments")
public class Payment {

	public enum Status {

		PENDING, PAID, FAILED, REFUNDED

	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "order_id", nullable = false, updatable = false)
	private long orderId;

	@Column(nullable = false, updatable = false)
	private String provider;

	@Column(name = "merchant_trade_no", nullable = false, updatable = false)
	private String merchantTradeNo;

	@Column(name = "trade_no")
	private String tradeNo;

	@Column(name = "payment_type")
	private String paymentType;

	@Column(nullable = false, updatable = false)
	private int amount;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status;

	@Column(name = "paid_at")
	private Instant paidAt;

	/** 綠界通知原文，查帳用 */
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "raw_notification", columnDefinition = "jsonb")
	private Map<String, String> rawNotification;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	protected Payment() {
	}

	static Payment pending(long orderId, String merchantTradeNo, int amount) {
		Payment payment = new Payment();
		payment.orderId = orderId;
		payment.provider = "ECPAY";
		payment.merchantTradeNo = merchantTradeNo;
		payment.amount = amount;
		payment.status = Status.PENDING;
		return payment;
	}

	void markPaid(String tradeNo, String paymentType, Instant paidAt, Map<String, String> raw) {
		this.status = Status.PAID;
		this.tradeNo = tradeNo;
		this.paymentType = paymentType;
		this.paidAt = paidAt;
		this.rawNotification = new LinkedHashMap<>(raw);
	}

	void markFailed(String paymentType, Map<String, String> raw) {
		this.status = Status.FAILED;
		this.paymentType = paymentType;
		this.rawNotification = new LinkedHashMap<>(raw);
	}

	/** 只存通知原文、不改狀態（模擬付款、金額不符時留證據） */
	void recordNotification(Map<String, String> raw) {
		this.rawNotification = new LinkedHashMap<>(raw);
	}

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

	public long getOrderId() {
		return orderId;
	}

	public String getMerchantTradeNo() {
		return merchantTradeNo;
	}

	public String getTradeNo() {
		return tradeNo;
	}

	public String getPaymentType() {
		return paymentType;
	}

	public int getAmount() {
		return amount;
	}

	public Status getStatus() {
		return status;
	}

	public Instant getPaidAt() {
		return paidAt;
	}

	public Map<String, String> getRawNotification() {
		return rawNotification;
	}

}
