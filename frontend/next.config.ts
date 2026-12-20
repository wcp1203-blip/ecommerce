import type { NextConfig } from "next";

// 後端位址。瀏覽器只會打同網域的 /api/...，由 Next.js 轉給後端，
// 所以登入 cookie 是同網域的，也不用設 CORS（#62）。
// 注意：rewrites 在 build 時就決定目的地，部署平台要在 build 階段就設好 BACKEND_URL。
const backendUrl = (process.env.BACKEND_URL ?? "http://localhost:8080").replace(/\/+$/, "");

const nextConfig: NextConfig = {
  cacheComponents: true,
  partialPrefetching: true,
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
  // /api/products → {BACKEND_URL}/products（後端路徑沒有 /api 前綴，對照 api/openapi.yaml）
  async rewrites() {
    return [
      {
        source: "/api/:path*",
        destination: `${backendUrl}/:path*`,
      },
    ];
  },
};

export default nextConfig;
