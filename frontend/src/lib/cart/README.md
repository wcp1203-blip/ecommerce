# `@/lib/cart`：購物車（#55）

畫面只要用 `useCart()`，不用管現在有沒有登入：

- **沒登入**：存在瀏覽器的 localStorage（訪客購物車），關掉分頁再回來還在
- **登入**：存在後端（會員購物車，`/cart` API）
- **剛登入**：訪客購物車有東西時，自動呼叫 `POST /cart/merge` 合併進會員購物車，再清掉 localStorage

`<CartProvider>` 已經放在 `app/layout.tsx`。

## 用法

```tsx
"use client";
import { useCart } from "@/lib/cart";
import { isApiError } from "@/lib/api";

// 商品頁：加入購物車（要傳整個商品和選到的規格）
const { addItem } = useCart();
try {
  await addItem(product, variant, quantity);
} catch (e) {
  if (isApiError(e, "OUT_OF_STOCK")) {
    const available = e.problem.items?.[0]?.available ?? 0; // 最多能買幾件
  } else if (isApiError(e, "VALIDATION_FAILED")) {
    // 數量超過 99，或訪客購物車超過 50 種商品
  } else throw e;
}

// header：購物車小圖示的數字
const { itemCount } = useCart();

// 購物車頁
const { cart, setQuantity, removeItem } = useCart();
if (cart === null) return <載入中 />;
cart.items.map((item) => (
  // item.available === false：已下架、停用或庫存不夠，要提示客人，這樣的購物車不能結帳
  // item.stock：數量選單的上限
));
cart.subtotal; // 小計，不含運費

// 下單成功後（後端已清空購物車）
const { refresh } = useCart();
await refresh();
```

`cart` 的格式和 `GET /cart` 一樣（openapi.yaml 的 `Cart`），沒登入也一樣。

## 錯誤

沒登入時的檢查和後端相同，錯誤也是同樣代碼的 `ApiError`，用同一套 `isApiError(e, "…")` 判斷就好：

| code | 什麼時候 |
|---|---|
| `OUT_OF_STOCK` | 超過庫存、已售完。`e.problem.items[0].available` 是最多能買幾件 |
| `VALIDATION_FAILED` | 數量不是 1–99、相加超過 99、訪客購物車超過 50 種 |
| `NOT_FOUND` | 改數量時，購物車裡沒有這個品項 |

## 要注意

- **價格以後端為準**：訪客購物車存的是加入當下的價格，顯示前會重新查一次商品（`GET /products/{slug}`）。結帳時後端一律用資料庫的價格重算
- **加入購物車不會扣庫存**，`available` 只是提醒，真正扣庫存是在建立訂單的時候
- 開兩個分頁時，在一個分頁改訪客購物車，另一個分頁會跟著更新
