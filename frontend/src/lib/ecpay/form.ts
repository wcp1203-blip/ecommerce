import type { EcpayForm } from "../api/orders";

/**
 * 表單只能送到這些綠界網址（正式、測試環境）。
 *
 * 後端回的 `action` 照理一定是綠界，但前端還是要擋：萬一後端設定錯或被竄改，
 * 使用者的付款會被送到別的網站（看起來像付款頁的釣魚網站）。
 */
const ALLOWED_HOSTS = {
  /** 金流 AioCheckOut */
  payment: ["payment.ecpay.com.tw", "payment-stage.ecpay.com.tw"],
  /** 物流（超商電子地圖，#24） */
  logistics: ["logistics.ecpay.com.tw", "logistics-stage.ecpay.com.tw"],
} as const;

export type EcpayFormKind = keyof typeof ALLOWED_HOSTS;

export class UnsafeEcpayFormError extends Error {
  constructor(action: string) {
    super(`拒絕送出綠界表單：action 不是綠界的網址（${action}）`);
    this.name = "UnsafeEcpayFormError";
  }
}

/** 檢查 action 是不是這種表單該去的綠界網址（https、主機在白名單、沒有帳號密碼） */
export function checkEcpayAction(action: string, kind: EcpayFormKind): URL {
  let url: URL;
  try {
    url = new URL(action);
  } catch {
    throw new UnsafeEcpayFormError(action);
  }
  const hosts: readonly string[] = ALLOWED_HOSTS[kind];
  if (url.protocol !== "https:" || !hosts.includes(url.hostname) || url.port !== "" || url.username || url.password) {
    throw new UnsafeEcpayFormError(action);
  }
  return url;
}

/**
 * 建一個「POST 到綠界、每個欄位一個 hidden input」的表單，但還不送出。
 * 欄位值用 `input.value` 設定（不是組 HTML 字串），所以值裡有 `"`、`<` 也不會變成 HTML。
 */
export function buildEcpayForm(form: EcpayForm, kind: EcpayFormKind, doc: Document = document): HTMLFormElement {
  const url = checkEcpayAction(form.action, kind);
  const element = doc.createElement("form");
  element.method = "post";
  element.action = url.href;
  element.acceptCharset = "UTF-8"; // 綠界規定 UTF-8，不然中文品名驗章會失敗
  element.target = "_self"; // 不用 iframe、不開新視窗（docs/ecpay/README.md）
  element.style.display = "none";
  for (const [name, value] of Object.entries(form.fields)) {
    const input = doc.createElement("input");
    input.type = "hidden";
    input.name = name;
    input.value = value;
    element.appendChild(input);
  }
  return element;
}

/**
 * 送出綠界表單，瀏覽器會離開本站到綠界。
 * 用在付款（kind = "payment"）和超商電子地圖（kind = "logistics"）。
 */
export function submitEcpayForm(form: EcpayForm, kind: EcpayFormKind, doc: Document = document): void {
  const element = buildEcpayForm(form, kind, doc);
  doc.body.appendChild(element);
  element.submit();
}

/**
 * FB、LINE、IG 的內建瀏覽器在 iOS 上綠界付款會失敗（docs/ecpay/README.md），
 * 結帳頁可以用這個判斷，提示使用者改用 Safari／Chrome 開。
 */
export function isInAppBrowser(userAgent: string): boolean {
  // FB：FBAN/、FBAV/；LINE：Line/；IG："Instagram 300.0"（後面是空白不是斜線）
  return /\b(FBAN|FBAV|FB_IAB|Line)\/|\bInstagram\s/i.test(userAgent);
}
