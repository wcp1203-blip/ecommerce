"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";

import * as cartApi from "../api/cart";
import type { Cart } from "../api/cart";
import { isApiError } from "../api/errors";
import { getProduct, type ProductDetail, type ProductVariant } from "../api/products";
import { useAuth } from "../auth/context";
import {
  addGuestItem,
  GUEST_CART_STORAGE_KEY,
  loadGuestCart,
  removeGuestItem,
  saveGuestCart,
  setGuestQuantity,
  toGuestCart,
  toMergeItems,
  type GuestCartLine,
} from "./guest-cart";

const EMPTY: Cart = { items: [], subtotal: 0 };

export type CartContextValue = {
  /** 購物車內容；還在讀取時是 null */
  cart: Cart | null;
  /** 商品總件數（header 的購物車小圖示用）；讀取中是 0 */
  itemCount: number;
  /** 正在用會員購物車（已登入）還是訪客購物車 */
  mode: "member" | "guest";
  /**
   * 加入購物車，同規格數量相加。要傳整個商品（訪客購物車要存名稱、圖片）。
   * 失敗丟 ApiError：OUT_OF_STOCK（`problem.items[0].available`）、VALIDATION_FAILED（超過 99）、NOT_FOUND
   */
  addItem: (product: ProductDetail, variant: ProductVariant, quantity: number) => Promise<void>;
  /** 把數量改成指定值。失敗丟 ApiError：OUT_OF_STOCK、NOT_FOUND */
  setQuantity: (variantId: number, quantity: number) => Promise<void>;
  /** 移除品項 */
  removeItem: (variantId: number) => Promise<void>;
  /** 重新讀一次（例如下單成功後，後端已清空購物車） */
  refresh: () => Promise<void>;
};

const CartContext = createContext<CartContextValue | null>(null);

/**
 * 購物車狀態（#55）。放在 app/layout.tsx 的 <AuthProvider> 裡面。
 *
 * - 沒登入：用 localStorage 的訪客購物車，顯示前用 GET /products/{slug} 更新價格和庫存
 * - 登入：用會員購物車（後端）。剛登入時如果訪客購物車有東西，先呼叫 POST /cart/merge 合併，再清掉 localStorage
 * - 登出：回到訪客購物車（合併時已清空，所以是空的）
 *
 * 畫面用 useCart()，不用管現在是哪一種。
 */
export function CartProvider({ children }: { children: ReactNode }) {
  const { status } = useAuth();
  const [cart, setCart] = useState<Cart | null>(null);
  const mode = status === "authenticated" ? "member" : "guest";
  // 已經查過的商品資料（訪客購物車用），避免每次改數量都重新查
  const products = useRef(new Map<string, ProductDetail | null>());
  // 每次重新讀取加 1。比較晚回來的舊請求（例如登入狀態剛變）不要蓋掉新的結果
  const loadId = useRef(0);

  const showGuest = useCallback(async (lines: GuestCartLine[]) => {
    setCart(toGuestCart(lines, products.current));
    const missing = [...new Set(lines.map((l) => l.productSlug))].filter((slug) => !products.current.has(slug));
    if (missing.length === 0) {
      return;
    }
    await Promise.all(
      missing.map(async (slug) => {
        try {
          products.current.set(slug, await getProduct(slug));
        } catch (error) {
          if (isApiError(error, "NOT_FOUND")) {
            products.current.set(slug, null); // 已下架
          }
          // 其他錯誤（例如斷網）：先不記，用快照顯示，下次再查
        }
      }),
    );
    setCart(toGuestCart(loadGuestCart(), products.current));
  }, []);

  const load = useCallback(async () => {
    if (status === "loading") {
      return;
    }
    const id = ++loadId.current;
    const show = (next: Cart) => {
      if (id === loadId.current) {
        setCart(next);
      }
    };
    if (status === "anonymous") {
      products.current.clear();
      await showGuest(loadGuestCart());
      return;
    }
    // 已登入：訪客購物車有東西就先合併。
    // 先清掉 localStorage 再送出：另一個分頁同時登入時不會再合併一次（數量會變兩倍）。
    // 合併失敗（例如斷網）時放回去，下次再合併
    const guest = loadGuestCart();
    if (guest.length === 0) {
      show(await cartApi.getCart());
      return;
    }
    saveGuestCart([]);
    try {
      show(await cartApi.mergeCart(toMergeItems(guest)));
    } catch (error) {
      if (!isApiError(error) || error.status !== 400) {
        saveGuestCart([...guest, ...loadGuestCart()]);
      }
      // 400 是資料格式有問題，放回去也會一直失敗，就不放回去了
      show(await cartApi.getCart());
    }
  }, [status, showGuest]);

  useEffect(() => {
    load().catch((error) => {
      console.warn("無法讀取購物車", error);
      setCart(EMPTY);
    });
  }, [load]);

  // 其他分頁改了訪客購物車：這個分頁也更新
  useEffect(() => {
    if (mode !== "guest") {
      return;
    }
    const onStorage = (event: StorageEvent) => {
      if (event.key === GUEST_CART_STORAGE_KEY || event.key === null) {
        void showGuest(loadGuestCart());
      }
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
  }, [mode, showGuest]);

  const addItem = useCallback(
    async (product: ProductDetail, variant: ProductVariant, quantity: number) => {
      if (mode === "member") {
        setCart(await cartApi.addCartItem({ variantId: variant.id, quantity }));
        return;
      }
      const lines = addGuestItem(loadGuestCart(), product, variant, quantity);
      saveGuestCart(lines);
      products.current.set(product.slug, product); // 剛從商品頁拿到的，就是最新的
      setCart(toGuestCart(lines, products.current));
    },
    [mode],
  );

  const setQuantity = useCallback(
    async (variantId: number, quantity: number) => {
      if (mode === "member") {
        setCart(await cartApi.setCartItemQuantity(variantId, quantity));
        return;
      }
      const stock = cart?.items.find((i) => i.variantId === variantId)?.stock;
      const lines = setGuestQuantity(loadGuestCart(), variantId, quantity, stock);
      saveGuestCart(lines);
      setCart(toGuestCart(lines, products.current));
    },
    [mode, cart],
  );

  const removeItem = useCallback(
    async (variantId: number) => {
      if (mode === "member") {
        setCart(await cartApi.removeCartItem(variantId));
        return;
      }
      const lines = removeGuestItem(loadGuestCart(), variantId);
      saveGuestCart(lines);
      setCart(toGuestCart(lines, products.current));
    },
    [mode],
  );

  const value = useMemo<CartContextValue>(
    () => ({
      cart,
      itemCount: cart?.items.reduce((sum, i) => sum + i.quantity, 0) ?? 0,
      mode,
      addItem,
      setQuantity,
      removeItem,
      refresh: load,
    }),
    [cart, mode, addItem, setQuantity, removeItem, load],
  );

  return <CartContext value={value}>{children}</CartContext>;
}

/**
 * 取得購物車。
 *
 * @example
 * const { cart, addItem } = useCart();
 * try {
 *   await addItem(product, variant, 1);
 * } catch (e) {
 *   if (isApiError(e, "OUT_OF_STOCK")) 顯示「最多只能買 e.problem.items?.[0].available 件」
 * }
 */
export function useCart(): CartContextValue {
  const value = useContext(CartContext);
  if (!value) {
    throw new Error("useCart() 要在 <CartProvider> 裡面用（放在 app/layout.tsx 的 <AuthProvider> 裡）");
  }
  return value;
}
