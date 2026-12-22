import { createPaymentForm, getMyOrder, type Order, type OrderStatus } from "../api/orders";
import { isApiError } from "../api/errors";
import { submitEcpayForm } from "./form";

/**
 * 付款：跟後端拿綠界表單，自動送出，瀏覽器離開本站到綠界付款頁。
 * 付完（或按「返回商店」）綠界會導回 `/orders/{orderNo}/result`。
 *
 * 錯誤（照樣丟出，畫面自己顯示）：
 * - INVALID_ORDER_STATE：已付款、已取消或已逾時
 * - UnsafeEcpayFormError：後端回的不是綠界網址（不會送出）
 *
 * @example
 * const order = await createOrder({ recipient, shipping, expectedTotal });
 * await payOrder(order.orderNo); // 成功的話頁面會直接跳走
 */
export async function payOrder(
  orderNo: string,
  deps: { createForm?: typeof createPaymentForm; submit?: typeof submitEcpayForm } = {},
): Promise<void> {
  const form = await (deps.createForm ?? createPaymentForm)(orderNo);
  (deps.submit ?? submitEcpayForm)(form, "payment");
}

/** 付款結果頁要顯示哪一種結果 */
export type PaymentOutcome = "paid" | "pending" | "cancelled" | "refunded";

export function paymentOutcome(status: OrderStatus): PaymentOutcome {
  switch (status) {
    case "PAID":
    case "SHIPPED":
    case "COMPLETED":
      return "paid";
    case "PENDING_PAYMENT":
      return "pending";
    case "CANCELLED":
      return "cancelled";
    case "REFUNDED":
      return "refunded";
  }
}

export type PollOptions = {
  /** 最久等多久（毫秒），預設 30 秒 */
  timeoutMs?: number;
  /** 第一次等多久再問（毫秒），之後每次多等一倍，最多 maxIntervalMs */
  intervalMs?: number;
  maxIntervalMs?: number;
  signal?: AbortSignal;
  /** 以下換掉給測試用 */
  getOrder?: (orderNo: string) => Promise<Order>;
  sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
  now?: () => number;
};

export type PollResult = {
  order: Order;
  /** false = 時間到了還是 PENDING_PAYMENT（使用者可能沒付款就按了返回商店，或綠界通知還沒到） */
  settled: boolean;
};

/**
 * 付款結果頁用：一直問 GET /orders/{orderNo}，直到不是 PENDING_PAYMENT 或時間到。
 *
 * 付款結果**只看後端訂單狀態**（後端收到綠界 ReturnURL 通知才會改），不看網址上的任何參數，
 * 那些使用者可以自己改。
 *
 * 連不上後端、後端暫時錯誤會繼續重試；NOT_FOUND、UNAUTHENTICATED 這種重試也沒用的直接丟出。
 */
export async function pollOrderUntilSettled(orderNo: string, options: PollOptions = {}): Promise<PollResult> {
  const {
    timeoutMs = 30_000,
    intervalMs = 1_000,
    maxIntervalMs = 5_000,
    signal,
    getOrder = getMyOrder,
    sleep = abortableSleep,
    now = Date.now,
  } = options;
  const deadline = now() + timeoutMs;
  let wait = intervalMs;
  let lastOrder: Order | undefined;
  let lastError: unknown;

  for (;;) {
    signal?.throwIfAborted();
    try {
      lastOrder = await getOrder(orderNo);
      if (lastOrder.status !== "PENDING_PAYMENT") {
        return { order: lastOrder, settled: true };
      }
    } catch (error) {
      if (!isRetryable(error)) {
        throw error;
      }
      lastError = error;
    }
    if (now() + wait > deadline) {
      if (lastOrder) {
        return { order: lastOrder, settled: false };
      }
      throw lastError;
    }
    await sleep(wait, signal);
    wait = Math.min(wait * 2, maxIntervalMs);
  }
}

function isRetryable(error: unknown): boolean {
  if (!isApiError(error)) {
    return false;
  }
  return error.code === "NETWORK_ERROR" || error.code === "UNEXPECTED_RESPONSE" || error.status >= 500;
}

function abortableSleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(signal.reason);
      return;
    }
    const timer = setTimeout(resolve, ms);
    signal?.addEventListener(
      "abort",
      () => {
        clearTimeout(timer);
        reject(signal.reason);
      },
      { once: true },
    );
  });
}
