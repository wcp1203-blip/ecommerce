# ecommerce

電商網站：Next.js + Spring Boot + PostgreSQL，金流／物流／發票串接綠界。

## 專案結構

```
ecommerce/
├── frontend/   Next.js（App Router）+ TypeScript + Tailwind
└── backend/    Spring Boot 4 + Java 17（Maven）
```

## 需要的工具

- Node.js 20 以上（含 npm）
- JDK 17 以上（不必另外裝 Maven，用 `backend/mvnw`）

## 本機啟動

前端（http://localhost:3000）：

```bash
cd frontend
npm install
npm run dev
```

後端（http://localhost:8080，健康檢查在 `/actuator/health`）：

```bash
cd backend
./mvnw spring-boot:run
```

Windows 的 cmd 或 PowerShell 請改用 `mvnw.cmd spring-boot:run`。

## 檢查與建置

```bash
cd frontend && npm run lint && npm run build
```

```bash
cd backend && ./mvnw verify
```

## 開發流程

- 任務都在 [Issues](https://github.com/wcp1203-blip/ecommerce/issues)，依週次分在各個 milestone。
- 每個 issue 開一條分支，透過 PR 合併到 `main`，不要直接推到 `main`。
- PR 描述寫 `Closes #<issue 編號>`，合併時會自動關閉對應的 issue。
