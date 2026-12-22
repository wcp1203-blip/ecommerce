"use client";

import { useState } from "react";

import type { ShippingMethod } from "@/lib/api";
import { CVS_OPTIONS, storeLabel, useCvsStore } from "@/lib/checkout";
import { isInAppBrowser } from "@/lib/ecpay";

/**
 * 選超商門市（#24）。外觀是暫時的，shy 做結帳頁（#73）時改。
 * 真正的結帳表單要在 chooseStore 時把收件人資料傳進去，選完回來才不用重填（見 lib/checkout/README.md）。
 */
export function StorePicker() {
  const { store, ready, chooseStore, clearStore } = useCvsStore();
  const [opening, setOpening] = useState<ShippingMethod | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function open(method: ShippingMethod) {
    setOpening(method);
    setError(null);
    try {
      await chooseStore(method); // 成功會離開本站到綠界地圖
    } catch {
      setOpening(null);
      setError("無法開啟門市地圖，請稍後再試");
    }
  }

  if (!ready) {
    return <p>載入中…</p>;
  }

  return (
    <section className="flex w-full max-w-md flex-col gap-4">
      <h2 className="text-lg font-medium">取貨門市</h2>
      {store ? (
        <div className="flex flex-col gap-1 rounded border p-4">
          {/* 門市資料來自網址，只當純文字顯示 */}
          <p className="font-medium">{storeLabel(store)}</p>
          {store.address && <p className="text-sm text-zinc-600">{store.address}</p>}
          <button onClick={clearStore} className="self-start text-sm underline">
            重新選擇
          </button>
        </div>
      ) : (
        <div className="flex flex-wrap gap-2">
          {CVS_OPTIONS.map((option) => (
            <button
              key={option.method}
              onClick={() => open(option.method)}
              disabled={opening !== null}
              className="rounded border px-4 py-2 disabled:opacity-50"
            >
              {opening === option.method ? "開啟地圖中…" : `選擇${option.label}門市`}
            </button>
          ))}
        </div>
      )}
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
      <InAppBrowserHint />
    </section>
  );
}

function InAppBrowserHint() {
  // navigator 只有瀏覽器有；這個元件在 ready 之後才顯示，那時已經在瀏覽器上
  if (typeof navigator === "undefined" || !isInAppBrowser(navigator.userAgent)) {
    return null;
  }
  return <p className="text-sm text-amber-700">在 LINE、Facebook、Instagram 裡開啟可能無法付款，建議改用 Safari 或 Chrome。</p>;
}
