"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";

import { isApiError } from "@/lib/api";
import { safeNextPath, useAuth } from "@/lib/auth";

/**
 * 登入表單：邏輯（送出、錯誤訊息、登入後回到原本的頁面）已經做好，
 * 外觀是暫時的，shy 做畫面時（#66）直接改 className 或換掉 JSX 就好。
 */
export function LoginForm() {
  const router = useRouter();
  const searchParams = useSearchParams();
  const next = safeNextPath(searchParams.get("next"));
  const { status, login } = useAuth();
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  // 已經登入的人打開登入頁，直接帶去要去的地方
  useEffect(() => {
    if (status === "authenticated") {
      router.replace(next);
    }
  }, [status, next, router]);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setSubmitting(true);
    setError(null);
    try {
      await login({ email: String(form.get("email") ?? ""), password: String(form.get("password") ?? "") });
      router.replace(next);
    } catch (e) {
      setError(loginErrorMessage(e));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <form onSubmit={onSubmit} className="flex w-full max-w-sm flex-col gap-4">
      <label className="flex flex-col gap-1">
        Email
        <input name="email" type="email" autoComplete="email" required className="rounded border px-3 py-2" />
      </label>
      <label className="flex flex-col gap-1">
        密碼
        <input
          name="password"
          type="password"
          autoComplete="current-password"
          required
          className="rounded border px-3 py-2"
        />
      </label>
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
      <button type="submit" disabled={submitting} className="rounded bg-black px-4 py-2 text-white disabled:opacity-50">
        {submitting ? "登入中…" : "登入"}
      </button>
    </form>
  );
}

/** 把登入失敗的 ApiError 轉成給使用者看的文字 */
export function loginErrorMessage(error: unknown): string {
  if (isApiError(error, "INVALID_CREDENTIALS")) {
    return "Email 或密碼錯誤";
  }
  if (isApiError(error, "RATE_LIMITED")) {
    const minutes = Math.max(1, Math.ceil((error.retryAfterSeconds ?? 60) / 60));
    return `嘗試太多次，請 ${minutes} 分鐘後再試`;
  }
  if (isApiError(error, "VALIDATION_FAILED")) {
    return "請填寫 Email 和密碼";
  }
  if (isApiError(error)) {
    return error.message;
  }
  return "登入失敗，請稍後再試";
}
