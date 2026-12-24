import type { components } from "../api/schema";
import type { ShippingMethod } from "../api/orders";

export type CvsStore = components["schemas"]["CvsStore"];

/** 結帳頁可以選的超商（openapi.yaml 的 ShippingMethod；OK 超商 C2C 暫停服務，#149） */
export const CVS_OPTIONS: readonly { method: ShippingMethod; label: string }[] = [
  { method: "CVS_711", label: "7-ELEVEN" },
  { method: "CVS_FAMILY", label: "全家" },
  { method: "CVS_HILIFE", label: "萊爾富" },
];

/** 選好的門市。名稱、地址綠界沒保證一定有（#144） */
export type SelectedStore = {
  method: ShippingMethod;
  id: string;
  name?: string;
  address?: string;
};

const STORE_ID = /^[A-Za-z0-9]{1,6}$/;
const MAX_NAME = 50;
const MAX_ADDRESS = 120;

/**
 * 讀選完門市後導回 /checkout 的 query string（`?method=…&storeId=…&storeName=…&storeAddress=…`）。
 *
 * 這些值任何人都能改（綠界的回傳沒有簽章，網址也能自己打），所以：
 * - 格式不對就當作沒選，回 null
 * - 名稱、地址只能當**純文字**顯示（不要用 dangerouslySetInnerHTML）
 * - 真正的檢查在後端建立訂單（#17）和建立物流單（#76）
 */
export function readStoreFromSearchParams(params: URLSearchParams): SelectedStore | null {
  const method = params.get("method");
  const id = params.get("storeId") ?? "";
  const option = CVS_OPTIONS.find((o) => o.method === method);
  if (!option || !STORE_ID.test(id)) {
    return null;
  }
  return {
    method: option.method,
    id,
    name: cleanText(params.get("storeName"), MAX_NAME),
    address: cleanText(params.get("storeAddress"), MAX_ADDRESS),
  };
}

/** readStoreFromSearchParams 的反向，用來重新檢查存起來的門市 */
export function storeToSearchParams(store: SelectedStore): URLSearchParams {
  const params = new URLSearchParams({ method: store.method, storeId: store.id });
  if (store.name) params.set("storeName", store.name);
  if (store.address) params.set("storeAddress", store.address);
  return params;
}

/** 顯示用：「全家 板橋板農店」；沒有名稱時「7-ELEVEN 門市代號 238669」 */
export function storeLabel(store: SelectedStore): string {
  const chain = CVS_OPTIONS.find((o) => o.method === store.method)?.label ?? "";
  return store.name ? `${chain} ${store.name}` : `${chain} 門市代號 ${store.id}`;
}

/**
 * 轉成建立訂單（createOrder）要的 `shipping`。
 * openapi.yaml 目前規定 name、address 必填，沒有時先送空字串（#144 改成選填後拿掉）。
 */
export function toShippingInput(store: SelectedStore): { method: ShippingMethod; store: CvsStore } {
  return { method: store.method, store: { id: store.id, name: store.name ?? "", address: store.address ?? "" } };
}

function cleanText(value: string | null, max: number): string | undefined {
  if (value === null) {
    return undefined;
  }
  const cleaned = value.replace(/[\u0000-\u001f\u007f]/g, "").trim();
  if (!cleaned) {
    return undefined;
  }
  return Array.from(cleaned).slice(0, max).join("");
}
