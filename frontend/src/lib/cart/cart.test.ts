import { describe, expect, it } from "vitest";

import { isApiError } from "../api/errors";
import type { ProductDetail, ProductVariant } from "../api/products";
import {
  addGuestItem,
  loadGuestCart,
  MAX_LINES,
  removeGuestItem,
  saveGuestCart,
  setGuestQuantity,
  toGuestCart,
  toMergeItems,
  type GuestCartLine,
} from "./guest-cart";

/** 測試環境沒有 localStorage，自己做一個 */
function memoryStorage(): Storage {
  const data = new Map<string, string>();
  return {
    get length() {
      return data.size;
    },
    clear: () => data.clear(),
    getItem: (key) => data.get(key) ?? null,
    key: (index) => [...data.keys()][index] ?? null,
    removeItem: (key) => void data.delete(key),
    setItem: (key, value) => void data.set(key, String(value)),
  };
}

function variant(id: number, price: number, stock: number): ProductVariant {
  return { id, sku: `TEE-${id}`, name: `M-${id}`, price, stock };
}

function product(slug: string, variants: ProductVariant[], imageUrl?: string): ProductDetail {
  return {
    id: 1,
    slug,
    name: "黑色 T 恤",
    description: "",
    images: imageUrl ? [{ url: imageUrl, alt: "", sortOrder: 0 } as ProductDetail["images"][number]] : [],
    variants,
  };
}

/** 呼叫 fn，回傳它丟出的錯誤 */
function errorOf(fn: () => unknown): unknown {
  try {
    fn();
  } catch (e) {
    return e;
  }
  throw new Error("應該要丟出錯誤");
}

const v1 = variant(1, 390, 10);
const tee = product("black-tee", [v1, variant(2, 450, 0)], "https://img.example/tee.jpg");

describe("addGuestItem：加入訪客購物車", () => {
  it("存商品快照，同規格數量相加", () => {
    let lines = addGuestItem([], tee, v1, 2);
    expect(lines).toEqual([
      {
        variantId: 1,
        quantity: 2,
        productSlug: "black-tee",
        productName: "黑色 T 恤",
        variantName: "M-1",
        sku: "TEE-1",
        unitPrice: 390,
        imageUrl: "https://img.example/tee.jpg",
      },
    ]);
    lines = addGuestItem(lines, tee, v1, 3);
    expect(lines).toHaveLength(1);
    expect(lines[0].quantity).toBe(5);
  });

  it("超過庫存、售完 → OUT_OF_STOCK，和後端一樣有 available", () => {
    const lines = addGuestItem([], tee, v1, 8);
    const e = errorOf(() => addGuestItem(lines, tee, v1, 3));
    expect(isApiError(e, "OUT_OF_STOCK")).toBe(true);
    expect(isApiError(e) && e.problem.items).toEqual([{ variantId: 1, available: 10 }]);

    expect(isApiError(errorOf(() => addGuestItem([], tee, tee.variants[1], 1)), "OUT_OF_STOCK")).toBe(true);
  });

  it("數量要是 1～99，相加也不能超過 99", () => {
    const big = product("big", [variant(9, 1, 1000)]);
    for (const q of [0, -1, 100, 1.5]) {
      expect(isApiError(errorOf(() => addGuestItem([], big, big.variants[0], q)), "VALIDATION_FAILED")).toBe(true);
    }
    const lines = addGuestItem([], big, big.variants[0], 60);
    expect(isApiError(errorOf(() => addGuestItem(lines, big, big.variants[0], 40)), "VALIDATION_FAILED")).toBe(true);
  });

  it(`最多 ${MAX_LINES} 種商品（合併 API 的上限）`, () => {
    let lines: GuestCartLine[] = [];
    for (let i = 1; i <= MAX_LINES; i++) {
      lines = addGuestItem(lines, product(`p-${i}`, [variant(i, 1, 5)]), variant(i, 1, 5), 1);
    }
    const extra = product("extra", [variant(999, 1, 5)]);
    expect(isApiError(errorOf(() => addGuestItem(lines, extra, extra.variants[0], 1)), "VALIDATION_FAILED")).toBe(true);
    // 已經在購物車裡的還是可以加數量
    expect(addGuestItem(lines, product("p-1", [variant(1, 1, 5)]), variant(1, 1, 5), 1)[0].quantity).toBe(2);
  });
});

describe("setGuestQuantity、removeGuestItem", () => {
  const lines = addGuestItem([], tee, v1, 2);

  it("改數量是直接設定，有給庫存時檢查", () => {
    expect(setGuestQuantity(lines, 1, 7)[0].quantity).toBe(7);
    expect(isApiError(errorOf(() => setGuestQuantity(lines, 1, 11, 10)), "OUT_OF_STOCK")).toBe(true);
    expect(isApiError(errorOf(() => setGuestQuantity(lines, 1, 0)), "VALIDATION_FAILED")).toBe(true);
    expect(isApiError(errorOf(() => setGuestQuantity(lines, 42, 1)), "NOT_FOUND")).toBe(true);
  });

  it("移除；不在購物車也沒關係", () => {
    expect(removeGuestItem(lines, 1)).toEqual([]);
    expect(removeGuestItem(lines, 42)).toEqual(lines);
  });
});

describe("toGuestCart：轉成和會員購物車一樣的格式", () => {
  const lines = addGuestItem(addGuestItem([], tee, v1, 2), product("hat", [variant(5, 200, 3)]), variant(5, 200, 3), 3);

  it("還沒查商品：用快照顯示", () => {
    const cart = toGuestCart(lines, new Map());
    expect(cart.subtotal).toBe(390 * 2 + 200 * 3);
    expect(cart.items.map((i) => i.available)).toEqual([true, true]);
  });

  it("查到最新資料：用新價格、庫存不夠就 available = false", () => {
    const cart = toGuestCart(
      lines,
      new Map([
        ["black-tee", product("black-tee", [variant(1, 350, 10)])],
        ["hat", product("hat", [variant(5, 200, 2)])],
      ]),
    );
    expect(cart.items[0]).toMatchObject({ unitPrice: 350, lineTotal: 700, stock: 10, available: true, imageUrl: null });
    expect(cart.items[1]).toMatchObject({ stock: 2, available: false });
    expect(cart.subtotal).toBe(700 + 600);
  });

  it("商品下架或規格停用：available = false", () => {
    const cart = toGuestCart(
      lines,
      new Map<string, ProductDetail | null>([
        ["black-tee", null],
        ["hat", product("hat", [variant(6, 200, 9)])],
      ]),
    );
    expect(cart.items.map((i) => [i.available, i.stock])).toEqual([
      [false, 0],
      [false, 0],
    ]);
  });

  it("合併 API 只送 variantId 和數量", () => {
    expect(toMergeItems(lines)).toEqual([
      { variantId: 1, quantity: 2 },
      { variantId: 5, quantity: 3 },
    ]);
  });
});

describe("loadGuestCart、saveGuestCart：存在 localStorage", () => {
  it("存了讀得回來；清空時刪掉 key", () => {
    const storage = memoryStorage();
    const lines = addGuestItem([], tee, v1, 2);
    saveGuestCart(lines, storage);
    expect(loadGuestCart(storage)).toEqual(lines);
    saveGuestCart([], storage);
    expect(storage.length).toBe(0);
  });

  it("被改壞的資料丟掉，不會讓頁面壞掉", () => {
    const storage = memoryStorage();
    const good = addGuestItem([], tee, v1, 2)[0];
    storage.setItem(
      "flover.cart.guest",
      JSON.stringify([
        good,
        { ...good }, // 重複的規格
        { ...good, variantId: 2, quantity: 0 },
        { ...good, variantId: 3, quantity: 100 },
        { ...good, variantId: 4, unitPrice: -1 },
        { ...good, variantId: 5, productSlug: "../admin" },
        { ...good, variantId: 6, imageUrl: "javascript:alert(1)" },
        { ...good, variantId: 7, sku: 7 },
        "garbage",
        null,
      ]),
    );
    expect(loadGuestCart(storage)).toEqual([good]);

    storage.setItem("flover.cart.guest", "{not json");
    expect(loadGuestCart(storage)).toEqual([]);
    storage.setItem("flover.cart.guest", '{"a": 1}');
    expect(loadGuestCart(storage)).toEqual([]);
  });

  it("存不了（無痕模式、空間滿）不會丟錯誤", () => {
    const broken = { ...memoryStorage(), setItem: () => { throw new Error("QuotaExceeded"); } } as Storage;
    expect(() => saveGuestCart(addGuestItem([], tee, v1, 1), broken)).not.toThrow();
  });
});
