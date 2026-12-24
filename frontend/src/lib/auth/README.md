# 登入狀態（`@/lib/auth`）

判斷「有沒有登入、是不是 ADMIN」一律用這裡的東西，不要自己打 `/api/me` 或讀 cookie（`SESSION` 是 HttpOnly，前端也讀不到）。

## 哪些頁面要登入

| 路徑 | 規則 | 在哪裡檢查 |
|---|---|---|
| `/account`、`/orders`、`/checkout` 開頭 | 要登入 | `src/proxy.ts`：沒有 cookie 就導去 `/login?next=原本的網址` |
| `/admin` 開頭 | 要登入，而且是 ADMIN | `src/proxy.ts` 問後端 `/me`：沒登入導去登入頁，不是 ADMIN 回 404 |
| 其他（首頁、商品、購物車、登入、註冊） | 不用登入 | — |

要新增「要登入的頁面」時，`src/lib/auth/paths.ts` 的 `PROTECTED_PREFIXES` 和 `src/proxy.ts` 的 `matcher` **兩邊都要改**。

這些都只是畫面上的檢查。真正的權限在後端：就算有人繞過前端，後端 API 一樣會回 401／403。

## Client Component：`useAuth()`

```tsx
"use client";
import Link from "next/link";
import { useAuth } from "@/lib/auth";

export function UserMenu() {
  const { status, user, isAdmin, logout } = useAuth();
  if (status === "loading") return null; // 還在問後端，先不顯示
  if (!user) return <Link href="/login">登入</Link>;
  return (
    <>
      <span>{user.name}</span>
      {isAdmin && <Link href="/admin">管理後台</Link>}
      <button onClick={logout}>登出</button>
    </>
  );
}
```

| 欄位 | 說明 |
|---|---|
| `status` | `"loading"`（剛打開頁面，還在問後端）、`"authenticated"`、`"anonymous"` |
| `user` | 會員資料 `{ id, email, name, phone, role, createdAt }`，沒登入是 `null` |
| `isAdmin` | `user.role === "ADMIN"` |
| `login({ email, password })` | 登入，成功回傳會員資料，失敗丟出 `ApiError` |
| `register({ email, password, name, phone? })` | 註冊，成功後直接是登入狀態 |
| `logout()` | 登出；在要登入的頁面登出會回首頁 |
| `refresh()` | 重新問後端（例如改完會員資料） |

### 登入／註冊失敗時

看 `error.code`（`isApiError(e, "代碼")`）：

| code | 意思 | 建議顯示 |
|---|---|---|
| `INVALID_CREDENTIALS` | Email 或密碼錯（故意不說是哪個） | 「Email 或密碼錯誤」 |
| `RATE_LIMITED` | 失敗太多次，`error.retryAfterSeconds` 秒後才能再試 | 「嘗試太多次，請 N 分鐘後再試」 |
| `EMAIL_TAKEN` | （註冊）Email 已經註冊過 | 「這個 Email 已經註冊過」 |
| `VALIDATION_FAILED` | 欄位格式不對，每個欄位的訊息在 `error.fieldErrors` | 顯示在對應欄位下面 |

`src/app/login/login-form.tsx` 有現成的 `loginErrorMessage(error)`。

### 登入後要回到原本的頁面

導去登入頁時用 `loginHref("/orders")`，會變成 `/login?next=%2Forders`。登入頁讀 `next` 時**一定要**用 `safeNextPath()`：它只接受本站的路徑。不檢查的話，有人寄 `/login?next=https://假網站` 的連結，使用者登入後就會被帶到假網站（open redirect）。

## Server Component：`@/lib/auth/server`

```tsx
import { Suspense } from "react";
import { requireUser } from "@/lib/auth/server";

export default function OrdersPage() {
  return (
    <Suspense fallback={<p>載入中…</p>}>
      <Orders />
    </Suspense>
  );
}

async function Orders() {
  const user = await requireUser("/orders"); // 沒登入（或 session 過期）就導去登入頁
  // ...用 user 拿資料
}
```

| 函式 | 說明 |
|---|---|
| `getCurrentUser()` | 會員資料或 `null`。同一次請求呼叫很多次也只問後端一次 |
| `requireUser(next)` | 沒登入就導去登入頁，登入後回到 `next` |
| `requireAdmin()` | 沒登入導去登入頁，不是 ADMIN 回 404 |

注意：

- **要包在 `<Suspense>` 裡**：這些函式會讀 cookie，本專案開了 `cacheComponents`，沒包的話 `npm run build` 會失敗。
- **不要只在 `layout.tsx` 檢查**：Next.js 的 layout 和 page 是分開算的，layout 擋下來時 page 的內容還是會送到瀏覽器（實測過）。要在拿資料的元件裡呼叫。
- **在伺服器上呼叫需要登入的 API**：伺服器不會自動帶瀏覽器的 cookie。`fetchCurrentUser()`（`current-user.ts`）示範了怎麼把 `SESSION` 放進 `Cookie` header。

## 給 #55（購物車合併）

`login()` / `register()` 成功後（`await` 完）再呼叫合併 API。這時已經有新的 session 了。

## 其他

- 第一次打開網站就按登入的話，瀏覽器還沒有 `XSRF-TOKEN` cookie。API 呼叫層會先自動送一個 `GET /me` 拿到 cookie，再送登入。登入、註冊後後端會換一個新的 CSRF token，也是同樣的方式處理。
- 測試：`npm test`（`src/lib/auth/auth.test.ts`）。
