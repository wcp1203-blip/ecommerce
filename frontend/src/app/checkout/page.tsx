import type { Metadata } from "next";
import { Suspense } from "react";

import { StorePicker } from "./store-picker";

export const metadata: Metadata = {
  title: "結帳",
};

/**
 * 暫時的結帳頁：只有選門市（#24），讓綠界地圖導回來有地方落腳。
 * 收件人、金額確認、送出訂單由 shy 做（#73），選門市的部分照 store-picker.tsx 的用法接上就好。
 * 要登入（proxy.ts 檢查 /checkout）。
 */
export default function CheckoutPage() {
  return (
    <main className="flex flex-1 flex-col items-center gap-6 p-8">
      <h1 className="text-2xl font-semibold">結帳</h1>
      {/* 選門市要讀網址的 query string，所以包在 Suspense 裡 */}
      <Suspense fallback={<p>載入中…</p>}>
        <StorePicker />
      </Suspense>
    </main>
  );
}
