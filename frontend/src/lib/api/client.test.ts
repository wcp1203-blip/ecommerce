import { describe, expect, it } from "vitest";

import { createApiClient, readCookie } from "./client";
import { ApiError, isApiError } from "./errors";
import { getProduct, listProducts } from "./products";

/**
 * 假的 fetch：不真的連網路，把收到的請求記下來，回傳我們指定的回應。
 * 這樣可以只測「API 呼叫層」自己的邏輯，不需要開後端。
 */
function fakeFetch(respond: () => Response | Promise<Response>) {
  const requests: Request[] = [];
  const fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
    requests.push(new Request(input, init));
    return respond();
  };
  return { fetch: fetch as typeof globalThis.fetch, requests };
}

function json(status: number, body: unknown, contentType = "application/json") {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": contentType } });
}

const BASE = "http://backend.test";

const page = {
  content: [{ id: 1, slug: "black-tee", name: "黑色 T 恤", priceMin: 300, priceMax: 500, coverImage: null, inStock: true }],
  page: { size: 20, number: 0, totalElements: 1, totalPages: 1 },
};

describe("商品 API", () => {
  it("listProducts 把查詢條件放進網址，回傳後端的資料", async () => {
    const { fetch, requests } = fakeFetch(() => json(200, page));
    const client = createApiClient({ baseUrl: BASE, fetch });

    const result = await listProducts({ q: "tee", sort: "price_asc", page: 1, size: 10 }, client);

    expect(result).toEqual(page);
    const url = new URL(requests[0].url);
    expect(url.origin + url.pathname).toBe(`${BASE}/products`);
    expect(Object.fromEntries(url.searchParams)).toEqual({ q: "tee", sort: "price_asc", page: "1", size: "10" });
    expect(requests[0].method).toBe("GET");
  });

  it("getProduct 把 slug 放進路徑", async () => {
    const { fetch, requests } = fakeFetch(() => json(200, { id: 1, slug: "black-tee" }));
    const client = createApiClient({ baseUrl: BASE, fetch });

    await getProduct("black-tee", client);

    expect(requests[0].url).toBe(`${BASE}/products/black-tee`);
  });
});

describe("錯誤處理", () => {
  it("後端回 Problem 時丟出帶 code 的 ApiError", async () => {
    const problem = { type: "about:blank", title: "Not Found", status: 404, code: "NOT_FOUND", detail: "找不到商品 x" };
    const { fetch } = fakeFetch(() => json(404, problem, "application/problem+json"));
    const client = createApiClient({ baseUrl: BASE, fetch });

    const error = await getProduct("x", client).catch((e: unknown) => e);

    expect(isApiError(error, "NOT_FOUND")).toBe(true);
    expect(error).toMatchObject({ status: 404, code: "NOT_FOUND", message: "找不到商品 x" });
  });

  it("欄位驗證錯誤可以從 fieldErrors 取得", async () => {
    const problem = {
      title: "Bad Request",
      status: 400,
      code: "VALIDATION_FAILED",
      errors: [{ field: "size", message: "必須小於或等於 100" }],
    };
    const { fetch } = fakeFetch(() => json(400, problem, "application/problem+json"));
    const client = createApiClient({ baseUrl: BASE, fetch });

    const error = (await listProducts({ size: 101 }, client).catch((e: unknown) => e)) as ApiError;

    expect(error.fieldErrors).toEqual([{ field: "size", message: "必須小於或等於 100" }]);
  });

  it("回應不是 Problem 格式（例如代理伺服器的 HTML 錯誤頁）時，code 是 UNEXPECTED_RESPONSE", async () => {
    const { fetch } = fakeFetch(() => new Response("<html>Bad Gateway</html>", { status: 502 }));
    const client = createApiClient({ baseUrl: BASE, fetch });

    const error = await listProducts({}, client).catch((e: unknown) => e);

    expect(error).toMatchObject({ status: 502, code: "UNEXPECTED_RESPONSE" });
  });

  it("連不上後端時，code 是 NETWORK_ERROR", async () => {
    const { fetch } = fakeFetch(() => {
      throw new TypeError("fetch failed");
    });
    const client = createApiClient({ baseUrl: BASE, fetch });

    const error = await listProducts({}, client).catch((e: unknown) => e);

    expect(error).toMatchObject({ status: 0, code: "NETWORK_ERROR" });
    expect((error as ApiError).cause).toBeInstanceOf(TypeError);
  });
});

describe("CSRF", () => {
  const cookies = () => "theme=dark; XSRF-TOKEN=abc%3D123";

  it("會改資料的請求帶上 X-XSRF-TOKEN", async () => {
    const { fetch, requests } = fakeFetch(() => json(200, { items: [] }));
    const client = createApiClient({ baseUrl: BASE, fetch, getCookies: cookies });

    await client.POST("/cart/items", { body: { variantId: 1, quantity: 1 } });

    expect(requests[0].headers.get("X-XSRF-TOKEN")).toBe("abc=123");
  });

  it("GET 不需要帶", async () => {
    const { fetch, requests } = fakeFetch(() => json(200, page));
    const client = createApiClient({ baseUrl: BASE, fetch, getCookies: cookies });

    await listProducts({}, client);

    expect(requests[0].headers.get("X-XSRF-TOKEN")).toBeNull();
  });

  it("readCookie 找不到時回 undefined", () => {
    expect(readCookie("a=1; b=2", "XSRF-TOKEN")).toBeUndefined();
    expect(readCookie("", "XSRF-TOKEN")).toBeUndefined();
  });
});
