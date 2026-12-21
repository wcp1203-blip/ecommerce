# API 呼叫層（`@/lib/api`）

畫面要拿後端資料時，一律從這裡匯入，不要自己寫 `fetch`。網址、cookie、CSRF、錯誤處理都在這層處理好了。

```ts
import { listProducts, getProduct, isApiError } from "@/lib/api";
```

## 用法

### 在 Server Component 裡（商品列表、詳細頁）

```tsx
import { listProducts } from "@/lib/api";

export default async function ProductsPage() {
  const page = await listProducts({ sort: "newest", page: 0, size: 20 });
  return (
    <ul>
      {page.content.map((p) => (
        <li key={p.id}>{p.name}：${p.priceMin}</li>
      ))}
    </ul>
  );
}
```

### 處理錯誤

失敗時會丟出 `ApiError`。判斷錯誤種類時看 `code`，不要看 `message` 的文字。

```tsx
import { notFound } from "next/navigation";
import { getProduct, isApiError } from "@/lib/api";

export default async function ProductPage({ params }: { params: Promise<{ slug: string }> }) {
  const { slug } = await params;
  const product = await getProduct(slug).catch((e) => {
    if (isApiError(e, "NOT_FOUND")) notFound();
    throw e;
  });
  // ...
}
```

`ApiError` 上有這些欄位：

| 欄位 | 說明 |
|---|---|
| `code` | 錯誤代碼，例如 `NOT_FOUND`、`OUT_OF_STOCK`；各 API 會回哪些代碼寫在 `api/openapi.yaml` |
| `status` | HTTP 狀態碼 |
| `message` | 可以直接顯示給使用者的中文說明 |
| `fieldErrors` | 表單欄位錯誤 `[{ field, message }]`，`code` 是 `VALIDATION_FAILED` 時才有內容 |
| `problem` | 後端回的完整內容，例如庫存不足時的 `problem.items` |

除了後端的代碼以外，還有兩個是前端自己產生的：

- `NETWORK_ERROR`：請求沒送到後端，例如斷網或後端沒開。
- `UNEXPECTED_RESPONSE`：有收到回應，但格式不是後端的錯誤格式。

## 網址怎麼決定

| 在哪裡執行 | 打到哪裡 |
|---|---|
| 瀏覽器（Client Component） | 同網域的 `/api/...`，由 Next.js rewrites 轉給後端（潘設定） |
| 伺服器（Server Component、`proxy.ts`） | 環境變數 `API_URL`；沒設時用 `BACKEND_URL`（rewrites 用的），都沒設是 `http://localhost:8080` |

## 給維護者

- **型別從 `api/openapi.yaml` 產生**：改完規格後執行 `npm run gen:api`，會更新 `schema.d.ts`。不要手動改那個檔案。
- **新增 API 函式**：照 `products.ts` 的寫法，函式名稱用 openapi.yaml 的 `operationId`，然後在 `index.ts` 匯出。
- **測試**：執行 `npm test`。在 Windows 上，如果出現 `Cannot read properties of undefined (reading 'config')`，是終端機路徑的磁碟代號是小寫 `c:\` 造成的，先 `cd C:\Users\...`（大寫 C）再跑一次。
- **需要登入的 API 在 Server Component 呼叫時**：伺服器端不會自動帶瀏覽器的 cookie，要自己轉帶 `SESSION`。判斷登入狀態、導去登入頁見 [`../auth/README.md`](../auth/README.md)。
- **登入相關**：`login`、`register`、`logout`、`getMe` 在 `auth.ts`，但畫面請用 `@/lib/auth` 的 `useAuth()`，不要直接呼叫。
