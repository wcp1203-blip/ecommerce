package com.ecommerce.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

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

/** 退貨申請（#28），目前只能整筆退貨。對應 return_requests 資料表 */
@Entity
@Table(name = "return_requests")
public class ReturnRequest {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "order_id", updatable = false)
	private Long orderId;

	@Column(name = "user_id", updatable = false)
	private Long userId;

	@Column(updatable = false)
	private String reason;

	@Enumerated(EnumType.STRING)
	private ReturnStatus status;

	@Column(name = "reviewer_id")
	private Long reviewerId;

	@Column(name = "review_note")
	private String reviewNote;

	@Column(name = "reviewed_at")
	private Instant reviewedAt;

	@Column(name = "refunded_at")
	private Instant refundedAt;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	protected ReturnRequest() {
	}

	ReturnRequest(long orderId, long userId, String reason) {
		this.orderId = orderId;
		this.userId = userId;
		this.reason = reason;
		this.status = ReturnStatus.REQUESTED;
	}

	void review(long reviewerId, boolean approve, String note, Instant at) {
		this.status = approve ? ReturnStatus.APPROVED : ReturnStatus.REJECTED;
		this.reviewerId = reviewerId;
		this.reviewNote = note;
		this.reviewedAt = at;
	}

	void markRefunded(Instant at) {
		this.status = ReturnStatus.REFUNDED;
		this.refundedAt = at;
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

	public Long getOrderId() {
		return orderId;
	}

	public Long getUserId() {
		return userId;
	}

	public String getReason() {
		return reason;
	}

	public ReturnStatus getStatus() {
		return status;
	}

	public Long getReviewerId() {
		return reviewerId;
	}

	public String getReviewNote() {
		return reviewNote;
	}

	public Instant getReviewedAt() {
		return reviewedAt;
	}

	public Instant getRefundedAt() {
		return refundedAt;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
