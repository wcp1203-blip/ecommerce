// 轉發 /api 給後端時，告訴後端使用者真正的 IP（#171）。proxy.ts 用，所以這裡不能 import React 或 next/headers。
//
// 為什麼要這樣做：next.config.ts 的 rewrites 把 /api/* 轉給後端時，不會帶上使用者的 IP，
// 後端看到的連線 IP 永遠是 Vercel 的，所有使用者共用一個 IP，登入、註冊的次數限制就變成全站一起算。
// 所以這裡把使用者 IP 放進 header，加上只有前後端知道的密鑰 PROXY_SECRET，後端驗過密鑰才採用
// （backend/src/main/java/com/ecommerce/security/ClientIpResolver.java，header 名稱要一致）。

/** 使用者 IP */
export const CLIENT_IP_HEADER = "x-flover-client-ip";

/** 前後端共用的密鑰，證明 CLIENT_IP_HEADER 是我們的前端放的 */
export const PROXY_SECRET_HEADER = "x-flover-proxy-secret";

/**
 * 從進來的請求取得使用者 IP。
 *
 * - Vercel：`x-real-ip`、`x-forwarded-for` 都是使用者的 IP，而且 Vercel 會**蓋掉**使用者自己帶的這兩個 header，
 *   不能偽造（Vercel 文件 Request headers）
 * - 之後搬到自己的主機（k3s，#105）時，前面的 ingress 要設定 `X-Real-IP` 為連線的 IP（nginx ingress 預設就會）
 *
 * 取不到時回 null，後端就照連線的 IP 算。
 */
export function clientIpFrom(headers: Headers): string | null {
  const realIp = headers.get("x-real-ip")?.trim();
  if (realIp) {
    return realIp;
  }
  const forwardedFor = headers.get("x-forwarded-for")?.split(",")[0]?.trim();
  return forwardedFor || null;
}

/**
 * 轉給後端的 request header：使用者 IP ＋ 密鑰。
 *
 * 一律先刪掉使用者自己帶的同名 header，就算沒設 PROXY_SECRET 也一樣，不讓任何人透過前端塞值給後端。
 *
 * @param secret PROXY_SECRET。沒設時只刪 header、不帶 IP（本機開發）
 */
export function backendRequestHeaders(incoming: Headers, secret: string | undefined): Headers {
  const headers = new Headers(incoming);
  headers.delete(CLIENT_IP_HEADER);
  headers.delete(PROXY_SECRET_HEADER);

  const ip = clientIpFrom(incoming);
  if (secret && ip) {
    headers.set(CLIENT_IP_HEADER, ip);
    headers.set(PROXY_SECRET_HEADER, secret);
  }
  return headers;
}
