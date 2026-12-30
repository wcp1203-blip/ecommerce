package com.ecommerce.invoice;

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

/**
 * 訂單的電子發票（#75）。對應 invoices 資料表，一張訂單一筆。
 *
 * <p>
 * 建立訂單時就建立（PENDING），存客人選的載具、捐贈碼或統編。付款成功後由張的開立發票（#25）
 * 呼叫綠界，再用 {@link #markIssued} 填上發票號碼。
 */
@Entity
@Table(name = "invoices")
public class Invoice {

	public enum Status {

		/** 還沒開立（訂單還沒付款，或開立中） */
		PENDING,
		/** 已開立 */
		ISSUED,
		/** 已作廢（整筆退貨，#31） */
		VOID

	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "order_id", updatable = false)
	private Long orderId;

	/** 送給綠界的 RelateNumber，用訂單編號 */
	@Column(name = "relate_number", updatable = false)
	private String relateNumber;

	@Column(name = "carrier_type", updatable = false)
	private String carrierType;

	@Column(name = "carrier_num", updatable = false)
	private String carrierNum;

	@Column(updatable = false)
	private boolean donation;

	@Column(name = "love_code", updatable = false)
	private String loveCode;

	@Column(name = "customer_identifier", updatable = false)
	private String customerIdentifier;

	@Enumerated(EnumType.STRING)
	private Status status;

	@Column(name = "invoice_no")
	private String invoiceNo;

	@Column(name = "invoice_date")
	private Instant invoiceDate;

	@Column(name = "random_number")
	private String randomNumber;

	@Column(name = "void_reason")
	private String voidReason;

	@Column(name = "voided_at")
	private Instant voidedAt;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at")
	private Instant updatedAt;

	protected Invoice() {
	}

	Invoice(long orderId, String orderNo, InvoiceRequest request) {
		this.orderId = orderId;
		this.relateNumber = orderNo;
		this.carrierType = request.type().ecpayCarrierType();
		this.carrierNum = request.carrierNum();
		this.donation = request.type() == InvoiceType.DONATION;
		this.loveCode = request.loveCode();
		this.customerIdentifier = request.taxId();
		this.status = Status.PENDING;
	}

	/** 綠界開立成功後呼叫（張，#25） */
	public void markIssued(String invoiceNo, Instant invoiceDate, String randomNumber) {
		if (status != Status.PENDING) {
			throw new IllegalStateException("發票 " + relateNumber + " 是 " + status + "，不能再開立");
		}
		this.invoiceNo = invoiceNo;
		this.invoiceDate = invoiceDate;
		this.randomNumber = randomNumber;
		this.status = Status.ISSUED;
	}

	/** 綠界作廢成功後呼叫（張，#31） */
	public void markVoid(String reason, Instant at) {
		if (status != Status.ISSUED) {
			throw new IllegalStateException("發票 " + relateNumber + " 是 " + status + "，不能作廢");
		}
		this.voidReason = reason;
		this.voidedAt = at;
		this.status = Status.VOID;
	}

	/** 客人選的開法（從存的欄位還原） */
	public InvoiceType getType() {
		if (donation) {
			return InvoiceType.DONATION;
		}
		if (customerIdentifier != null) {
			return InvoiceType.COMPANY;
		}
		if ("2".equals(carrierType)) {
			return InvoiceType.CITIZEN_CERT;
		}
		if ("3".equals(carrierType)) {
			return InvoiceType.MOBILE_BARCODE;
		}
		return InvoiceType.MEMBER_CARRIER;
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

	public String getRelateNumber() {
		return relateNumber;
	}

	/** 綠界的 CarrierType：null、"1"、"2"、"3" */
	public String getCarrierType() {
		return carrierType;
	}

	public String getCarrierNum() {
		return carrierNum;
	}

	public boolean isDonation() {
		return donation;
	}

	public String getLoveCode() {
		return loveCode;
	}

	public String getCustomerIdentifier() {
		return customerIdentifier;
	}

	public Status getStatus() {
		return status;
	}

	public String getInvoiceNo() {
		return invoiceNo;
	}

	public Instant getInvoiceDate() {
		return invoiceDate;
	}

	public String getRandomNumber() {
		return randomNumber;
	}

}
