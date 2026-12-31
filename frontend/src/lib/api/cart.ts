import { api, unwrap } from "./client";
import type { components } from "./schema";

export type Cart = components["schemas"]["Cart"];
export type CartItem = components["schemas"]["CartItem"];
export type CartItemInput = components["schemas"]["CartItemInput"];

// 會員購物車 API（#10）。都要登入，沒登入丟 UNAUTHENTICATED。
// 畫面不要直接用，改用 `@/lib/cart` 的 useCart()：它會依登入狀態自動用會員購物車或訪客購物車。

/** 取得購物車（GET /cart）。價格、庫存是即時的 */
export function getCart(client = api): Promise<Cart> {
  return unwrap(client.GET("/cart", { cache: "no-store" }));
}

/** 加入購物車（POST /cart/items），同規格數量相加。錯誤：OUT_OF_STOCK、NOT_FOUND、VALIDATION_FAILED（超過 99） */
export function addCartItem(body: CartItemInput, client = api): Promise<Cart> {
  return unwrap(client.POST("/cart/items", { body }));
}

/** 把數量改成指定值（PUT /cart/items/{variantId}）。錯誤：OUT_OF_STOCK、NOT_FOUND */
export function setCartItemQuantity(variantId: number, quantity: number, client = api): Promise<Cart> {
  return unwrap(client.PUT("/cart/items/{variantId}", { params: { path: { variantId } }, body: { quantity } }));
}

/** 移除品項（DELETE /cart/items/{variantId}），本來就不在也成功 */
export function removeCartItem(variantId: number, client = api): Promise<Cart> {
  return unwrap(client.DELETE("/cart/items/{variantId}", { params: { path: { variantId } } }));
}

/** 登入後合併訪客購物車（POST /cart/merge），最多 50 筆。超過庫存調降、下架的略過 */
export function mergeCart(items: CartItemInput[], client = api): Promise<Cart> {
  return unwrap(client.POST("/cart/merge", { body: { items } }));
}
