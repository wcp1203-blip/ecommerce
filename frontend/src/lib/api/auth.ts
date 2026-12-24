import { api, unwrap } from "./client";
import type { components } from "./schema";

export type User = components["schemas"]["User"];
export type Role = User["role"];
export type LoginRequest = components["schemas"]["LoginRequest"];
export type RegisterRequest = components["schemas"]["RegisterRequest"];

/**
 * 目前登入的會員（GET /me）。沒登入或 session 過期時丟出 code = UNAUTHENTICATED 的 ApiError。
 *
 * 畫面不要直接用這個判斷登入，改用 `@/lib/auth`：
 * Client Component 用 `useAuth()`，Server Component 用 `getCurrentUser()`。
 */
export function getMe(client = api, init?: { headers?: Record<string, string> }): Promise<User> {
  return unwrap(client.GET("/me", { headers: init?.headers, cache: "no-store" }));
}

/**
 * 登入（POST /auth/login）。成功後後端發新的 SESSION cookie，回傳會員資料。
 *
 * 錯誤：
 * - INVALID_CREDENTIALS：Email 或密碼錯（不會說是哪一個錯）
 * - RATE_LIMITED：失敗太多次，`error.retryAfterSeconds` 秒後才能再試
 * - VALIDATION_FAILED：欄位沒填
 */
export function login(body: LoginRequest, client = api): Promise<User> {
  return unwrap(client.POST("/auth/login", { body }));
}

/**
 * 註冊（POST /auth/register），成功後直接是登入狀態。
 *
 * 錯誤：EMAIL_TAKEN、VALIDATION_FAILED（看 `error.fieldErrors`）、RATE_LIMITED
 */
export function register(body: RegisterRequest, client = api): Promise<User> {
  return unwrap(client.POST("/auth/register", { body }));
}

/** 登出（POST /auth/logout）。沒登入也會成功（204）。 */
export async function logout(client = api): Promise<void> {
  await unwrap(client.POST("/auth/logout"));
}
