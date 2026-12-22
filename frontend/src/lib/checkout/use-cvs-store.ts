"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";

import { createCvsMapForm, type ShippingMethod } from "../api/orders";
import { submitEcpayForm } from "../ecpay/form";
import { readStoreFromSearchParams, storeToSearchParams, type SelectedStore } from "./cvs-store";
import { loadCheckoutDraft, saveCheckoutDraft, type CheckoutDraft } from "./draft";

export type CvsStoreState = {
  /** 選好的門市；還沒選是 null */
  store: SelectedStore | null;
  /** 去綠界選門市前存下來的收件人資料，結帳表單用它當初始值 */
  savedRecipient: CheckoutDraft["recipient"];
  /** 讀完網址和草稿了（在這之前 store 一定是 null，不要急著顯示「請選擇門市」） */
  ready: boolean;
  /**
   * 開綠界電子地圖選門市，頁面會離開本站。
   * 先把收件人資料傳進來存好，選完回來才不用重填。失敗丟出 ApiError
   */
  chooseStore: (method: ShippingMethod, recipient?: CheckoutDraft["recipient"]) => Promise<void>;
  /** 清掉已選的門市（例如改選別家超商） */
  clearStore: () => void;
};

/**
 * 結帳頁（/checkout）的選門市（#24）。要包在 <Suspense> 裡（用了 useSearchParams）。
 *
 * 綠界選完門市會導回 `/checkout?method=…&storeId=…`。這個 hook 讀完後存進草稿，
 * 再把網址換回乾淨的 `/checkout`，重新整理也不會掉。
 */
export function useCvsStore(): CvsStoreState {
  const router = useRouter();
  const searchParams = useSearchParams();
  const [store, setStore] = useState<SelectedStore | null>(null);
  const [savedRecipient, setSavedRecipient] = useState<CheckoutDraft["recipient"]>(undefined);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    // sessionStorage 只有瀏覽器有，所以在 effect 裡讀（伺服器算的畫面不能用它）
    const draft = loadCheckoutDraft();
    const fromUrl = readStoreFromSearchParams(searchParams);
    // 草稿裡的門市也重新檢查一次格式（存的地方是瀏覽器，不能完全相信）
    const fromDraft = draft.store ? readStoreFromSearchParams(storeToSearchParams(draft.store)) : null;
    const selected = fromUrl ?? fromDraft;
    if (fromUrl) {
      saveCheckoutDraft({ ...draft, store: fromUrl });
    }
    // eslint-disable-next-line react-hooks/set-state-in-effect -- 只在載入時從瀏覽器儲存空間讀一次
    setStore(selected);
    setSavedRecipient(draft.recipient);
    setReady(true);
    if (searchParams.has("storeId") || searchParams.has("method")) {
      router.replace("/checkout", { scroll: false });
    }
  }, [searchParams, router]);

  const chooseStore = useCallback(
    async (method: ShippingMethod, recipient?: CheckoutDraft["recipient"]) => {
      saveCheckoutDraft({ ...loadCheckoutDraft(), recipient });
      const form = await createCvsMapForm(method);
      submitEcpayForm(form, "logistics");
    },
    [],
  );

  const clearStore = useCallback(() => {
    saveCheckoutDraft({ recipient: loadCheckoutDraft().recipient });
    setStore(null);
  }, []);

  return { store, savedRecipient, ready, chooseStore, clearStore };
}
