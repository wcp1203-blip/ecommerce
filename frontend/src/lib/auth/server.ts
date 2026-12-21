import "server-only";

import { cookies } from "next/headers";
import { notFound, redirect } from "next/navigation";
import { cache } from "react";

import type { User } from "../api/auth";
import { fetchCurrentUser } from "./current-user";
import { loginHref, SESSION_COOKIE } from "./paths";

/**
 * Server Component 用：目前登入的會員，沒登入回 null。
 *
 * 同一次請求裡呼叫很多次也只會問後端一次（React cache）。
 * 會讀 cookie，所以呼叫它的元件要包在 <Suspense> 裡（cacheComponents 的規定，不然 build 會失敗）。
 */
export const getCurrentUser = cache(async (): Promise<User | null> => {
  const sessionId = (await cookies()).get(SESSION_COOKIE)?.value;
  return fetchCurrentUser(sessionId);
});

/**
 * 一定要登入的頁面用：沒登入就導去登入頁，登入後回到 next。
 * 在拿資料的元件裡呼叫（包在 <Suspense> 裡），不要只放在 layout.tsx（原因見 requireAdmin）。
 *
 * @param next 登入後要回來的路徑，例如 "/orders"
 */
export async function requireUser(next?: string): Promise<User> {
  const user = await getCurrentUser();
  if (!user) {
    redirect(loginHref(next));
  }
  return user;
}

/**
 * 後台用：沒登入導去登入頁；登入了但不是 ADMIN 就回 404，不讓一般會員知道後台網址存在。
 *
 * /admin 的頁面在 proxy.ts 已經檢查過了，這個給「不在 /admin 底下、但只給 ADMIN 看的區塊」用。
 * 不要只在 layout.tsx 呼叫：layout 擋下來時 page 的內容還是會送出去，要在拿資料的元件裡呼叫。
 * 這只是畫面的檢查，真正的權限在後端（/admin/** 限 ADMIN，SecurityConfig）。
 */
export async function requireAdmin(next = "/admin"): Promise<User> {
  const user = await requireUser(next);
  if (user.role !== "ADMIN") {
    notFound();
  }
  return user;
}
