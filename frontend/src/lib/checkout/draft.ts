import type { SelectedStore } from "./cvs-store";

/**
 * 結帳頁的草稿：去綠界選門市會離開本站，回來時要把客人填到一半的資料放回去。
 *
 * 存在 sessionStorage（只在這個分頁、關掉就清掉），不用 localStorage：
 * 收件人姓名、電話、Email 是個資，不要留在共用電腦上。超過 30 分鐘的草稿不用。
 */
export type CheckoutDraft = {
  recipient?: { name?: string; phone?: string; email?: string };
  store?: SelectedStore;
};

const KEY = "flover.checkout.draft";
const MAX_AGE_MS = 30 * 60 * 1000;

type Stored = { savedAt: number; draft: CheckoutDraft };

export function saveCheckoutDraft(draft: CheckoutDraft, storage: Storage = sessionStorage, now = Date.now()): void {
  try {
    storage.setItem(KEY, JSON.stringify({ savedAt: now, draft } satisfies Stored));
  } catch {
    // 無痕模式或空間滿了：存不了就算了，回來時重填
  }
}

export function loadCheckoutDraft(storage: Storage = sessionStorage, now = Date.now()): CheckoutDraft {
  try {
    const raw = storage.getItem(KEY);
    if (!raw) {
      return {};
    }
    const stored = JSON.parse(raw) as Partial<Stored>;
    if (typeof stored.savedAt !== "number" || now - stored.savedAt > MAX_AGE_MS || typeof stored.draft !== "object") {
      storage.removeItem(KEY);
      return {};
    }
    return stored.draft ?? {};
  } catch {
    return {};
  }
}

/** 訂單建立成功後呼叫，不要讓下一次結帳帶到舊資料 */
export function clearCheckoutDraft(storage: Storage = sessionStorage): void {
  try {
    storage.removeItem(KEY);
  } catch {
    // 忽略
  }
}
