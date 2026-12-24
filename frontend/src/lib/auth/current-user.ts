import { getMe, type User } from "../api/auth";
import { api } from "../api/client";
import { isApiError } from "../api/errors";
import { SESSION_COOKIE } from "./paths";

/**
 * 在伺服器上，用瀏覽器送來的 SESSION cookie 問後端「這是誰」。
 *
 * 伺服器打後端時不會自動帶瀏覽器的 cookie，要自己放進 Cookie header。
 * 只轉帶 SESSION，其他 cookie（例如分析工具的）不需要給後端。
 *
 * @returns 會員資料；沒有 cookie、session 過期或被登出時回 null。後端掛掉等其他錯誤照樣丟出。
 */
export async function fetchCurrentUser(sessionId: string | undefined, client = api): Promise<User | null> {
  if (!sessionId) {
    return null;
  }
  try {
    return await getMe(client, { headers: { Cookie: `${SESSION_COOKIE}=${sessionId}` } });
  } catch (error) {
    if (isApiError(error, "UNAUTHENTICATED")) {
      return null;
    }
    throw error;
  }
}
