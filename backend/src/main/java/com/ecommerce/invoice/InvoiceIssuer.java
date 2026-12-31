package com.ecommerce.invoice;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.ecommerce.audit.AuditLogger;
import com.ecommerce.common.error.ApiException;
import com.ecommerce.ecpay.EcpayInvoiceClient;
import com.ecommerce.ecpay.EcpayInvoiceClient.IssueRequest;
import com.ecommerce.ecpay.EcpayInvoiceClient.IssuedInvoice;
import com.ecommerce.ecpay.EcpayInvoiceClient.Item;
import com.ecommerce.ecpay.EcpayProperties;
import com.ecommerce.ecpay.EcpayRejectedException;
import com.ecommerce.order.Order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 幫已付款的訂單開立電子發票（#25）。由 {@link InvoiceIssueJob} 定時呼叫。
 *
 * <p>
 * 不在收到付款通知時直接開：綠界慢或掛掉時，付款通知不能跟著逾時。改成每次從資料庫找「已付款、還沒開」的，
 * 所以失敗、後端重開都會自動補開。
 *
 * <p>
 * <b>不會重複開</b>：綠界用 RelateNumber（訂單編號）擋重複。開立逾時、不知道有沒有成功時，下次重送綠界會回
 * 「自訂編號重覆」，這時改用查詢拿回已經開好的那一張。
 */
@Service
public class InvoiceIssuer {

	private static final Logger log = LoggerFactory.getLogger(InvoiceIssuer.class);

	/** 一次最多開幾張，剩下的下次再開 */
	private static final int BATCH_SIZE = 20;

	private static final Duration FIRST_RETRY = Duration.ofMinutes(5);

	private static final Duration MAX_RETRY = Duration.ofHours(6);

	/** 測試環境是綠界公開的共用帳號，誰都查得到，不能送客人真正的 Email（綠界文件也要求） */
	private static final String STAGE_EMAIL = "test@example.com";

	private final InvoiceRepository invoices;

	private final EcpayInvoiceClient ecpay;

	private final boolean production;

	private final AuditLogger audit;

	private final TransactionTemplate transaction;

	private final Clock clock = Clock.systemUTC();

	/** 被綠界拒絕的發票下次什麼時候再試。只放記憶體：後端重開就馬上再試一次，沒有壞處 */
	private final Map<Long, Retry> retries = new ConcurrentHashMap<>();

	InvoiceIssuer(InvoiceRepository invoices, EcpayInvoiceClient ecpay, EcpayProperties properties, AuditLogger audit,
			TransactionTemplate transaction) {
		this.invoices = invoices;
		this.ecpay = ecpay;
		this.production = properties.production();
		this.audit = audit;
		this.transaction = transaction;
	}

	private record Retry(int failures, Instant next) {
	}

	/** 開立所有該開的發票，回傳這次開了幾張。沒設定綠界發票金鑰時什麼都不做 */
	public int issueDue() {
		if (!this.ecpay.configured()) {
			return 0;
		}
		Instant now = this.clock.instant();
		List<Long> due = this.invoices.findIdsToIssue().stream().filter(id -> {
			Retry retry = this.retries.get(id);
			return retry == null || !now.isBefore(retry.next());
		}).limit(BATCH_SIZE).toList();
		int issued = 0;
		for (Long id : due) {
			try {
				if (issue(id)) {
					issued++;
				}
				this.retries.remove(id);
			}
			catch (EcpayRejectedException ex) {
				retryLater(id, "綠界拒絕：RtnCode=" + ex.getRtnCode() + " " + ex.getRtnMsg(), null);
			}
			catch (ApiException ex) {
				// 連不上綠界或金鑰不對：其他張也會失敗，這次先停，下次排程再試（原因 EcpayInvoiceClient 已經寫進 log）
				log.warn("綠界發票服務無法使用，這次先不開，還有 {} 張待開", due.size() - issued);
				break;
			}
			catch (RuntimeException ex) {
				retryLater(id, "程式錯誤", ex);
			}
		}
		return issued;
	}

	private void retryLater(Long id, String reason, RuntimeException ex) {
		int failures = this.retries.containsKey(id) ? this.retries.get(id).failures() + 1 : 1;
		Duration wait = FIRST_RETRY.multipliedBy(1L << Math.min(failures - 1, 10));
		wait = wait.compareTo(MAX_RETRY) > 0 ? MAX_RETRY : wait;
		this.retries.put(id, new Retry(failures, this.clock.instant().plus(wait)));
		log.error("開立發票失敗，invoiceId={}，第 {} 次，{} 後再試。{}", id, failures, wait, reason, ex);
	}

	/** 呼叫綠界時不開資料庫交易，避免綠界慢的時候佔住連線 */
	private boolean issue(Long id) {
		IssueRequest request = this.transaction.execute(status -> this.invoices.findById(id)
			.filter(invoice -> invoice.getStatus() == Invoice.Status.PENDING)
			.map(invoice -> toRequest(invoice, this.invoices.findOrderToInvoice(invoice.getOrderId()).orElse(null)))
			.orElse(null));
		if (request == null) {
			return false; // 這中間已經開好，或訂單退款了
		}
		IssuedInvoice result;
		try {
			result = this.ecpay.issue(request);
		}
		catch (EcpayRejectedException ex) {
			if (ex.getRtnCode() != EcpayInvoiceClient.DUPLICATE_RELATE_NUMBER) {
				throw ex;
			}
			result = findIssued(request);
		}
		return save(id, result);
	}

	/** 上次其實開成功了，只是沒收到回應：把那一張查回來 */
	private IssuedInvoice findIssued(IssueRequest request) {
		var found = this.ecpay.findByRelateNumber(request.relateNumber());
		if (found.salesAmount() != request.salesAmount() || !found.valid()) {
			// 不是我們要的那張，不能亂認，要人工到綠界後台看
			throw new IllegalStateException("綠界已有 RelateNumber=" + request.relateNumber() + " 的發票，但金額不同或已作廢");
		}
		return found.invoice();
	}

	private boolean save(Long id, IssuedInvoice result) {
		return Boolean.TRUE.equals(this.transaction.execute(status -> {
			Invoice invoice = this.invoices.findAndLockById(id).orElseThrow();
			if (invoice.getStatus() != Invoice.Status.PENDING) {
				return false;
			}
			invoice.markIssued(result.invoiceNo(), result.invoiceDate(), result.randomNumber());
			this.audit.record(AuditLogger.SYSTEM, "INVOICE_ISSUED", "INVOICE", id,
					Map.of("status", Invoice.Status.PENDING), Map.of("status", Invoice.Status.ISSUED, "orderNo",
							invoice.getRelateNumber(), "invoiceNo", result.invoiceNo()));
			return true;
		}));
	}

	private IssueRequest toRequest(Invoice invoice, Order order) {
		if (order == null) {
			return null;
		}
		List<Item> items = new ArrayList<>();
		order.getItems()
			.forEach(item -> items.add(new Item(item.getProductName() + " " + item.getVariantName(), item.getQuantity(),
					"件", item.getUnitPrice())));
		if (order.getShippingFee() > 0) {
			items.add(new Item("運費", 1, "式", order.getShippingFee()));
		}
		// 載具類別用 getType() 算，不直接用 carrier_type 欄位：#147 之前建立的統編發票那一欄是空的，綠界會拒絕
		return new IssueRequest(invoice.getRelateNumber(), this.production ? order.getRecipientEmail() : STAGE_EMAIL,
				invoice.getCustomerIdentifier(), invoice.getLoveCode(), invoice.getType().ecpayCarrierType(),
				invoice.getCarrierNum(), order.getTotal(), items);
	}

}
