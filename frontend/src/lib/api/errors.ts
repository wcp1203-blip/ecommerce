import type { components } from "./schema";

/** 後端的錯誤格式（openapi.yaml 的 Problem，RFC 9457） */
export type Problem = components["schemas"]["Problem"];

/** 欄位驗證錯誤（code = VALIDATION_FAILED 時才有） */
export type FieldError = NonNullable<Problem["errors"]>[number];

/**
 * 前端自己產生的錯誤代碼，後端不會回這兩種：
 * - NETWORK_ERROR：請求沒送到後端（斷網、後端沒開），status = 0
 * - UNEXPECTED_RESPONSE：有回應但不是 Problem 格式（例如中間的代理伺服器回了 HTML 錯誤頁）
 */
export const NETWORK_ERROR = "NETWORK_ERROR";
export const UNEXPECTED_RESPONSE = "UNEXPECTED_RESPONSE";

/**
 * 呼叫 API 失敗時丟出的錯誤。畫面要判斷錯誤種類時看 `code`，不要看 `message` 文字。
 *
 * @example
 * try {
 *   await addCartItem(...);
 * } catch (e) {
 *   if (isApiError(e, "OUT_OF_STOCK")) { 顯示「庫存不足」 }
 *   else throw e;
 * }
 */
export class ApiError extends Error {
  /** HTTP 狀態碼；NETWORK_ERROR 時是 0 */
  readonly status: number;
  /** 機器判斷用的錯誤代碼，例如 NOT_FOUND、OUT_OF_STOCK */
  readonly code: string;
  /** 後端回的完整內容，需要 items（庫存不足的品項）等額外欄位時用 */
  readonly problem: Problem;
  /** 429（RATE_LIMITED）時，要等幾秒才能再試（header Retry-After）；其他錯誤是 undefined */
  readonly retryAfterSeconds?: number;

  constructor(problem: Problem, options?: { cause?: unknown; retryAfterSeconds?: number }) {
    super(problem.detail ?? problem.title, options);
    this.name = "ApiError";
    this.status = problem.status;
    this.code = problem.code;
    this.problem = problem;
    this.retryAfterSeconds = options?.retryAfterSeconds;
  }

  /** 每個欄位的驗證錯誤，沒有時是空陣列 */
  get fieldErrors(): FieldError[] {
    return this.problem.errors ?? [];
  }
}

/** 是不是 ApiError；有給 code 的話還要代碼相同 */
export function isApiError(error: unknown, code?: string): error is ApiError {
  return error instanceof ApiError && (code === undefined || error.code === code);
}

/** 把失敗的回應轉成 ApiError；body 是已經解析過的 JSON（解析失敗時是 undefined） */
export function toApiError(response: Response, body: unknown): ApiError {
  if (isProblem(body)) {
    return new ApiError(body, { retryAfterSeconds: retryAfter(response) });
  }
  return new ApiError({
    type: "about:blank",
    title: response.statusText || "Error",
    status: response.status,
    code: UNEXPECTED_RESPONSE,
    detail: "伺服器回應格式不正確，請稍後再試",
  });
}

/** 請求根本沒送到後端時用 */
export function networkError(cause: unknown): ApiError {
  return new ApiError(
    {
      type: "about:blank",
      title: "Network Error",
      status: 0,
      code: NETWORK_ERROR,
      detail: "無法連線到伺服器，請檢查網路後再試",
    },
    { cause },
  );
}

/** 後端的 Retry-After 一定是秒數（不會是日期），不是正整數就當作沒有 */
function retryAfter(response: Response): number | undefined {
  const value = response.headers.get("Retry-After");
  if (value === null || !/^\d+$/.test(value.trim())) {
    return undefined;
  }
  return Number(value.trim());
}

function isProblem(body: unknown): body is Problem {
  if (typeof body !== "object" || body === null) {
    return false;
  }
  const { status, code } = body as Record<string, unknown>;
  return typeof status === "number" && typeof code === "string";
}
