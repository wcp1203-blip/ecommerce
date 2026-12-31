package com.ecommerce.order;

import java.time.Instant;
import java.util.Optional;

/**
 * 張的綠界退款（#29）需要的訂單功能（#30）。退款模組不直接改 orders、return_requests、庫存，都從這裡。
 *
 * <p>
 * 流程：後台核准退貨（APPROVED）→ 張呼叫綠界退款 → 成功後呼叫 {@link #markRefunded}。
 */
public interface OrderRefunds {

	/** 找退貨申請和要退的金額。找不到回 empty */
	Optional<RefundableReturn> findForRefund(long returnId);

	/**
	 * 退款完成：退貨和訂單都改成 REFUNDED、回補庫存，全部在呼叫端的 transaction 裡（和張的退款紀錄一起成功或失敗）。
	 *
	 * <p>
	 * 冪等（idempotent）：同一筆重複呼叫只會回補一次庫存，第二次回 {@link RefundResult#ALREADY_REFUNDED}，什麼都不改。
	 *
	 * @return REFUNDED = 這次改的；ALREADY_REFUNDED = 之前已經改過；NOT_REFUNDABLE = 還沒核准、被駁回或找不到
	 */
	RefundResult markRefunded(long returnId, Instant refundedAt);

	/**
	 * @param amount 要退的金額（整筆退貨 = 訂單總額，含運費）
	 */
	record RefundableReturn(long returnId, long orderId, String orderNo, ReturnStatus status, int amount) {
	}

	enum RefundResult {

		REFUNDED, ALREADY_REFUNDED, NOT_REFUNDABLE

	}

}
