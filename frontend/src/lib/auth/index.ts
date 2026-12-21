// Client Component 和一般程式從這裡匯入：import { useAuth, loginHref } from "@/lib/auth";
// Server Component 要用 getCurrentUser / requireUser / requireAdmin 時，從 "@/lib/auth/server" 匯入。
export { AuthProvider, useAuth } from "./context";
export type { AuthContextValue, AuthStatus } from "./context";
export { isProtectedPath, LOGIN_PATH, loginHref, PROTECTED_PREFIXES, safeNextPath } from "./paths";
