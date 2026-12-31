import type { Cart, CartItem, CartItemInput } from "../api/cart";
import { ApiError } from "../api/errors";
import type { ProductDetail, ProductVariant } from "../api/products";

/**
 * 訪客購物車（沒登入時，#55）：存在瀏覽器的 localStorage，登入後合併進會員購物車。
 *
 * 為什麼用 localStorage（不是 sessionStorage）：關掉分頁、隔天再來購物車還在，和大部分購物網站一樣。
 * 裡面只有商品資料，沒有個資，放在共用電腦上也沒關係（結帳的收件人資料才用 sessionStorage，見 checkout/draft.ts）。
 *
 * 除了 variantId 和數量，也存加入當下的商品名稱、價格等「快照」，畫面才有東西可以馬上顯示；
 * 顯示前會用 GET /products/{slug} 重新查一次價格和庫存（{@link toGuestCart}），結帳時一律以後端價格為準。
 */
export type GuestCartLine = {
  variantId: number;
  quantity: number;
  productSlug: string;
  productName: string;
  variantName: string;
  sku: string;
  unitPrice: number;
  imageUrl: string | null;
};

/** 每個品項最多 99 件（openapi.yaml 的 Quantity） */
export const MAX_QUANTITY = 99;
/** 最多 50 種商品：合併 API 一次最多收 50 筆 */
export const MAX_LINES = 50;

const KEY = "flover.cart.guest";

/** 讀訪客購物車。格式不對的品項丟掉（存在瀏覽器裡，使用者可以自己改，不能完全相信） */
export function loadGuestCart(storage: Storage = localStorage): GuestCartLine[] {
  try {
    const raw = storage.getItem(KEY);
    if (!raw) {
      return [];
    }
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) {
      return [];
    }
    const seen = new Set<number>();
    return parsed.filter((line): line is GuestCartLine => {
      if (!isLine(line) || seen.has(line.variantId)) {
        return false;
      }
      seen.add(line.variantId);
      return true;
    }).slice(0, MAX_LINES);
  } catch {
    return [];
  }
}

export function saveGuestCart(lines: GuestCartLine[], storage: Storage = localStorage): void {
  try {
    if (lines.length === 0) {
      storage.removeItem(KEY);
    } else {
      storage.setItem(KEY, JSON.stringify(lines));
    }
  } catch {
    // 無痕模式或空間滿了：存不了就算了
  }
}

export function clearGuestCart(storage: Storage = localStorage): void {
  saveGuestCart([], storage);
}

/** 其他分頁改了訪客購物車時，`storage` 事件的 key 是這個 */
export const GUEST_CART_STORAGE_KEY = KEY;

/**
 * 加入（同規格數量相加），規則和後端 POST /cart/items 一樣，錯誤也丟同樣代碼的 ApiError，畫面不用分開處理：
 * - 相加超過 99 → VALIDATION_FAILED
 * - 超過庫存或售完 → OUT_OF_STOCK（`problem.items[0].available` 是最多能買幾件）
 * - 已經 50 種 → VALIDATION_FAILED
 */
export function addGuestItem(
  lines: GuestCartLine[],
  product: ProductDetail,
  variant: ProductVariant,
  quantity: number,
): GuestCartLine[] {
  checkQuantity(quantity);
  const existing = lines.find((line) => line.variantId === variant.id);
  const total = (existing?.quantity ?? 0) + quantity;
  if (total > MAX_QUANTITY) {
    throw localError(400, "VALIDATION_FAILED", `每個品項最多 ${MAX_QUANTITY} 件`, {
      errors: [{ field: "quantity", message: `購物車裡這個品項最多 ${MAX_QUANTITY} 件` }],
    });
  }
  checkStock(variant.id, variant.stock, total);
  const line: GuestCartLine = {
    variantId: variant.id,
    quantity: total,
    productSlug: product.slug,
    productName: product.name,
    variantName: variant.name,
    sku: variant.sku,
    unitPrice: variant.price,
    imageUrl: product.images[0]?.url ?? null,
  };
  if (existing) {
    return lines.map((l) => (l.variantId === variant.id ? line : l));
  }
  if (lines.length >= MAX_LINES) {
    throw localError(400, "VALIDATION_FAILED", `購物車最多 ${MAX_LINES} 種商品，請先登入或結帳`);
  }
  return [...lines, line];
}

/**
 * 改數量（直接設定，不是相加）。
 * @param stock 目前庫存（從 {@link toGuestCart} 算出來的 CartItem.stock）；不知道時不檢查，結帳時後端會再檢查
 */
export function setGuestQuantity(
  lines: GuestCartLine[],
  variantId: number,
  quantity: number,
  stock?: number,
): GuestCartLine[] {
  checkQuantity(quantity);
  if (!lines.some((line) => line.variantId === variantId)) {
    throw localError(404, "NOT_FOUND", "購物車裡沒有這個品項");
  }
  if (stock !== undefined) {
    checkStock(variantId, stock, quantity);
  }
  return lines.map((line) => (line.variantId === variantId ? { ...line, quantity } : line));
}

/** 移除；本來就不在也沒關係 */
export function removeGuestItem(lines: GuestCartLine[], variantId: number): GuestCartLine[] {
  return lines.filter((line) => line.variantId !== variantId);
}

/** 登入後呼叫合併 API 要送的內容 */
export function toMergeItems(lines: GuestCartLine[]): CartItemInput[] {
  return lines.slice(0, MAX_LINES).map(({ variantId, quantity }) => ({ variantId, quantity }));
}

/**
 * 把訪客購物車轉成和會員購物車一樣的 Cart 格式，畫面用同一套顯示。
 *
 * @param products 每個 slug 目前的商品資料（GET /products/{slug}）。null = 找不到或已下架；
 * 沒有這個 key = 還沒查（例如網路錯誤），先用加入時的快照顯示
 */
export function toGuestCart(lines: GuestCartLine[], products: Map<string, ProductDetail | null>): Cart {
  const items: CartItem[] = lines.map((line) => {
    const product = products.get(line.productSlug);
    const variant = product?.variants.find((v) => v.id === line.variantId);
    if (product === undefined) {
      // 還沒查到：先相信快照，available 先當 true，結帳時後端會再檢查
      return item(line, line.unitPrice, line.quantity, true, line.imageUrl);
    }
    if (!product || !variant) {
      // 商品下架或規格停用
      return item(line, line.unitPrice, 0, false, line.imageUrl);
    }
    return item(
      { ...line, productName: product.name, variantName: variant.name, sku: variant.sku },
      variant.price,
      variant.stock,
      variant.stock >= line.quantity,
      product.images[0]?.url ?? null,
    );
  });
  return { items, subtotal: items.reduce((sum, i) => sum + i.lineTotal, 0) };
}

function item(line: GuestCartLine, unitPrice: number, stock: number, available: boolean, imageUrl: string | null): CartItem {
  return {
    variantId: line.variantId,
    productSlug: line.productSlug,
    productName: line.productName,
    variantName: line.variantName,
    sku: line.sku,
    imageUrl,
    unitPrice,
    quantity: line.quantity,
    lineTotal: unitPrice * line.quantity,
    stock,
    available,
  };
}

function checkQuantity(quantity: number) {
  if (!Number.isInteger(quantity) || quantity < 1 || quantity > MAX_QUANTITY) {
    throw localError(400, "VALIDATION_FAILED", `數量要是 1 到 ${MAX_QUANTITY}`, {
      errors: [{ field: "quantity", message: `數量要是 1 到 ${MAX_QUANTITY}` }],
    });
  }
}

function checkStock(variantId: number, stock: number, wanted: number) {
  if (wanted > stock) {
    throw localError(409, "OUT_OF_STOCK", stock > 0 ? "庫存不足" : "已售完", {
      items: [{ variantId, available: stock }],
    });
  }
}

/** 和後端一樣格式的錯誤，畫面可以用同一個 isApiError(e, "OUT_OF_STOCK") 判斷 */
function localError(status: number, code: string, detail: string, extra: object = {}): ApiError {
  return new ApiError({ type: "about:blank", title: "Cart Error", status, code, detail, ...extra });
}

function isLine(value: unknown): value is GuestCartLine {
  if (typeof value !== "object" || value === null) {
    return false;
  }
  const v = value as Record<string, unknown>;
  return (
    Number.isSafeInteger(v.variantId) && (v.variantId as number) > 0 &&
    Number.isInteger(v.quantity) && (v.quantity as number) >= 1 && (v.quantity as number) <= MAX_QUANTITY &&
    typeof v.productSlug === "string" && /^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(v.productSlug) &&
    typeof v.productName === "string" && typeof v.variantName === "string" && typeof v.sku === "string" &&
    Number.isInteger(v.unitPrice) && (v.unitPrice as number) >= 0 &&
    // 圖片網址只接受 http(s)：存在瀏覽器裡的值可能被改成 javascript: 之類的網址
    (v.imageUrl === null || (typeof v.imageUrl === "string" && /^https?:\/\//.test(v.imageUrl)))
  );
}
