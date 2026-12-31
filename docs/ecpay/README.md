# 綠界串接筆記：金流、物流、電子發票

整理自綠界官方文件（[developers.ecpay.com.tw](https://developers.ecpay.com.tw/)），2026-12-18 讀取（#48）。
實作 #15、#18、#22、#24、#25、#29、#31、#76 前先看這份；細節以官方文件為準，每節都附原文連結。

> 「⚠️ 影響我們」標的是和目前 `api/openapi.yaml`、資料表或分工不一致，需要改或決定的地方，
> 彙整在最後的「[待決定與待修改](#待決定與待修改)」。

## 目錄

- [共通規則](#共通規則)
- [測試環境](#測試環境)
- [金流（全方位金流 AIO）](#金流全方位金流-aio)
- [信用卡退款](#信用卡退款)
- [物流（超商取貨）](#物流超商取貨)
- [電子發票（B2C）](#電子發票b2c)
- [待決定與待修改](#待決定與待修改)

---

## 共通規則

來源：[金流介接注意事項](https://developers.ecpay.com.tw/2858/)、[物流介接注意事項](https://developers.ecpay.com.tw/7400/)、[發票介接注意事項](https://developers.ecpay.com.tw/7854/)

- **三套服務、三組金鑰**：金流、物流、發票各有自己的 MerchantID／HashKey／HashIV，不能混用。
- **金鑰只放後端**，用環境變數帶入（#72），不進 git、不給前端。
- 只支援 **HTTPS 443、TLS 1.2**。我們給綠界的回呼網址（ReturnURL、ServerReplyURL）**不能指定其他 port**，也不能用中文網域。
- 綠界主機 **IP 不固定**，沒有官方 IP 清單可以做白名單 → 回呼的真偽**只能靠 CheckMacValue**。
- 呼叫太快會被回 **HTTP 403**，要等 **30 分鐘**才能再呼叫。查詢 API 不要拿來輪詢。
- 主機時間要校正：查詢 API 的 `TimeStamp` 只有 3 分鐘有效，發票 API 是 10 分鐘。
- 自由文字欄位（`TradeDesc`、`ItemName`、`Remark`）不要放特殊符號或 HTML；綠界的 CDN 會擋含 `echo`、`ping` 等指令字樣的請求。
- 綠界的回呼都要回 **純文字 `1|OK`**（不能包 HTML、不能多空白），否則會重送。

### 兩種簽章

| 服務 | 方式 | 我們的實作 |
|---|---|---|
| 金流 | CheckMacValue，**SHA256** | `CheckMacValue(..., Algorithm.SHA256)`（#61，PR #133） |
| 物流 | CheckMacValue，**MD5** | `CheckMacValue(..., Algorithm.MD5)`（同上） |
| 發票 | 請求是 JSON，`Data` 用 **AES-128-CBC** 加密 | `EcpayAes`、`EcpayInvoiceClient` |

CheckMacValue 的步驟（[金流](https://developers.ecpay.com.tw/2902/)、[物流](https://developers.ecpay.com.tw/7424/)）已寫進 `CheckMacValue.java`，並用官方範例驗證過。

---

## 測試環境

來源：[金流測試介接資訊](https://developers.ecpay.com.tw/2856/)、[物流測試介接資訊](https://developers.ecpay.com.tw/7398/)、[發票測試介接資訊](https://developers.ecpay.com.tw/7849/)

**不用另外申請測試帳號**：綠界在文件上公開了測試用的特店編號和金鑰，直接用就好。
金鑰值請到上面的官方頁面複製，**不要貼進 repo**（gitleaks 會擋）。

| 服務 | 測試網域 | 測試 MerchantID | 備註 |
|---|---|---|---|
| 金流 | `payment-stage.ecpay.com.tw` | `3002607` | 有模擬 3D 驗證 |
| 物流 C2C（我們用這個） | `logistics-stage.ecpay.com.tw` | `2000933` | |
| 物流 B2C | `logistics-stage.ecpay.com.tw` | `2000132` | 不用 |
| 發票 | `einvoice-stage.ecpay.com.tw` | `2000132` | |

正式環境把網域的 `-stage` 拿掉，並換成正式金鑰（綠界廠商後台 → 系統設定 → 系統介接設定）。

### 測試金流

- 測試信用卡：`4311-9522-2222-2222`，安全碼任意三碼，有效期限填未來的月／年，3D 驗證簡訊碼 `1234`。
- 測試後台：[vendor-stage.ecpay.com.tw](https://vendor-stage.ecpay.com.tw/) → 一般訂單查詢 → 全方位金流訂單 → **模擬付款**，
  可以重送付款通知到 ReturnURL。模擬付款的通知帶 `SimulatePaid=1`，**不能當成真的付款**。
- ReturnURL 必須是**公開網址**：綠界打不到 localhost（#16）。

### 測試物流

- 測試環境的電子地圖**不會跳出真的地圖**，直接帶固定門市（2026-12-22 實測：7-ELEVEN `238669` 經貿、全家 `002816` 板橋板農店、萊爾富要按「確定門市」）。OK 顯示「OK超商暫停服務」。
- 測試環境**沒有物流狀態通知**：到店、取貨等通知只有正式環境出貨才會收到。#76 只能先用假資料測。

### 測試發票

- 開立後狀態直接變成「已上傳」，可以馬上測作廢與折讓。
- 測試環境**不寄任何 email**（發票通知、折讓同意信都不寄）。`CustomerEmail` 不要填真實信箱。

---

## 金流（全方位金流 AIO）

來源：[產生訂單](https://developers.ecpay.com.tw/2862/)、[信用卡一次付清](https://developers.ecpay.com.tw/2866/)、[付款結果通知](https://developers.ecpay.com.tw/2878/)、[查詢訂單](https://developers.ecpay.com.tw/2890/)

### 流程

```mermaid
sequenceDiagram
    autonumber
    participant B as 瀏覽器
    participant API as 後端
    participant E as 綠界
    B->>API: POST /orders/{orderNo}/payment
    API-->>B: EcpayForm（action + fields，含 CheckMacValue）
    B->>E: 自動送出表單 POST /Cashier/AioCheckOut/V5
    E-->>B: 綠界付款頁，使用者刷卡
    E->>API: POST /ecpay/payment/notify（ReturnURL，server-to-server）
    API-->>E: 1|OK
    E-->>B: 導回 OrderResultURL 或 ClientBackURL
    B->>API: 付款結果頁輪詢訂單狀態（#70）
```

- 建單**一定要由瀏覽器表單 POST** 到綠界（不是後端呼叫），這就是 openapi.yaml 的 `EcpayForm` 設計。
- 不要用 iframe。FB、LINE 的內建瀏覽器在 iOS 上會失敗，付款頁可以提示使用者用 Safari 開。

### 建單參數（AioCheckOut/V5）

| 參數 | 規則 | 我們填什麼 |
|---|---|---|
| `MerchantID` | | 環境變數 |
| `MerchantTradeNo` | **最多 20 碼英數字，不可重複使用** | `payments.merchant_trade_no`（每次付款嘗試產生一個新的） |
| `MerchantTradeDate` | `yyyy/MM/dd HH:mm:ss` | 台灣時間 |
| `PaymentType` | 固定 `aio` | |
| `TotalAmount` | 整數，新台幣 | `orders.total`，**從資料庫取**，不信任前端 |
| `TradeDesc` | 最多 200 字，不要特殊字元 | 固定字串 |
| `ItemName` | 最多 400 字，多項用 `#` 分隔；**超過會被截斷，可能變亂碼導致驗章失敗** | 品名組好後截到 400 字內 |
| `ReturnURL` | server 通知網址 | `{FRONTEND_URL}/api/ecpay/payment/notify`（經前端 `/api` 轉給後端） |
| `ChoosePayment` | `Credit`（信用卡） | 固定 `Credit`，不要用 `ALL` |
| `EncryptType` | 固定 `1` | |
| `OrderResultURL` | 付款後**瀏覽器** POST 回來的網址，**不能當付款依據** | 選填，見下方 |
| `ClientBackURL` | 「返回商店」按鈕，不帶結果 | 前端訂單頁 |
| `NeedExtraPaidInfo` | `Y` 會多回傳 `CreditRefundId` 等 | `Y`（退款查明細要用，#29） |

`OrderResultURL` 和 `ReturnURL` 誰先到不一定。綠界建議**測試階段先不設定** `OrderResultURL`，畫面停在綠界方便看錯誤訊息。

### 付款結果通知（ReturnURL）

綠界以 `application/x-www-form-urlencoded` POST 到 `/ecpay/payment/notify`。主要欄位：

| 欄位 | 說明 |
|---|---|
| `MerchantTradeNo` | 我們送的編號 |
| `RtnCode` | **`1` 才是付款成功**；其他都是失敗或待確認（例如 `10300066` 待確認，不可出貨） |
| `TradeNo` | 綠界交易編號，存到 `payments.trade_no` |
| `TradeAmt` | 交易金額，要和 `payments.amount` 一致 |
| `PaymentDate` | `yyyy/MM/dd HH:mm:ss` |
| `PaymentType` | 例如 `Credit_CreditCard` |
| `SimulatePaid` | **`1` = 後台模擬付款**，`RtnCode` 也是 1，但**不是真的付款** |
| `CheckMacValue` | 必驗 |

**後端處理順序（#18）**：

1. 驗 `CheckMacValue`，不符 → 不處理（回 `0|CheckMacValue Error`）。
2. 用 `MerchantTradeNo` 找 `payments`，找不到 → 記 log、不處理。
3. 比對 `TradeAmt` = `payments.amount`（#19）。
4. `SimulatePaid=1` → 只記 log，**不改訂單狀態**。
5. `RtnCode≠1` → 標記付款失敗，不出貨。
6. `RtnCode=1` → 呼叫甫的「標記已付款」（#69）。訂單已取消 → 走 #22。
7. **重複通知**：同一筆已處理過，直接回 `1|OK`，不要重做（`trade_no` UNIQUE 擋第二次寫入）。
8. 回 HTTP 200 + 純文字 `1|OK`。

**重送**：沒收到 `1|OK`，綠界**每 5～15 分鐘重送，當天最多 4 次**。後端冷啟動（#34）若讓第一次逾時，靠重送仍收得到，但收不到時要能用查詢 API 補。

### 查詢訂單（QueryTradeInfo/V5）

- 參數：`MerchantID`、`MerchantTradeNo`、`TimeStamp`（Unix 秒，**3 分鐘內有效**）、`CheckMacValue`。
- `TradeStatus`：`0` 未付款、`1` 已付款、`10200095` 交易失敗。
- 綠界建議收到通知後再用查詢 API 確認；信用卡要**付款後 10 分鐘**才查得到結果。**不要頻繁輪詢**（會被 403 鎖 30 分鐘）。
- 用途：沒收到通知時的對帳、排程取消逾時訂單前（#21）確認真的沒付款。

---

## 信用卡退款

來源：[信用卡請退款 DoAction](https://developers.ecpay.com.tw/2885/)、[信用卡單筆明細查詢](https://developers.ecpay.com.tw/2894/)

`POST /CreditDetail/DoAction`，參數 `MerchantID`、`MerchantTradeNo`、`TradeNo`、`Action`、`TotalAmount`、`CheckMacValue`。

| Action | 意思 | 什麼時候用 |
|---|---|---|
| `C` | 關帳（請款） | 關閉自動關帳時才需要 |
| `R` | 退刷 | **已關帳**後退款，可以部分退 |
| `E` | 取消關帳 | 要關帳但還沒真的關帳時，全額退款先 `E` 再 `N` |
| `N` | 放棄 | 尚未關帳，**全額**取消授權 |

- 綠界建議先呼叫**單筆明細查詢**（需要付款通知帶回的 `CreditRefundId`，所以建單要 `NeedExtraPaidInfo=Y`）看目前狀態，再決定送哪個 Action。
- 有開每日自動關帳時，**每天 20:15～20:30 不要呼叫**。
- 退款上限為訂單金額。**分期付款、紅利折抵只能全額退**。
- 綠界帳戶餘額不足時無法退刷。

---

## 物流（超商取貨）

來源：[門市電子地圖](https://developers.ecpay.com.tw/8795/)、[門市訂單建立](https://developers.ecpay.com.tw/8809/)、[物流狀態通知](https://developers.ecpay.com.tw/7420/)、[出貨注意事項](https://developers.ecpay.com.tw/7444/)、[常見技術 FAQ](https://developers.ecpay.com.tw/62208/)

### B2C 和 C2C 的差別（✅ 已決定用 C2C，#149）

| | B2C（大宗寄倉） | C2C（店到店） |
|---|---|---|
| 怎麼寄 | 貨送到超商**物流中心**，有收貨時段（7-ELEVEN 週一～六 8:00～14:00） | 店家拿到**任一門市**寄件 |
| 事前要求 | 全家、7-ELEVEN 要先通過「**測標**」，沒過寄件會被退回、運費自付 | 無 |
| 支援超商 | 7-ELEVEN、全家、萊爾富（**沒有 OK**） | 7-ELEVEN、全家、萊爾富（OK **暫停服務**，見下方） |
| 未取件 | 退回物流中心 | 退回寄件門市，**寄件人要帶身分證領回**（所以寄件人不能填公司名） |

**決定用 C2C**（2026-12-18，#149）：物流子類型用右欄，測試特店 `2000933`。
原本四家都開放，但 2026-12-22 查證 OK 超商 C2C 暫停服務（綠界 C2C 文件只列三家，測試環境 OK 地圖顯示「OK超商暫停服務」），**先不開放 `CVS_OK`**。寄件人要填真實姓名，申請綠界商家時要開通 C2C 店到店（#1、#2）。

### 子類型對照

| 我們的 `ShippingMethod` | B2C | C2C |
|---|---|---|
| `CVS_711` | `UNIMART` | `UNIMARTC2C` |
| `CVS_FAMILY` | `FAMI` | `FAMIC2C` |
| `CVS_HILIFE` | `HILIFE` | `HILIFEC2C` |
| `CVS_OK` | **不支援** | ~~`OKMARTC2C`~~ 暫停服務，先不開放 |

### 電子地圖（Express/map）

- 由瀏覽器 POST 到綠界，參數 `MerchantID`、`LogisticsType=CVS`、`LogisticsSubType`、`IsCollection=N`（取貨不付款）、`ServerReplyURL`、`ExtraData`（原樣帶回，最多 20 字）、`Device`（0 電腦、1 手機）。
- 選完門市，綠界讓**瀏覽器** POST 到 `ServerReplyURL`（我們的 `/ecpay/logistics/cvs-map-reply`），帶 `CVSStoreID`、`CVSStoreName`、`CVSAddress`、`CVSTelephone`、`CVSOutSide`（1 = 離島）、`ExtraData`。
- ⚠️ **回傳沒有 CheckMacValue**。門市資料要當成使用者輸入：只檢查格式，建物流單時綠界會再驗 `ReceiverStoreID`。
- ⚠️ **7-ELEVEN（`UNIMART`、`UNIMARTC2C`）不回傳門市電話**（文件的注意事項寫在 `CVSTelephone` 欄位下）。名稱、地址測試環境實測有回傳，但沒有保證，程式要能處理沒有的情況。
- 實測回傳欄位：`MerchantID`、`MerchantTradeNo`（沒送時是 `ECPay`）、`LogisticsSubType`、`CVSStoreID`、`CVSStoreName`、`CVSAddress`、`CVSTelephone`、`CVSOutSide`、`ExtraData`。
- 不能用 iframe、不能另開新視窗、不要同時開多個地圖頁；閒置超過 3 分鐘會失效。
- 選完門市到建單隔太久，門市可能已關轉，建單會失敗。

### 建立物流單（Express/Create）

後端呼叫（server-to-server），在付款成功後、出貨時建立（#76）。重要參數規則：

| 參數 | 規則 |
|---|---|
| `MerchantTradeNo` | 最多 20 碼，不可重複（和金流的編號分開，各自唯一） |
| `GoodsAmount` | ⚠️ **1～20000 元**，超過會失敗 |
| `GoodsName` | C2C 必填，最多 50（中文算 2），不能有 `^ ' \` ! @ # % & * + \ " < > \| _ [ ]` |
| `SenderName`／`ReceiverName` | ⚠️ **4～10 字元（中文 2～5 字）**，不能有數字、符號、emoji |
| `ReceiverCellPhone` | ⚠️ **10 碼、09 開頭** |
| `ReceiverStoreID` | 電子地圖拿到的門市代號 |
| `ServerReplyURL` | 物流狀態通知網址：`/ecpay/logistics/notify` |
| `IsCollection` | `N`（我們已在線上付款） |

- 程式在 `EcpayLogisticsClient`、`ShipmentService`（#76）。要設 `ECPAY_LOGISTICS_HASH_KEY`、`HASH_IV` 和寄件人 `ECPAY_LOGISTICS_SENDER_NAME`、`SENDER_PHONE`。
- `MerchantTradeNo` 用訂單編號。重複時綠界回「廠商訂單編號重覆」，程式改用查詢 API 拿回原本那張；建單失敗的編號可以再用（2026-12-31 實測）。
- ⚠️ 測試特店 2000933 是**公開共用**帳號，非正式環境一律送假的收件人姓名、電話。
- 回應是字串：成功 `1|key=value&...`（值沒有 URL encode，有 CheckMacValue），失敗 `錯誤代碼|錯誤訊息`（代碼可能是 0）。查詢不到訂單是 HTTP 500 `0|找不到訂單`。要存 `AllPayLogisticsID`（→ `shipments.logistics_id`）和 `CVSPaymentNo`（寄貨編號 → `shipments.tracking_no`）。
  7-ELEVEN C2C 另有 `CVSValidationNo`，寄件代碼 = `CVSPaymentNo` + `CVSValidationNo`。
- 綠界帳戶餘額不足時無法建單。
- 取貨不付款時超商**會核對取件人姓名**，所以收件人要填證件上的名字。

### 物流狀態通知（ServerReplyURL）

- 綠界 POST 到 `/ecpay/logistics/notify`，**有 CheckMacValue（MD5）要驗**，回 `1|OK`。
- 沒收到 `1|OK` 會重送，三次後改隔天，持續三天。通知不是即時的，久沒更新可以用查詢 API 補。
- 同一個狀態可能重複送（例如 7-ELEVEN 二次進店），要能重複處理。

| 狀態 | 7-ELEVEN B2C | 7-ELEVEN C2C | 全家／萊爾富 | 對應 `shipments.status` |
|---|---|---|---|---|
| 送達物流中心 | 2030 | 2030 | 3024 | `SHIPPED` |
| 到店 | 2063 | 2073 | 3018 | `ARRIVED` |
| 已取貨 | 2067 | 2067 | 3022 | `PICKED_UP` |
| 逾期未取 | 2074 | 2074 | 3020 | `RETURNED` |
| 二次進店 | 2098 | 2098 | — | `ARRIVED` |

完整代碼以綠界後台「物流貨態代碼查詢」為準；其他代碼先記 log 不改狀態。

### 取件期限

到店後的有效天數：7-ELEVEN 5 天、全家 6 天、萊爾富 7 天、OK 7 天。到店通知信可以寫這個期限（#26）。

---

## 電子發票（B2C）

來源：[開立發票](https://developers.ecpay.com.tw/7896/)、[參數加密方式](https://developers.ecpay.com.tw/7958/)、[作廢發票](https://developers.ecpay.com.tw/7906/)、[線上開立折讓](https://developers.ecpay.com.tw/15391/)、[作廢折讓](https://developers.ecpay.com.tw/7911/)、[查詢發票](https://developers.ecpay.com.tw/7923/)、[手機條碼驗證](https://developers.ecpay.com.tw/7886/)、[捐贈碼驗證](https://developers.ecpay.com.tw/7891/)

### 請求格式（和金流、物流不同）

```json
{ "MerchantID": "2000132", "RqHeader": { "Timestamp": 1765999999 }, "Data": "<加密字串>" }
```

- `Content-Type: application/json`，`Timestamp` 是 Unix 秒，**10 分鐘內有效**。
- `Data` = 把業務 JSON 做 **URL encode** → **AES-128-CBC、PKCS7 padding**（key = HashKey、IV = HashIV）→ Base64。
- 回應的 `TransCode=1` 只代表**收到**；要解密 `Data` 看 `RtnCode=1` 才是**成功**。
- 程式在 `EcpayInvoiceClient`、`EcpayAes`（#147），用[官方加密範例](https://developers.ecpay.com.tw/7958/)當測試向量。URL encode 大寫、小寫綠界都收，空白編成 `+` 可以。
- 金鑰是 `ECPAY_INVOICE_MERCHANT_ID`、`ECPAY_INVOICE_HASH_KEY`、`ECPAY_INVOICE_HASH_IV`。本機測試用官方加密範例頁面公開的 2000132 那組。

### 檢查手機條碼、捐贈碼（CheckBarcode、CheckLoveCode）

- 結帳頁呼叫 `POST /invoices/check`，內容和建立訂單的 `invoice` 一樣。同一個帳號 10 分鐘最多 20 次。
- 綠界失敗時回 502，前端**讓客人繼續結帳**，不要擋。
- ⚠️ 測試環境不管填什麼都回「存在」（2026-12-31 試過 `/ZZZZZZZ`、`9999999`），「不存在」的畫面要自己模擬。

### 開立發票（/B2CInvoice/Issue）

付款成功後由後端排程開立（`InvoiceIssuer`，#25），大約一分鐘內開好；失敗會自動重試，被綠界拒絕的寫 error log 並拉長間隔（最長 6 小時）。

⚠️ 測試環境的 2000132 是**公開共用**帳號，別人也查得到，所以非正式環境一律送 `test@example.com`，不送客人的 Email。

主要欄位：

| 欄位 | 規則 | 建議 |
|---|---|---|
| `RelateNumber` | 最多 50 字，**唯一不可重複**，大小寫視為相同 | 用訂單編號 |
| `CustomerEmail` | 和 `CustomerPhone` 至少一個 | 訂單的 email |
| `Print` | `0` 不印、`1` 要印（綠界不代印代寄） | `0` |
| `Donation` | `1` 捐贈，要填 `LoveCode`，不能印、不能有統編 | 使用者選 |
| `CarrierType` | 空 = 無載具、`1` 綠界會員載具、`2` 自然人憑證、`3` 手機條碼 | 預設 `1`；手機條碼先用 CheckBarcode 驗；**有統編時一定要有載具或印紙本**，我們用 `1` |
| `CustomerIdentifier` | 統一編號 8 碼，有統編時不能捐贈。無載具又不印會被拒絕（`5000028`，2026-12-31 在測試環境確認）；印紙本要另收抬頭和地址 | 使用者選填 |
| `TaxType` | `1` 應稅 | `1` |
| `SalesAmount` | 含稅整數，**= 所有 `ItemAmount` 加總** | `orders.total`（含運費要列成一個品項） |
| `Items[]` | `ItemName`、`ItemCount`、`ItemWord`（單位）、`ItemPrice`、`ItemAmount` | 從 `order_items` 帶，**加一項運費** |
| `InvType` | `07` 一般稅額 | `07` |

- 回應：`InvoiceNo`（10 碼）、`InvoiceDate`、`RandomNumber`（4 碼隨機碼）。
- **不會重複開**：`RelateNumber` 重複時綠界回 `5070357`（大小寫不同也算），這時用 GetIssue 查回原本那張。2026-12-31 在測試環境確認。
- 查不到發票時 GetIssue 回 `2`；字軌用完回 `5070350`（測試帳號是共用的，偶爾會發生）。**正式上線前要在綠界後台設定字軌，每兩個月一期。**
- 發票通知信可以由綠界後台設定自動寄送，就不用自己寫 InvoiceNotify。

### 作廢與折讓（退貨時，#31）

| 情況 | 用哪個 |
|---|---|
| 整筆退貨、還在申報期限內 | **作廢** `/B2CInvoice/Invalid`（`InvoiceNo`、`InvoiceDate`、`Reason`） |
| 部分退貨，或已過作廢期限 | **折讓** |

- **作廢期限**：每個**奇數月 13 日 23:59:59** 之後，前兩個月的發票就不能作廢（例如 3/14 起不能作廢 1、2 月的發票），只能折讓。
- 發票**已經折讓過就不能直接作廢**，要先作廢所有折讓。
- **線上折讓**（`/B2CInvoice/AllowanceByCollegiate`）：綠界寄信給買家，**買家 72 小時內點連結同意**才算開立，同意後綠界 POST 到我們的 `ReturnURL`（有 CheckMacValue，回 `1|OK`）。不需要寄紙本。
- **紙本折讓**（`/B2CInvoice/Allowance`）：立即開立，但要寄紙本折讓單給買家簽名寄回 → 我們不用。
- 折讓可以部分金額、可以多次，總額不超過發票金額。

---

## 待決定與待修改

讀文件找出、和目前規劃不一致的地方，已在 2026-12-18 開成 issue 或留言在原本的 issue：

| 項目 | Issue | 負責 |
|---|---|---|
| ~~物流用 B2C 還是 C2C~~ → **已決定 C2C**；商品金額超過 **20,000 元**在結帳時擋下（`ORDER_TOO_LARGE`） | #149 | shy＋張 |
| `CvsStore` 的門市名稱、地址改選填（綠界沒保證一定回傳；原本寫 7-ELEVEN 不回傳是誤讀，見 #144） | #144 | 甫 |
| openapi.yaml 補上綠界回呼的驗證規則：`cvs-map-reply` **沒有簽章**、付款通知要判斷 `SimulatePaid` | #145 | 張 |
| 收件人姓名 **4～10 字元（中文 2～5 字）**、手機 **09 開頭 10 碼** | #146 | 甫＋shy |
| 結帳加發票選項：載具、捐贈碼、統編 | #147 | 甫＋shy＋張 |
| 重新付款要用新的 `MerchantTradeNo`（每次付款一筆 `payments`） | #148 | 甫 |
| `invoices` 資料表的欄位 | #75（已留言） | 甫 |
| 金流、物流、發票**各一組**金鑰，共 9 個環境變數 | #72（已留言） | 潘 |
| Cloudflare：不能用 IP 白名單、`/ecpay/**` 不能開挑戰、回呼建議不經 CDN | #84（已留言） | 潘＋張 |
| 發票**預設載具**：建議綠界會員載具（`CarrierType=1`） | #147 | 張 |
