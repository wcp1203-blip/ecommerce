package com.ecommerce.invoice;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 排程：付款後自動開立發票（#25）。上一次跑完後隔 {@code app.invoices.issue-interval} 再跑，所以付款後大約一分鐘內會開好。
 *
 * <p>
 * 多台後端同時跑也不會重複開（見 {@link InvoiceIssuer}）。Render free 休眠時不會跑，醒來後會補開。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty("app.invoices.issue-job-enabled")
class InvoiceIssueJob {

	private final InvoiceIssuer issuer;

	InvoiceIssueJob(InvoiceIssuer issuer) {
		this.issuer = issuer;
	}

	@Scheduled(fixedDelayString = "${app.invoices.issue-interval}", initialDelayString = "${app.invoices.issue-interval}")
	void issueInvoices() {
		this.issuer.issueDue();
	}

}
