import { NextResponse, type NextRequest } from "next/server";

import { backendRequestHeaders } from "./lib/api/forwarded-ip";
import { fetchCurrentUser } from "./lib/auth/current-user";
import { loginHref, SESSION_COOKIE } from "./lib/auth/paths";

/**
 * 兩件事：
 *
 * 1. /api/*（轉給後端，next.config.ts 的 rewrites）：帶上使用者 IP 和 PROXY_SECRET（#171，見 lib/api/forwarded-ip.ts）。
 *    不然後端看到的 IP 都是 Vercel 的，登入、註冊的次數限制會變成全站一起算。
 * 2. 頁面顯示前的登入檢查（#59）：
 *
 * - 要登入的頁面（/account、/orders、/checkout）：連 SESSION cookie 都沒有就導去登入頁。
 *   有 cookie 不代表 session 還有效（可能過期），所以頁面拿資料時還是要用 requireUser()（@/lib/auth/server）。
 * - /admin：問後端 GET /me，沒登入導去登入頁，不是 ADMIN 回 404。
 *   不能只在 app/admin/layout.tsx 檢查：Next.js 的 layout 和 page 是分開算的，
 *   layout 擋下來時 page 的內容還是會被送到瀏覽器（實測過）。
 *
 * 這些都只是畫面的檢查，真正的權限在後端（/admin/** 限 ADMIN，SecurityConfig）。
 */
export async function proxy(request: NextRequest) {
  const { pathname, search } = request.nextUrl;
  if (isApiPath(pathname)) {
    // request.headers 要放在 request 裡，才會轉給後端；放在外層會變成回給瀏覽器的 header（會洩漏密鑰）
    return NextResponse.next({ request: { headers: backendRequestHeaders(request.headers, process.env.PROXY_SECRET) } });
  }
  const toLogin = () => NextResponse.redirect(new URL(loginHref(`${pathname}${search}`), request.url));

  const sessionId = request.cookies.get(SESSION_COOKIE)?.value;
  if (!sessionId) {
    return toLogin();
  }
  if (!isAdminPath(pathname)) {
    return NextResponse.next();
  }

  const user = await fetchCurrentUser(sessionId);
  if (!user) {
    return toLogin();
  }
  if (user.role !== "ADMIN") {
    // 回 404 而不是 403：不讓一般會員知道後台網址存在。/404 不是真的頁面，所以會顯示 not-found 畫面、狀態碼 404
    return NextResponse.rewrite(new URL("/404", request.url));
  }
  return NextResponse.next();
}

function isApiPath(pathname: string): boolean {
  return pathname.startsWith("/api/");
}

function isAdminPath(pathname: string): boolean {
  return pathname === "/admin" || pathname.startsWith("/admin/");
}

export const config = {
  // 頁面的部分要和 lib/auth/paths.ts 的 PROTECTED_PREFIXES 一致（matcher 必須是常數，不能 import）
  matcher: ["/api/:path*", "/account/:path*", "/orders/:path*", "/checkout/:path*", "/admin/:path*"],
};
