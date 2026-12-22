import { describe, expect, it, vi } from "vitest";

import { ApiError, networkError } from "../api/errors";
import type { EcpayForm, Order, OrderStatus } from "../api/orders";
import { buildEcpayForm, checkEcpayAction, isInAppBrowser, submitEcpayForm, UnsafeEcpayFormError } from "./form";
import { payOrder, paymentOutcome, pollOrderUntilSettled } from "./payment";

const PAYMENT_ACTION = "https://payment-stage.ecpay.com.tw/Cashier/AioCheckOut/V5";

/** 測試環境沒有瀏覽器 DOM，用最小的假 document：只記下建立的元素和設定的屬性 */
type FakeElement = Record<string, unknown> & { children: FakeElement[]; style: Record<string, string> };
function fakeDocument() {
  const make = (tag: string): FakeElement => {
    const el: FakeElement = {
      tag,
      children: [],
      style: {},
      appendChild(child: FakeElement) {
        el.children.push(child);
      },
      submit: vi.fn(),
    };
    return el;
  };
  const body = make("body");
  const doc = { body, createElement: make } as unknown as Document;
  return { doc, body };
}

describe("checkEcpayAction：表單只能送到綠界", () => {
  it.each([
    ["payment", PAYMENT_ACTION],
    ["payment", "https://payment.ecpay.com.tw/Cashier/AioCheckOut/V5"],
    ["logistics", "https://logistics-stage.ecpay.com.tw/Express/map"],
    ["logistics", "https://logistics.ecpay.com.tw/Express/map"],
  ] as const)("%s 接受 %s", (kind, action) => {
    expect(checkEcpayAction(action, kind).href).toBe(action);
  });

  it.each([
    ["不是 https", "http://payment-stage.ecpay.com.tw/Cashier/AioCheckOut/V5"],
    ["別的網站", "https://evil.example/Cashier/AioCheckOut/V5"],
    ["長得像的網域", "https://payment-stage.ecpay.com.tw.evil.example/"],
    ["子網域前綴", "https://evilpayment.ecpay.com.tw/"],
    ["帶帳號（@ 後面才是真的主機）", "https://payment.ecpay.com.tw@evil.example/"],
    ["帶帳號密碼", "https://user:pw@payment.ecpay.com.tw/"],
    ["改 port", "https://payment.ecpay.com.tw:8443/"],
    ["javascript:", "javascript:alert(1)"],
    ["相對路徑", "/Cashier/AioCheckOut/V5"],
    ["物流網址拿來付款", "https://logistics.ecpay.com.tw/Express/map"],
  ])("拒絕%s", (_, action) => {
    expect(() => checkEcpayAction(action, "payment")).toThrow(UnsafeEcpayFormError);
  });
});

describe("建立並送出綠界表單", () => {
  const form: EcpayForm = {
    action: PAYMENT_ACTION,
    fields: { MerchantID: "3002607", ItemName: '黑色 T 恤 "XL"#<b>帽T</b>', CheckMacValue: "ABC123" },
  };

  it("每個欄位一個 hidden input，值原封不動（不經過 HTML）", () => {
    const { doc } = fakeDocument();

    const element = buildEcpayForm(form, "payment", doc) as unknown as FakeElement;

    expect(element).toMatchObject({ tag: "form", method: "post", action: PAYMENT_ACTION, acceptCharset: "UTF-8", target: "_self" });
    expect(element.children.map((c) => [c.type, c.name, c.value])).toEqual([
      ["hidden", "MerchantID", "3002607"],
      ["hidden", "ItemName", '黑色 T 恤 "XL"#<b>帽T</b>'],
      ["hidden", "CheckMacValue", "ABC123"],
    ]);
  });

  it("submitEcpayForm 把表單放進頁面並送出", () => {
    const { doc, body } = fakeDocument();

    submitEcpayForm(form, "payment", doc);

    expect(body.children).toHaveLength(1);
    expect(body.children[0].submit).toHaveBeenCalledOnce();
  });

  it("action 不對時不建立表單、不送出", () => {
    const { doc, body } = fakeDocument();

    expect(() => submitEcpayForm({ ...form, action: "https://evil.example/" }, "payment", doc)).toThrow(
      UnsafeEcpayFormError,
    );
    expect(body.children).toHaveLength(0);
  });
});

describe("payOrder", () => {
  it("跟後端拿付款表單，用 payment 白名單送出", async () => {
    const form = { action: PAYMENT_ACTION, fields: {} };
    const createForm = vi.fn().mockResolvedValue(form);
    const submit = vi.fn();

    await payOrder("EC2612220001", { createForm, submit });

    expect(createForm).toHaveBeenCalledWith("EC2612220001");
    expect(submit).toHaveBeenCalledWith(form, "payment");
  });

  it("後端回 INVALID_ORDER_STATE 時照樣丟出，不送表單", async () => {
    const error = new ApiError({ type: "about:blank", title: "Conflict", status: 409, code: "INVALID_ORDER_STATE" });
    const submit = vi.fn();

    await expect(payOrder("EC1", { createForm: vi.fn().mockRejectedValue(error), submit })).rejects.toBe(error);
    expect(submit).not.toHaveBeenCalled();
  });
});

describe("paymentOutcome", () => {
  it.each([
    ["PAID", "paid"],
    ["SHIPPED", "paid"],
    ["COMPLETED", "paid"],
    ["PENDING_PAYMENT", "pending"],
    ["CANCELLED", "cancelled"],
    ["REFUNDED", "refunded"],
  ] as const)("%s → %s", (status, outcome) => {
    expect(paymentOutcome(status)).toBe(outcome);
  });
});

describe("pollOrderUntilSettled：輪詢付款結果", () => {
  const order = (status: OrderStatus) => ({ orderNo: "EC1", status }) as Order;

  /** 假時鐘：sleep 只把時間往前撥，不真的等 */
  function clock() {
    let t = 0;
    const sleeps: number[] = [];
    return {
      sleeps,
      now: () => t,
      sleep: async (ms: number) => {
        sleeps.push(ms);
        t += ms;
      },
    };
  }

  it("一直問到不是 PENDING_PAYMENT，間隔 1、2、4 秒，最多 5 秒", async () => {
    const c = clock();
    const statuses: OrderStatus[] = ["PENDING_PAYMENT", "PENDING_PAYMENT", "PENDING_PAYMENT", "PENDING_PAYMENT", "PAID"];
    const getOrder = vi.fn(async () => order(statuses.shift()!));

    const result = await pollOrderUntilSettled("EC1", { getOrder, now: c.now, sleep: c.sleep });

    expect(result).toEqual({ order: order("PAID"), settled: true });
    expect(c.sleeps).toEqual([1000, 2000, 4000, 5000]);
  });

  it("時間到還是 PENDING_PAYMENT：回 settled = false（讓畫面顯示重新付款）", async () => {
    const c = clock();
    const getOrder = vi.fn(async () => order("PENDING_PAYMENT"));

    const result = await pollOrderUntilSettled("EC1", { getOrder, now: c.now, sleep: c.sleep, timeoutMs: 10_000 });

    expect(result).toEqual({ order: order("PENDING_PAYMENT"), settled: false });
    expect(c.sleeps.reduce((a, b) => a + b, 0)).toBeLessThanOrEqual(10_000);
  });

  it("連不上後端會重試", async () => {
    const c = clock();
    const getOrder = vi
      .fn()
      .mockRejectedValueOnce(networkError(new TypeError("fetch failed")))
      .mockResolvedValueOnce(order("CANCELLED"));

    const result = await pollOrderUntilSettled("EC1", { getOrder, now: c.now, sleep: c.sleep });

    expect(result).toEqual({ order: order("CANCELLED"), settled: true });
  });

  it("一直連不上，時間到就丟出最後的錯誤", async () => {
    const c = clock();
    const error = networkError(new TypeError("fetch failed"));

    await expect(
      pollOrderUntilSettled("EC1", { getOrder: vi.fn().mockRejectedValue(error), now: c.now, sleep: c.sleep, timeoutMs: 3_000 }),
    ).rejects.toBe(error);
  });

  it("NOT_FOUND 不重試，直接丟出", async () => {
    const c = clock();
    const error = new ApiError({ type: "about:blank", title: "Not Found", status: 404, code: "NOT_FOUND" });
    const getOrder = vi.fn().mockRejectedValue(error);

    await expect(pollOrderUntilSettled("EC1", { getOrder, now: c.now, sleep: c.sleep })).rejects.toBe(error);
    expect(getOrder).toHaveBeenCalledOnce();
  });

  it("離開頁面（abort）就停止", async () => {
    const controller = new AbortController();
    const getOrder = vi.fn(async () => {
      controller.abort();
      return order("PENDING_PAYMENT");
    });

    await expect(pollOrderUntilSettled("EC1", { getOrder, signal: controller.signal })).rejects.toThrow();
    expect(getOrder).toHaveBeenCalledOnce();
  });
});

describe("isInAppBrowser", () => {
  it.each([
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 [FBAN/FBIOS;FBAV/450.0]",
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Line/14.0.0",
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Instagram 300.0",
  ])("內建瀏覽器：%s", (ua) => {
    expect(isInAppBrowser(ua)).toBe(true);
  });

  it("一般 Safari 不是", () => {
    const safari =
      "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1";
    expect(isInAppBrowser(safari)).toBe(false);
  });
});
