import createClient, { type Middleware } from "openapi-fetch";

import { ApiError, networkError, toApiError } from "./errors";
import type { paths } from "./schema";

/** 會改資料的請求，要帶 CSRF header（見 openapi.yaml 開頭的「登入與 CSRF」） */
const UNSAFE_METHODS = new Set(["POST", "PUT", "PATCH", "DELETE"]);

export type ApiClientOptions = {
  /** API 的網址開頭；不給就用 defaultBaseUrl() */
  baseUrl?: string;
  /** 換掉真的 fetch，測試時用 */
  fetch?: typeof globalThis.fetch;
  /** 讀取瀏覽器 cookie 字串；不給就讀 document.cookie，在伺服器上沒有 cookie */
  getCookies?: () => string;
};

/**
 * 瀏覽器：打同網域的 /api，由 Next.js rewrites 轉給後端（潘設定），cookie 才會自動帶上。
 * 伺服器（Server Component、proxy.ts）：沒有「同網域」可言，直接打後端，網址放在環境變數 API_URL；
 * 沒設時用 next.config.ts rewrites 的 BACKEND_URL（兩邊都是後端網址，不用設兩次）。
 */
export function defaultBaseUrl(): string {
  if (typeof window !== "undefined") {
    return "/api";
  }
  return (process.env.API_URL ?? process.env.BACKEND_URL ?? "http://localhost:8080").replace(/\/+$/, "");
}

/** 建立一個 API client。畫面裡直接用匯出的 `api` 就好，這個函式主要給測試用。 */
export function createApiClient(options: ApiClientOptions = {}) {
  const fetchImpl = options.fetch ?? ((input, init) => globalThis.fetch(input, init));
  const baseUrl = options.baseUrl ?? defaultBaseUrl();
  const client = createClient<paths>({
    baseUrl,
    fetch: fetchImpl,
    // 讓瀏覽器把登入 cookie 帶上（openapi.yaml 規定）
    credentials: "include",
  });
  // 瀏覽器（或測試給了 getCookies）才需要先拿 XSRF-TOKEN；伺服器上沒有 cookie 可以存
  const canPrime = options.getCookies !== undefined || typeof document !== "undefined";
  const primeCsrfCookie = canPrime
    ? () => fetchImpl(new Request(`${baseUrl}/me`, { credentials: "include" })).catch(() => undefined)
    : undefined;
  client.use(csrfHeader(options.getCookies ?? browserCookies, primeCsrfCookie), throwOnError);
  return client;
}

/**
 * 把 cookie XSRF-TOKEN 的值放進 header X-XSRF-TOKEN，Spring Security 會比對兩者是否相同。
 *
 * 還沒有這個 cookie 時（例如第一次打開網站就直接按登入），先送一個 GET /me：
 * 後端對任何請求都會發 XSRF-TOKEN cookie（沒登入回 401 也會），拿到後再送原本的請求。
 */
function csrfHeader(getCookies: () => string, primeCsrfCookie?: () => Promise<unknown>): Middleware {
  return {
    async onRequest({ request }) {
      if (!UNSAFE_METHODS.has(request.method)) {
        return;
      }
      let token = readCookie(getCookies(), "XSRF-TOKEN");
      if (!token && primeCsrfCookie) {
        await primeCsrfCookie();
        token = readCookie(getCookies(), "XSRF-TOKEN");
      }
      if (token) {
        request.headers.set("X-XSRF-TOKEN", token);
      }
    },
  };
}

/** 不是 2xx 就丟出 ApiError，呼叫的地方不用每次檢查有沒有錯 */
const throwOnError: Middleware = {
  async onResponse({ response }) {
    if (response.ok) {
      return;
    }
    throw toApiError(response, await parseJson(response));
  },
  onError({ error }) {
    // 使用者自己取消的請求（AbortController）照原樣丟出，其他都是連不上後端
    if (error instanceof ApiError || (error instanceof Error && error.name === "AbortError")) {
      return error;
    }
    return networkError(error);
  },
};

async function parseJson(response: Response): Promise<unknown> {
  try {
    return JSON.parse(await response.text());
  } catch {
    return undefined;
  }
}

function browserCookies(): string {
  return typeof document === "undefined" ? "" : document.cookie;
}

/** 從 "a=1; XSRF-TOKEN=abc" 這種字串取出某個 cookie 的值 */
export function readCookie(cookies: string, name: string): string | undefined {
  for (const pair of cookies.split(";")) {
    const [key, ...rest] = pair.trim().split("=");
    if (key === name) {
      return decodeURIComponent(rest.join("="));
    }
  }
  return undefined;
}

/**
 * openapi-fetch 回傳 { data, error, response }。錯誤已經被 throwOnError 丟出去了，
 * 走到這裡一定是成功，所以只取 data。204（沒有內容）時 data 是 undefined。
 */
export async function unwrap<T>(request: Promise<{ data?: T }>): Promise<T> {
  const { data } = await request;
  return data as T;
}

/** 整個前端共用的 API client */
export const api = createApiClient();
