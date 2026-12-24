# 結帳：選超商門市（`@/lib/checkout`）

## 流程

1. 客人在 `/checkout` 按「選擇全家門市」。
2. `chooseStore("CVS_FAMILY", 收件人資料)` 先把收件人資料存進 sessionStorage，再自動送出綠界地圖表單，頁面離開本站。
3. 客人在綠界地圖選好門市，綠界經過 `/api` 把資料送回後端。後端檢查後導回 `/checkout?method=…&storeId=…&storeName=…&storeAddress=…`。
4. `useCvsStore()` 讀網址、存進草稿，再把網址換回乾淨的 `/checkout`。`store` 有值了，收件人資料在 `savedRecipient`。

## 用法（shy #73）

```tsx
"use client";
import { CVS_OPTIONS, storeLabel, toShippingInput, useCvsStore, clearCheckoutDraft } from "@/lib/checkout";
import { createOrder } from "@/lib/api";
import { payOrder } from "@/lib/ecpay";

function CheckoutForm() {
  const { store, savedRecipient, ready, chooseStore, clearStore } = useCvsStore();
  // 收件人欄位用 savedRecipient 當初始值（選門市回來時不用重填）
  // 選門市：await chooseStore(method, { name, phone, email })
  // 送出：
  //   const order = await createOrder({ recipient, shipping: toShippingInput(store!), expectedTotal });
  //   clearCheckoutDraft();
  //   await payOrder(order.orderNo);
}
```

- **`useCvsStore()` 要包在 `<Suspense>` 裡**（它用了 `useSearchParams`），可以參考 `src/app/checkout/page.tsx`。
- `ready` 是 `false` 時還在讀資料，先不要顯示「請選擇門市」。
- 超商選項用 `CVS_OPTIONS`。目前只有 7-ELEVEN、全家、萊爾富，OK 超商 C2C 暫停服務（#149）。
- 門市名稱、地址**只能當純文字顯示**，不要用 `dangerouslySetInnerHTML`。這些值來自網址，任何人都能改。
- 7-ELEVEN 等可能沒有名稱、地址，`storeLabel(store)` 會顯示「7-ELEVEN 門市代號 xxxxxx」。
- 訂單建立成功後呼叫 `clearCheckoutDraft()`。
- 草稿只存在這個分頁的 sessionStorage，30 分鐘後失效。綠界地圖閒置 3 分鐘也會失效。

## 測試

`npm test`（`checkout.test.ts`）。
