import type { Metadata } from "next";
import { Suspense } from "react";

import { LoginForm } from "./login-form";

export const metadata: Metadata = {
  title: "登入",
};

// 外觀是暫時的，畫面由 shy 做（#66）
export default function LoginPage() {
  return (
    <main className="flex flex-1 flex-col items-center justify-center gap-6 p-8">
      <h1 className="text-2xl font-semibold">登入</h1>
      {/* LoginForm 讀網址的 ?next=，要包在 Suspense 裡 */}
      <Suspense>
        <LoginForm />
      </Suspense>
    </main>
  );
}
