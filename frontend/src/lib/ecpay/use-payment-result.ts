"use client";

import { useCallback, useEffect, useState } from "react";

import type { Order } from "../api/orders";
import { payOrder, paymentOutcome, pollOrderUntilSettled, type PaymentOutcome } from "./payment";

export type PaymentResultState =
  /** 還在問後端 */
  | { phase: "checking" }
  /** 有結果了：outcome 是 paid／cancelled／refunded；pending 表示等到時間到還是待付款 */
  | { phase: "done"; outcome: PaymentOutcome; order: Order }
  /** 查不到訂單、沒登入、後端一直連不上 */
  | { phase: "error"; error: unknown };

/**
 * 付款結果頁（/orders/{orderNo}/result）用：自動輪詢訂單狀態。
 *
 * @example
 * const { state, recheck, payAgain } = usePaymentResult(orderNo);
 * if (state.phase === "checking") return <p>確認付款結果中…</p>;
 * if (state.phase === "done" && state.outcome === "paid") return <p>付款成功</p>;
 * if (state.phase === "done" && state.outcome === "pending") return <button onClick={payAgain}>重新付款</button>;
 */
export function usePaymentResult(orderNo: string) {
  const [state, setState] = useState<PaymentResultState>({ phase: "checking" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    pollOrderUntilSettled(orderNo, { signal: controller.signal }).then(
      ({ order }) => setState({ phase: "done", outcome: paymentOutcome(order.status), order }),
      (error: unknown) => {
        if (!controller.signal.aborted) {
          setState({ phase: "error", error });
        }
      },
    );
    return () => controller.abort();
  }, [orderNo, attempt]);

  /** 再問一次（例如使用者按「重新整理」） */
  const recheck = useCallback(() => {
    setState({ phase: "checking" });
    setAttempt((n) => n + 1);
  }, []);

  /** 重新付款：會離開本站到綠界。失敗（例如已逾時被取消）丟出 ApiError，畫面自己顯示 */
  const payAgain = useCallback(() => payOrder(orderNo), [orderNo]);

  return { state, recheck, payAgain };
}
