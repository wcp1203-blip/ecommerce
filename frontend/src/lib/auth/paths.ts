// 登入相關的網址規則。proxy.ts、Server Component、Client Component 都會用，所以這裡不能 import React 或 next/headers。

/** 後端的 session cookie 名稱（application.properties 的 server.servlet.session.cookie.name） */
export const SESSION_COOKIE = "SESSION";

/** 登入頁 */
export const LOGIN_PATH = "/login";

/**
 * 要登入才能看的頁面（開頭符合就算）。
 * 購物車不在這裡：沒登入也能把商品放進購物車（存在 localStorage，#55）。
 * /admin 除了要登入，還要是 ADMIN，在 proxy.ts 檢查。
 */
export const PROTECTED_PREFIXES = ["/account", "/orders", "/checkout", "/admin"] as const;

/** 這個路徑要不要登入 */
export function isProtectedPath(pathname: string): boolean {
  return PROTECTED_PREFIXES.some((prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`));
}

/**
 * 檢查登入後要回去的網址（?next=...），只接受本站的路徑，其他一律回 fallback。
 *
 * 不檢查的話，攻擊者可以寄 /login?next=https://evil.example 的連結，
 * 使用者在真的登入頁登入後被帶去假網站（open redirect）。
 * 擋掉：完整網址、//evil.example、/\evil.example、javascript:、含換行等控制字元的字串。
 */
export function safeNextPath(raw: string | null | undefined, fallback = "/"): string {
  if (!raw || !raw.startsWith("/") || raw.startsWith("//") || raw.startsWith("/\\")) {
    return fallback;
  }
  // 控制字元（瀏覽器解析網址時會刪掉 tab、換行，"/\t/evil.example" 會變成 "//evil.example"）
  if (/[\u0000-\u001f\u007f]/.test(raw)) {
    return fallback;
  }
  const base = "http://flover.invalid";
  let url: URL;
  try {
    url = new URL(raw, base);
  } catch {
    return fallback;
  }
  if (url.origin !== base) {
    return fallback;
  }
  // 登入完不要再回到登入頁
  if (url.pathname === LOGIN_PATH) {
    return fallback;
  }
  return `${url.pathname}${url.search}${url.hash}`;
}

/** 登入頁網址，登入後回到 next（next 不安全時就不帶） */
export function loginHref(next?: string): string {
  const safe = safeNextPath(next, "");
  return safe ? `${LOGIN_PATH}?next=${encodeURIComponent(safe)}` : LOGIN_PATH;
}
