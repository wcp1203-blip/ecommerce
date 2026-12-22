# 綠界導頁（`@/lib/ecpay`）

前端和綠界有關的只有兩件事：**把後端給的表單送到綠界**，和**付款完回來後確認結果**。HashKey、CheckMacValue 都在後端，前端碰不到也不需要。

## 流程

```mermaid
sequenceDiagram
    participant B as 瀏覽器
    participant API as 後端
    participant E as 綠界
    B->>API: createOrder()（POST /orders）
    API-->>B: Order（PENDING_PAYMENT）
    B->>API: payOrder() 裡的 POST /orders/{orderNo}/payment
    API-->>B: EcpayForm（action + fields）
    B->>E: 自動送出表單（離開本站）
    E->>API: 付款結果通知（server-to-server，訂單改 PAID）
    E-->>B: 使用者按「返回商店」→ /orders/{orderNo}/result
    B->>API: usePaymentResult() 輪詢 GET /orders/{orderNo}
```

## 結帳頁（#73）：建立訂單後付款

```tsx
"use client";
import { createOrder, isApiError } from "@/lib/api";
import { payOrder } from "@/lib/ecpay";

async function onSubmit() {
  try {
    const order = await createOrder({ recipient, shipping, expectedTotal: 畫面上顯示的總額 });
    await payOrder(order.orderNo); // 成功的話頁面直接跳去綠界，後面的程式不會再跑
  } catch (e) {
    if (isApiError(e, "TOTAL_CHANGED")) { /* 價格變了，重新載入結帳頁讓客人確認 */ }
    else if (isApiError(e, "OUT_OF_STOCK")) { /* e.problem.items 是缺貨的品項 */ }
    else if (isApiError(e, "CART_EMPTY")) { /* 購物車是空的 */ }
    else { /* 其他錯誤 */ }
  }
}
```

- **送出按鈕要在送出後停用**，避免連按建出兩筆訂單。
- 一定要帶 `expectedTotal`（畫面上給客人看的總額）。這樣後端算出來的金額不一樣時會擋下來，客人不會付到沒看過的金額。
- 如果 `createOrder` 成功、`payOrder` 失敗，訂單已經建好了（待付款），不要再建一筆。帶客人去 `/orders/{orderNo}/result`，那裡可以重新付款。
- FB、LINE、IG 的內建瀏覽器在 iOS 上付款會失敗。可以用 `isInAppBrowser(navigator.userAgent)` 判斷，提示「請用 Safari／Chrome 開啟」。

## 付款結果頁（#74）：`/orders/{orderNo}/result`

已經有一個能用的頁面（`src/app/orders/[orderNo]/result/`），外觀是暫時的。要自己做畫面的話用 `usePaymentResult(orderNo)`：

| `state` | 意思 | 建議顯示 |
|---|---|---|
| `{ phase: "checking" }` | 還在問後端（最多約 30 秒） | 「確認付款結果中…」 |
| `{ phase: "done", outcome: "paid" }` | 已付款（含已出貨、已完成） | 付款成功 |
| `{ phase: "done", outcome: "pending" }` | 等完了還是待付款：客人可能沒付就按了返回，或綠界通知還沒到 | 「重新整理」（`recheck()`）＋「重新付款」（`payAgain()`） |
| `{ phase: "done", outcome: "cancelled" }` | 已取消（逾時或自己取消） | 訂單已取消 |
| `{ phase: "done", outcome: "refunded" }` | 已退款 | 已退款 |
| `{ phase: "error" }` | 找不到訂單（`NOT_FOUND`）或一直連不上 | 錯誤訊息＋「再試一次」（`recheck()`） |

**付款結果只看後端的訂單狀態。** 網址上不要放、也不要讀「付款成功」之類的參數，因為客人可以自己改網址。

## 超商電子地圖（#24）

一樣是自動送出表單，只是改用物流的白名單：

```ts
import { createCvsMapForm } from "@/lib/api";
import { submitEcpayForm } from "@/lib/ecpay";

submitEcpayForm(await createCvsMapForm("CVS_711"), "logistics");
```

## 安全

- `submitEcpayForm` 只會把表單送到 `https://payment(-stage).ecpay.com.tw`（付款）或 `https://logistics(-stage).ecpay.com.tw`（地圖）。萬一後端設定錯或被竄改，客人也不會被帶到假的付款頁。其他網址會丟出 `UnsafeEcpayFormError`，不會送出。
- 欄位值用 DOM 的 `input.value` 設定，不是組 HTML 字串，品名裡有 `"`、`<` 也不會變成 HTML。
- 不用 iframe、不開新視窗（綠界不支援，見 `docs/ecpay/README.md`）。

## 測試

`npm test`（`ecpay.test.ts`）。
