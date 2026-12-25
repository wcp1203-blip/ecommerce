# ecommerce

電商網站：Next.js + Spring Boot + PostgreSQL + Redis，金流／物流／發票串接綠界。

## 專案結構

```
ecommerce/
├── frontend/   Next.js（App Router）+ TypeScript + Tailwind
└── backend/    Spring Boot 4 + Java 25（Maven）
```

## 資料架構

PostgreSQL 和 Redis 混搭，依資料的性質分開存：

```
Spring Boot 後端
├── PostgreSQL（主資料庫，雲端用 Neon）：訂單、付款、購物車、商品、庫存、會員、出貨
└── Redis（快取）：登入狀態、熱門排行
```

| 存在哪裡 | 資料 | 原因 |
|---|---|---|
| PostgreSQL | 訂單、付款、商品、庫存、會員、出貨 | 牽涉金錢和庫存，需要 transaction，不能遺失 |
| PostgreSQL | 購物車（#10） | 結帳時要和商品、庫存一起讀；客人放了很久的購物車不該因為快取清掉就消失 |
| Redis | 登入狀態（Spring Session，#13） | 登出、停權可以馬上失效 |
| Redis | 熱門排行（#41） | Sorted Set 內建排名 |

規則：

- **價格和庫存一律以 PostgreSQL 為準。** 結帳時從 PostgreSQL 重新讀取，不信任 Redis 或前端送來的資料。
- Redis 只放可以重建、或遺失也能接受的資料，例如登入狀態掉了客人重新登入、排行可以從 `order_items` 重算。
- Redis 實際用的是 [Valkey](https://valkey.io)（Redis 的開源分支，指令相容）：本機 `compose.yaml` 和 staging 的 Render Key Value 都是 Valkey 8。
- Redis 裡的 key 都有開頭分類，例如登入狀態是 `ecommerce:session:...`，熱門排行之後用自己的開頭。

### 雲端資料庫（Neon）

本機開發用 Docker 的 Postgres（見下方「本機啟動」）；部署後的資料庫用 [Neon](https://neon.tech)（PostgreSQL 18，地區新加坡）。

- 一個 Neon 專案分兩個 branch（Neon 的資料庫分支，不是 git 分支）：
  - `production`：正式站
  - `staging`：測試站，從 production 分出來，測試資料不會影響正式站
- 後端讀三個環境變數連線，沒設時連本機 Docker（見 `application.properties`）：

  | 變數 | 範例 |
  |---|---|
  | `DB_URL` | `jdbc:postgresql://<Neon 主機>/neondb?sslmode=require` |
  | `DB_USERNAME` | `neondb_owner` |
  | `DB_PASSWORD` | 由甫提供，不放 git |

- 用 Neon 的**直接連線**網址，不要選 `-pooler`：Flyway 執行 migration 時需要固定一條連線。
- 資料表一樣由 Flyway 建立，後端第一次連上 Neon 時會自動跑完所有 migration。
- **平常開發和測試不要連 Neon**，用本機 Docker：Neon 目前是免費方案，運算時間有限。
- Neon 和資料表由甫管理，需要連線資訊或新欄位請找甫（新欄位開 issue）。

### 雲端 Redis（Render Key Value）

- staging 用 Render 的 Key Value（新加坡，和後端同一個內部網路），後端讀環境變數 `REDIS_URL`，填 Render 上的 **Internal URL**（`redis://red-xxxx:6379`），沒設時連本機 Docker。
- 免費方案的資料**不會存到硬碟**，Render 重開它時大家要重新登入；staging 可以接受，正式站上線前改付費方案（#79 一起處理）。
- Redis 由甫管理，`REDIS_URL` 由潘設進部署平台。

## 需要的工具

- Node.js 20 以上（含 npm）
- **JDK 25**（必須是 25，JDK 17 或 21 會 build 失敗；不必另外裝 Maven，用 `backend/mvnw`）
- Docker Desktop（本機跑 PostgreSQL、Redis，以及後端測試用）

### 安裝 JDK 25

Mac（Homebrew）：

```bash
brew install openjdk@25
```

Homebrew 裝的 JDK 不會自動加進 PATH，要把這兩行加進 `~/.zshrc`，然後重開終端機：

```bash
export JAVA_HOME="/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
```

Windows：到 [Adoptium](https://adoptium.net/temurin/releases/?version=25) 下載 Temurin 25 安裝檔，安裝時勾選「Set JAVA_HOME variable」和「Add to PATH」。

裝好後確認版本，第一行要是 `25`：

```bash
java -version
```

之前裝過 JDK 17 的人，記得把 `~/.zshrc` 或 Windows 環境變數裡的 `JAVA_HOME` 改成指向 25。

## 本機啟動

資料庫（PostgreSQL 18 在 `localhost:5432`、Redis（Valkey 8）在 `localhost:6379`）：

```bash
docker compose up -d      # 兩個一起啟動，資料存在 Docker volume，重開不會消失
docker compose down       # 停止，資料保留
docker compose down -v    # 停止並清空資料（資料庫和登入狀態）
```

預設帳號、密碼、資料庫名稱都是 `ecommerce`。要改的話執行 `cp .env.example .env` 後編輯 `.env`。本機已經有 Postgres 佔用 5432 時，在 `.env` 改 `POSTGRES_PORT`；6379 被佔用時改 `REDIS_PORT`（後端也要設 `REDIS_URL=redis://localhost:<port>`）。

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

前端呼叫 API 一律用同網域的 `/api/...`，Next.js 會轉給後端（`/api/products` → `http://localhost:8080/products`），不要在前端寫死 `localhost:8080`。後端不在 8080 時，啟動前端前設環境變數 `BACKEND_URL`（例如 `BACKEND_URL=http://localhost:8081 npm run dev`）。部署時 `BACKEND_URL` 要在 **build 階段**就設好。

部署時前端和後端還要設**同一個** `PROXY_SECRET`（`openssl rand -hex 32`）：前端轉發 `/api` 時用它告訴後端使用者真正的 IP，登入、註冊的次數限制才會每個人分開算（#171）。本機開發不用設。

## 檢查與建置

```bash
cd frontend && npm run lint && npm run build
```

```bash
cd backend && ./mvnw verify
```

後端的 `./mvnw verify` 會用 Testcontainers 自動起一個臨時的 Postgres 跑測試，所以 Docker Desktop 必須開著。

## 資料庫 schema（Flyway）

每個人在自己的電腦跑一份資料庫，大家透過 git 共用資料表結構：

- 資料表只透過 `backend/src/main/resources/db/migration/` 裡的 SQL 檔修改，**不要進資料庫手動改表**。
- 要加表或改欄位，就新增下一號檔案，例如 `V2__add_product_tags.sql`，跟著 PR 合併。
- **已經合併到 `main` 的 migration 不要再修改**，不然其他人啟動時 Flyway 會報 checksum 錯誤。要修正就再寫一個新的 migration。
- 後端啟動時 Flyway 會自動執行還沒跑過的 migration；Hibernate 設成 `validate`，只檢查不改表。
- 本機資料亂掉想重來：`docker compose down -v && docker compose up -d`，再啟動後端即可。

## API 規格（OpenAPI）

前後端的介面以 [`api/openapi.yaml`](api/openapi.yaml) 為準（spec-first）：

- 要新增或修改 API，**先改這份規格、開 PR 討論合併**，前後端再各自照規格實作，可以平行開發。
- 共通規則（金額、錯誤格式、分頁、登入 cookie、CSRF、綠界導頁）寫在檔案開頭的 `info.description`。
- 改完先檢查格式（在 `api/` 目錄執行）：

```bash
cd api && npx @redocly/cli@2.72.1 lint
```

- 想看網頁版文件：

```bash
cd api && npx @redocly/cli@2.72.1 build-docs -o api-docs.html
```

產生的 `api-docs.html` 用瀏覽器打開即可（已在 `.gitignore`，不會進 git）。

## 密碼與金鑰

- 密碼、綠界金鑰、資料庫連線字串**只放 `.env`（本機）或 GitHub Secrets／部署平台的環境變數**，不要寫進程式碼或設定檔。
- 每個 PR 都會跑 gitleaks 掃描，發現疑似密碼就會擋下。被擋時：把密碼從程式碼移掉，**並且到對應平台換一組新的**（已經推上 GitHub 就當作外洩了）。
- 想在 push 前先自己掃（需要 Docker）：

```bash
docker run --rm -v "$PWD:/repo" ghcr.io/gitleaks/gitleaks:v8.21.2 git /repo --redact --verbose
```

## 權限與安全（Spring Security）

規則在 [`SecurityConfig.java`](backend/src/main/java/com/ecommerce/security/SecurityConfig.java)，以 `api/openapi.yaml` 為準：

- **預設全部要登入。** 只有 openapi.yaml 標 `security: []` 的 API 是公開的（註冊、登入、登出、商品、運送方式、綠界回呼）。新增公開 API 要同時改 openapi.yaml 和 `SecurityConfig`，並請張 review。
- **後台 API 一律放在 `/admin/**` 底下**，自動限 `ADMIN` 角色。
- 會改資料的請求要帶 CSRF：前端從 cookie `XSRF-TOKEN` 讀值，放進 header `X-XSRF-TOKEN`（#54 的 API 呼叫層會統一處理）。
- 被擋時回 Problem 格式：沒登入 401 `UNAUTHENTICATED`，沒權限或 CSRF 錯誤 403 `FORBIDDEN`。
- **登入用 server 端 session**（#46）：cookie `SESSION` 只放隨機 ID，登入狀態存在 Redis（Spring Session，#40）。不用 JWT：登出、停權要能馬上生效。
  閒置 2 小時自動登出（環境變數 `SESSION_TIMEOUT`）。#40 還沒合併前 session 存在後端記憶體，後端重開要重新登入。
- **ADMIN 帳號沒有 API 可以建立**（#138）：先用一般流程註冊，再由甫在資料庫改角色。改完要重新登入才會生效：
  ```sql
  UPDATE users SET role = 'ADMIN' WHERE lower(email) = lower('admin@example.com');
  ```
- 不開 CORS，前端透過 `/api` 轉址走同網域（#62）。
- **次數限制**（#58、#140）：超過回 429 `RATE_LIMITED`＋`Retry-After`（秒）。設定在 `application.properties` 的 `app.rate-limit.*`。

  | 規則 | 預設 | 算法 |
  |---|---|---|
  | 登入失敗／IP | 15 分鐘 20 次 | 只算失敗；防撞庫 |
  | 登入失敗／Email | 15 分鐘 10 次 | 只算失敗，登入成功歸零；被擋期間密碼對也不能登入 |
  | 註冊／IP | 1 小時 10 次 | 成功、失敗都算；防大量試 Email、灌假帳號 |

  計數存在後端記憶體（重開歸零、多台各算各的），之後可改存 Redis（#40 已經接上 Redis）。
  其他 API 要加限制時，照 `AuthRateLimits` 的寫法建一個 `RateLimiter`，在 Controller 開頭呼叫 `acquire(key)`（例如建立訂單用會員 id，#137）。
  IP 一律用 `request.getRemoteAddr()`，**不要自己讀 `X-Forwarded-For`**（可以偽造）；proxy 的處理在 `server.forward-headers-strategy`。
- cookie 一律加 `Secure`。本機用 **Safari** 測試時 Safari 不會存，啟動後端時加 `SECURE_COOKIES=false`；部署環境不要設。

## 開發流程

- 任務都在 [Issues](https://github.com/wcp1203-blip/ecommerce/issues)，依週次分在各個 milestone。
- 每個 issue 開一條分支，透過 PR 合併到 `main`，不要直接推到 `main`。
- PR 描述寫 `Closes #<issue 編號>`，合併時會自動關閉對應的 issue。
