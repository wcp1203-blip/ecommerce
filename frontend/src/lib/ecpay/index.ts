// 綠界導頁（#70）：import { payOrder, usePaymentResult } from "@/lib/ecpay";
export { checkEcpayAction, isInAppBrowser, submitEcpayForm, UnsafeEcpayFormError } from "./form";
export type { EcpayFormKind } from "./form";
export { payOrder, paymentOutcome, pollOrderUntilSettled } from "./payment";
export type { PaymentOutcome, PollOptions, PollResult } from "./payment";
export { usePaymentResult } from "./use-payment-result";
export type { PaymentResultState } from "./use-payment-result";
