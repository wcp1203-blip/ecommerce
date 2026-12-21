import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";

import { proxy } from "../../proxy";
import { getMe, login, logout } from "../api/auth";
import { createApiClient } from "../api/client";
import { fetchCurrentUser } from "./current-user";
import { isProtectedPath, loginHref, safeNextPath } from "./paths";

const BASE = "http://backend.test";

const user = {
  id: 1,
  email: "a@example.com",
  name: "王小明",
  phone: null,
  role: "CUSTOMER",
  createdAt: "2026-12-21T00:00:00Z",
};

function problem(status: number, code: string, headers: Record<string, string> = {}) {
  return new Response(JSON.stringify({ type: "about:blank", title: "x", status, code, detail: "x" }), {
    status,
    headers: { "Content-Type": "application/problem+json", ...headers },
  });
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

/** 假的 fetch：記下請求，依序回傳指定的回應 */
function fakeFetch(...responses: (() => Response)[]) {
  const requests: Request[] = [];
  const fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
    requests.push(new Request(input, init));
    const next = responses.shift();
    if (!next) {
      throw new Error("沒有準備更多回應");
    }
    return next();
  };
  return { fetch: fetch as typeof globalThis.fetch, requests };
}

describe("safeNextPath：登入後只能回到本站", () => {
  it.each([
    ["/orders", "/orders"],
    ["/orders/12?tab=items#top", "/orders/12?tab=items#top"],
    ["/products/%E9%BB%91", "/products/%E9%BB%91"],
  ])("%s → %s", (raw, expected) => {
    expect(safeNextPath(raw)).toBe(expected);
  });

  it.each([
    null,
    undefined,
    "",
    "orders",
    "https://evil.example/",
    "//evil.example/",
    "/\\evil.example/",
    "/\t/evil.example",
    "/\n/evil.example",
    "javascript:alert(1)",
    "/login",
    "/login?next=/orders",
  ])("不安全或不合理的 %j 回到首頁", (raw) => {
    expect(safeNextPath(raw)).toBe("/");
  });

  it("loginHref 把 next 編碼進網址，不安全的 next 就不帶", () => {
    expect(loginHref("/orders?page=2")).toBe("/login?next=%2Forders%3Fpage%3D2");
    expect(loginHref("//evil.example")).toBe("/login");
    expect(loginHref()).toBe("/login");
  });

  it("isProtectedPath 只比對完整的路徑段", () => {
    expect(isProtectedPath("/admin")).toBe(true);
    expect(isProtectedPath("/admin/products")).toBe(true);
    expect(isProtectedPath("/orders/1")).toBe(true);
    expect(isProtectedPath("/administrator")).toBe(false);
    expect(isProtectedPath("/cart")).toBe(false);
    expect(isProtectedPath("/")).toBe(false);
  });
});

describe("proxy：頁面顯示前的登入檢查", () => {
  /** proxy 用共用的 api client，它每次都呼叫 globalThis.fetch，所以換掉 global fetch 就能假裝後端 */
  function backendReturns(respond: () => Response) {
    const requests: Request[] = [];
    vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
      requests.push(new Request(input, init));
      return respond();
    });
    return requests;
  }

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("沒有 cookie：導去 /login，帶上原本的路徑和查詢字串，不打後端", async () => {
    const requests = backendReturns(() => json(200, user));

    const response = await proxy(new NextRequest("http://shop.test/orders/12?tab=items"));

    expect(response.status).toBe(307);
    expect(response.headers.get("Location")).toBe("http://shop.test/login?next=%2Forders%2F12%3Ftab%3Ditems");
    expect(requests).toHaveLength(0);
  });

  it("一般頁面有 cookie：放行，不打後端（session 是否有效由頁面拿資料時確認）", async () => {
    const requests = backendReturns(() => json(200, user));

    const response = await proxy(new NextRequest("http://shop.test/orders", { headers: { Cookie: "SESSION=abc" } }));

    expect(response.headers.get("x-middleware-next")).toBe("1");
    expect(requests).toHaveLength(0);
  });

  it("/admin 沒有 cookie：導去登入頁", async () => {
    backendReturns(() => json(200, user));

    const response = await proxy(new NextRequest("http://shop.test/admin/products"));

    expect(response.headers.get("Location")).toBe("http://shop.test/login?next=%2Fadmin%2Fproducts");
  });

  it("/admin session 過期：導去登入頁", async () => {
    backendReturns(() => problem(401, "UNAUTHENTICATED"));

    const response = await proxy(new NextRequest("http://shop.test/admin", { headers: { Cookie: "SESSION=old" } }));

    expect(response.headers.get("Location")).toBe("http://shop.test/login?next=%2Fadmin");
  });

  it("/admin 是 CUSTOMER：顯示 404，不導去登入頁", async () => {
    const requests = backendReturns(() => json(200, user));

    const response = await proxy(new NextRequest("http://shop.test/admin", { headers: { Cookie: "SESSION=abc" } }));

    expect(response.headers.get("x-middleware-rewrite")).toBe("http://shop.test/404");
    expect(response.headers.get("Location")).toBeNull();
    expect(requests[0].url).toBe("http://localhost:8080/me");
    expect(requests[0].headers.get("Cookie")).toBe("SESSION=abc");
  });

  it("/admin 是 ADMIN：放行", async () => {
    backendReturns(() => json(200, { ...user, role: "ADMIN" }));

    const response = await proxy(new NextRequest("http://shop.test/admin", { headers: { Cookie: "SESSION=abc" } }));

    expect(response.headers.get("x-middleware-next")).toBe("1");
  });
});

describe("fetchCurrentUser：伺服器上判斷登入", () => {
  it("把 SESSION 放進 Cookie header 打 GET /me", async () => {
    const { fetch, requests } = fakeFetch(() => json(200, user));
    const client = createApiClient({ baseUrl: BASE, fetch });

    const me = await fetchCurrentUser("s3ss10n", client);

    expect(me).toEqual(user);
    expect(requests[0].url).toBe(`${BASE}/me`);
    expect(requests[0].headers.get("Cookie")).toBe("SESSION=s3ss10n");
  });

  it("沒有 cookie 時不打後端，直接回 null", async () => {
    const { fetch, requests } = fakeFetch();
    const client = createApiClient({ baseUrl: BASE, fetch });

    expect(await fetchCurrentUser(undefined, client)).toBeNull();
    expect(requests).toHaveLength(0);
  });

  it("401 UNAUTHENTICATED（session 過期）回 null", async () => {
    const { fetch } = fakeFetch(() => problem(401, "UNAUTHENTICATED"));
    const client = createApiClient({ baseUrl: BASE, fetch });

    expect(await fetchCurrentUser("expired", client)).toBeNull();
  });

  it("後端掛掉不當作沒登入，照樣丟出錯誤", async () => {
    const { fetch } = fakeFetch(() => problem(500, "INTERNAL_ERROR"));
    const client = createApiClient({ baseUrl: BASE, fetch });

    await expect(fetchCurrentUser("abc", client)).rejects.toMatchObject({ code: "INTERNAL_ERROR" });
  });
});

describe("登入 API", () => {
  it("login 送 POST /auth/login，帶 CSRF header", async () => {
    const { fetch, requests } = fakeFetch(() => json(200, user));
    const client = createApiClient({ baseUrl: BASE, fetch, getCookies: () => "XSRF-TOKEN=t0k" });

    const me = await login({ email: "a@example.com", password: "correct-horse-battery" }, client);

    expect(me).toEqual(user);
    expect(requests[0].method).toBe("POST");
    expect(requests[0].url).toBe(`${BASE}/auth/login`);
    expect(requests[0].headers.get("X-XSRF-TOKEN")).toBe("t0k");
    expect(await requests[0].json()).toEqual({ email: "a@example.com", password: "correct-horse-battery" });
  });

  it("還沒有 XSRF-TOKEN cookie 時，先 GET /me 拿到 cookie 再送登入", async () => {
    let cookies = "";
    const { fetch, requests } = fakeFetch(
      () => {
        cookies = "XSRF-TOKEN=fresh"; // 後端在 401 回應裡發 cookie
        return problem(401, "UNAUTHENTICATED");
      },
      () => json(200, user),
    );
    const client = createApiClient({ baseUrl: BASE, fetch, getCookies: () => cookies });

    await login({ email: "a@example.com", password: "correct-horse-battery" }, client);

    expect(requests.map((r) => `${r.method} ${new URL(r.url).pathname}`)).toEqual(["GET /me", "POST /auth/login"]);
    expect(requests[1].headers.get("X-XSRF-TOKEN")).toBe("fresh");
  });

  it("429 時 retryAfterSeconds 是 Retry-After 的秒數", async () => {
    const { fetch } = fakeFetch(() => problem(429, "RATE_LIMITED", { "Retry-After": "120" }));
    const client = createApiClient({ baseUrl: BASE, fetch, getCookies: () => "XSRF-TOKEN=t" });

    const error = await login({ email: "a@example.com", password: "x" }, client).catch((e: unknown) => e);

    expect(error).toMatchObject({ code: "RATE_LIMITED", status: 429, retryAfterSeconds: 120 });
  });

  it("其他錯誤沒有 retryAfterSeconds", async () => {
    const { fetch } = fakeFetch(() => problem(401, "INVALID_CREDENTIALS"));
    const client = createApiClient({ baseUrl: BASE, fetch, getCookies: () => "XSRF-TOKEN=t" });

    const error = await login({ email: "a@example.com", password: "x" }, client).catch((e: unknown) => e);

    expect(error).toMatchObject({ code: "INVALID_CREDENTIALS", retryAfterSeconds: undefined });
  });

  it("logout 收到 204 就成功", async () => {
    const { fetch, requests } = fakeFetch(() => new Response(null, { status: 204 }));
    const client = createApiClient({ baseUrl: BASE, fetch, getCookies: () => "XSRF-TOKEN=t" });

    await expect(logout(client)).resolves.toBeUndefined();
    expect(requests[0].url).toBe(`${BASE}/auth/logout`);
  });

  it("getMe 不使用快取（登入狀態每次都要問後端）", async () => {
    const { fetch, requests } = fakeFetch(() => json(200, user));
    const client = createApiClient({ baseUrl: BASE, fetch });

    await getMe(client);

    expect(requests[0].cache).toBe("no-store");
  });
});
