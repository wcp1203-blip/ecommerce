"use client";

import { useRouter } from "next/navigation";
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";

import * as authApi from "../api/auth";
import type { LoginRequest, RegisterRequest, User } from "../api/auth";
import { isApiError } from "../api/errors";
import { isProtectedPath } from "./paths";

/**
 * - loading：還在問後端（第一次打開頁面時）
 * - authenticated：已登入，user 有值
 * - anonymous：沒登入
 */
export type AuthStatus = "loading" | "authenticated" | "anonymous";

export type AuthContextValue = {
  status: AuthStatus;
  /** 已登入時是會員資料，其他時候是 null */
  user: User | null;
  isAdmin: boolean;
  /** 登入。失敗時丟出 ApiError（INVALID_CREDENTIALS、RATE_LIMITED…），畫面自己顯示訊息 */
  login: (input: LoginRequest) => Promise<User>;
  /** 註冊，成功後直接是登入狀態。失敗時丟出 ApiError（EMAIL_TAKEN、VALIDATION_FAILED…） */
  register: (input: RegisterRequest) => Promise<User>;
  /** 登出。在要登入的頁面登出時會回首頁 */
  logout: () => Promise<void>;
  /** 重新問後端一次（例如改完會員資料） */
  refresh: () => Promise<void>;
};

const AuthContext = createContext<AuthContextValue | null>(null);

/**
 * 放在 app/layout.tsx，讓所有 Client Component 都能用 useAuth()。
 * 打開網站時呼叫一次 GET /me 判斷有沒有登入。
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const router = useRouter();
  const [user, setUser] = useState<User | null>(null);
  const [status, setStatus] = useState<AuthStatus>("loading");

  const signedIn = useCallback((next: User | null) => {
    setUser(next);
    setStatus(next ? "authenticated" : "anonymous");
  }, []);

  const refresh = useCallback(async () => {
    signedIn(await currentUserOrNull());
  }, [signedIn]);

  useEffect(() => {
    let cancelled = false;
    currentUserOrNull().then((me) => {
      if (!cancelled) {
        signedIn(me);
      }
    });
    return () => {
      cancelled = true;
    };
  }, [signedIn]);

  const login = useCallback(
    async (input: LoginRequest) => {
      const me = await authApi.login(input);
      signedIn(me);
      // Server Component（例如 header 的會員名稱、要登入的頁面）重新算一次
      router.refresh();
      return me;
    },
    [router, signedIn],
  );

  const register = useCallback(
    async (input: RegisterRequest) => {
      const me = await authApi.register(input);
      signedIn(me);
      router.refresh();
      return me;
    },
    [router, signedIn],
  );

  const logout = useCallback(async () => {
    await authApi.logout();
    signedIn(null);
    // 不用 usePathname()：放在根 layout 的元件用它，動態路由（/products/[slug]）會被要求包 Suspense
    if (isProtectedPath(window.location.pathname)) {
      router.replace("/");
    } else {
      router.refresh();
    }
  }, [router, signedIn]);

  const value = useMemo<AuthContextValue>(
    () => ({ status, user, isAdmin: user?.role === "ADMIN", login, register, logout, refresh }),
    [status, user, login, register, logout, refresh],
  );

  return <AuthContext value={value}>{children}</AuthContext>;
}

/**
 * Client Component 取得登入狀態。
 *
 * @example
 * const { status, user, logout } = useAuth();
 * if (status === "loading") return null;
 * return user ? <button onClick={logout}>登出 {user.name}</button> : <Link href="/login">登入</Link>;
 */
export function useAuth(): AuthContextValue {
  const value = useContext(AuthContext);
  if (!value) {
    throw new Error("useAuth() 要在 <AuthProvider> 裡面用（放在 app/layout.tsx）");
  }
  return value;
}

/** 沒登入回 null；連不上後端也當作沒登入（畫面顯示「登入」，真的要用時後端會再擋） */
async function currentUserOrNull(): Promise<User | null> {
  try {
    return await authApi.getMe();
  } catch (error) {
    if (!isApiError(error, "UNAUTHENTICATED")) {
      console.warn("無法取得登入狀態", error);
    }
    return null;
  }
}
