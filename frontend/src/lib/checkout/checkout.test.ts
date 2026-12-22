import { describe, expect, it } from "vitest";

import { readStoreFromSearchParams, storeLabel, storeToSearchParams, toShippingInput } from "./cvs-store";
import { clearCheckoutDraft, loadCheckoutDraft, saveCheckoutDraft } from "./draft";

const q = (s: string) => new URLSearchParams(s);

describe("readStoreFromSearchParams：讀選完門市導回來的網址", () => {
  it("全家：有名稱和地址", () => {
    // 後端 cvs-map-reply 實際產生的格式（空白是 +）
    const params = q("method=CVS_FAMILY&storeId=002816&storeName=%E6%9D%BF%E6%A9%8B%E6%9D%BF%E8%BE%B2%E5%BA%97&storeAddress=%E6%96%B0%E5%8C%97%E5%B8%82+1%E8%99%9F");

    expect(readStoreFromSearchParams(params)).toEqual({
      method: "CVS_FAMILY",
      id: "002816",
      name: "板橋板農店",
      address: "新北市 1號",
    });
  });

  it("沒有名稱、地址時只有代號", () => {
    expect(readStoreFromSearchParams(q("method=CVS_711&storeId=131386"))).toEqual({
      method: "CVS_711",
      id: "131386",
      name: undefined,
      address: undefined,
    });
  });

  it.each([
    ["沒有參數", ""],
    ["OK 超商（暫停服務）", "method=CVS_OK&storeId=1328"],
    ["不認得的超商", "method=HOME&storeId=1"],
    ["門市代號太長", "method=CVS_711&storeId=1234567"],
    ["門市代號有符號", "method=CVS_711&storeId=%3Cb%3E"],
    ["沒有門市代號", "method=CVS_711"],
  ])("%s → null", (_, query) => {
    expect(readStoreFromSearchParams(q(query))).toBeNull();
  });

  it("名稱裡的 HTML 原樣保留成文字（畫面用 React 顯示，不會變成 HTML）", () => {
    const store = readStoreFromSearchParams(q("method=CVS_HILIFE&storeId=4466&storeName=%3Cimg+src%3Dx+onerror%3Dalert(1)%3E"));

    expect(store?.name).toBe("<img src=x onerror=alert(1)>");
  });

  it("去掉控制字元、截短過長的名稱", () => {
    const store = readStoreFromSearchParams(q(`method=CVS_FAMILY&storeId=1&storeName=${"店".repeat(80)}%0A&storeAddress=%20%20`));

    expect(store?.name).toBe("店".repeat(50));
    expect(store?.address).toBeUndefined();
  });

  it("storeToSearchParams 轉回去再讀一次結果相同", () => {
    const store = { method: "CVS_FAMILY" as const, id: "002816", name: "板橋板農店", address: "新北市" };

    expect(readStoreFromSearchParams(storeToSearchParams(store))).toEqual(store);
  });
});

describe("顯示與建立訂單", () => {
  it("storeLabel 有名稱顯示名稱，沒有就顯示代號", () => {
    expect(storeLabel({ method: "CVS_FAMILY", id: "002816", name: "板橋板農店" })).toBe("全家 板橋板農店");
    expect(storeLabel({ method: "CVS_711", id: "131386" })).toBe("7-ELEVEN 門市代號 131386");
  });

  it("toShippingInput 沒有名稱地址時送空字串", () => {
    expect(toShippingInput({ method: "CVS_711", id: "131386" })).toEqual({
      method: "CVS_711",
      store: { id: "131386", name: "", address: "" },
    });
  });
});

/** 測試環境沒有 sessionStorage，自己做一個 */
function memoryStorage(): Storage {
  const data = new Map<string, string>();
  return {
    get length() {
      return data.size;
    },
    clear: () => data.clear(),
    getItem: (k) => data.get(k) ?? null,
    key: (i) => [...data.keys()][i] ?? null,
    removeItem: (k) => void data.delete(k),
    setItem: (k, v) => void data.set(k, v),
  };
}

describe("結帳草稿", () => {
  const draft = {
    recipient: { name: "王小明", phone: "0912345678", email: "a@example.com" },
    store: { method: "CVS_FAMILY" as const, id: "002816" },
  };

  it("存了可以讀回來，清掉後是空的", () => {
    const storage = memoryStorage();

    saveCheckoutDraft(draft, storage, 1_000);
    expect(loadCheckoutDraft(storage, 2_000)).toEqual(draft);

    clearCheckoutDraft(storage);
    expect(loadCheckoutDraft(storage, 2_000)).toEqual({});
  });

  it("超過 30 分鐘的草稿不用，並且刪掉", () => {
    const storage = memoryStorage();
    saveCheckoutDraft(draft, storage, 0);

    expect(loadCheckoutDraft(storage, 31 * 60 * 1000)).toEqual({});
    expect(storage.length).toBe(0);
  });

  it("內容壞掉時當作沒有草稿", () => {
    const storage = memoryStorage();
    storage.setItem("flover.checkout.draft", "{not json");

    expect(loadCheckoutDraft(storage)).toEqual({});
  });
});
