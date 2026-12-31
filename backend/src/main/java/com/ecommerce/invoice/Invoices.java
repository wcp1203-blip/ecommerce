package com.ecommerce.invoice;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 給訂單模組用：建立訂單時一起建立待開立的發票（#147） */
@Service
public class Invoices {

	private final InvoiceRepository invoices;

	Invoices(InvoiceRepository invoices) {
		this.invoices = invoices;
	}

	/** 要在建立訂單的 transaction 裡（訂單建立失敗，發票也不會留下） */
	@Transactional(propagation = Propagation.MANDATORY)
	public Invoice createPending(long orderId, String orderNo, InvoiceRequest request) {
		return invoices.save(new Invoice(orderId, orderNo, request));
	}

}
