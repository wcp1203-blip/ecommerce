"use client";

import Link from "next/link";
import { use, useState } from "react";

import { isApiError } from "@/lib/api";
import { usePaymentResult } from "@/lib/ecpay";

/** 和 openapi.yaml 的 OrderNo 一樣；網址被亂改時不用打後端 */
const ORDER_NO = /^[A-Za-z0-9]{1,20}$/;

export function PaymentResult({ params }: { params: Promise<{ orderNo: string }> }) {
  const { orderNo } = use(params);
  if (!ORDER_NO.test(orderNo)) {
    return <p>找不到這筆訂單</p>;
  }
  return <PaymentResultFor orderNo={orderNo} />;
}

function PaymentResultFor({ orderNo }: { orderNo: string }) {
  const { state, recheck, payAgain } = usePaymentResult(orderNo);
  const [payError, setPayError] = useState<string | null>(null);
  const [paying, setPaying] = useState(false);

  async function onPayAgain() {
    setPaying(true);
    setPayError(null);
    try {
      await payAgain(); // 成功會直接跳去綠界
    } catch (e) {
      setPaying(false);
      setPayError(
        isApiError(e, "INVALID_ORDER_STATE") ? "這筆訂單已經不能付款（可能已付款或已逾時取消）" : "無法前往付款，請稍後再試",
      );
      if (isApiError(e, "INVALID_ORDER_STATE")) {
        recheck();
      }
    }
  }

  if (state.phase === "checking") {
    return <p>確認付款結果中…</p>;
  }

  if (state.phase === "error") {
    return (
      <div className="flex flex-col items-center gap-3">
        <p>{isApiError(state.error, "NOT_FOUND") ? "找不到這筆訂單" : "暫時無法確認付款結果"}</p>
        <button onClick={recheck} className="underline">
          再試一次
        </button>
      </div>
    );
  }

  const { order, outcome } = state;
  return (
    <div className="flex flex-col items-center gap-3">
      <p>訂單編號 {order.orderNo}</p>
      {outcome === "paid" && <p>付款成功，我們會盡快出貨。</p>}
      {outcome === "cancelled" && <p>訂單已取消（超過付款期限或已取消）。</p>}
      {outcome === "refunded" && <p>這筆訂單已退款。</p>}
      {outcome === "pending" && (
        <>
          <p>還沒收到付款結果。如果你已經付款，請稍等一下再重新整理；還沒付款的話可以重新付款。</p>
          <div className="flex gap-4">
            <button onClick={recheck} className="underline">
              重新整理
            </button>
            <button
              onClick={onPayAgain}
              disabled={paying}
              className="rounded bg-black px-4 py-2 text-white disabled:opacity-50"
            >
              {paying ? "前往付款…" : "重新付款"}
            </button>
          </div>
        </>
      )}
      {payError && (
        <p role="alert" className="text-sm text-red-600">
          {payError}
        </p>
      )}
      <Link href={`/orders/${order.orderNo}`} className="underline">
        查看訂單
      </Link>
    </div>
  );
}
