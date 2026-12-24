import type { Metadata } from "next";
import { Suspense } from "react";

import { PaymentResult } from "./payment-result";

export const metadata: Metadata = {
  title: "付款結果",
};

/**
 * 付款結果頁：綠界的 ClientBackURL 導回這裡（openapi.yaml 的 createPaymentForm）。
 * 要登入（proxy.ts 檢查 /orders）。外觀是暫時的，畫面由 shy 做（#74）。
 */
export default function PaymentResultPage({ params }: PageProps<"/orders/[orderNo]/result">) {
  return (
    <main className="flex flex-1 flex-col items-center justify-center gap-6 p-8">
      <h1 className="text-2xl font-semibold">付款結果</h1>
      <Suspense fallback={<p>確認付款結果中…</p>}>
        <PaymentResult params={params} />
      </Suspense>
    </main>
  );
}
