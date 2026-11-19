-- 初始資料表，對應進度表「資料表」工作表的 10 張表。
-- 規則：
--   * 金額一律用整數（新台幣元），綠界的 TotalAmount 也是整數
--   * 時間一律 timestamptz
--   * 狀態欄位用 text + CHECK，要新增狀態就寫新的 migration 改 CHECK
--   * 已經合併到 main 的 migration 不要再改，要改就新增 V2、V3…

-- 會員帳號
CREATE TABLE users (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         text        NOT NULL,
    password_hash text        NOT NULL,
    name          text        NOT NULL,
    phone         text,
    role          text        NOT NULL DEFAULT 'CUSTOMER'
                  CHECK (role IN ('CUSTOMER', 'ADMIN')),
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);
-- email 不分大小寫唯一
CREATE UNIQUE INDEX users_email_key ON users (lower(email));

-- 商品主檔
CREATE TABLE products (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        text        NOT NULL,
    slug        text        NOT NULL UNIQUE,  -- 網址用，例如 /products/black-tee
    description text        NOT NULL DEFAULT '',
    status      text        NOT NULL DEFAULT 'DRAFT'
                CHECK (status IN ('DRAFT', 'ACTIVE', 'ARCHIVED')),
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX products_status_idx ON products (status);

-- 規格（尺寸、顏色）與庫存
CREATE TABLE product_variants (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id bigint      NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    sku        text        NOT NULL UNIQUE,
    name       text        NOT NULL,             -- 例如「M / 黑色」
    price      integer     NOT NULL CHECK (price >= 0),
    stock      integer     NOT NULL DEFAULT 0 CHECK (stock >= 0),  -- 防超賣的最後一道防線
    version    integer     NOT NULL DEFAULT 0,   -- 樂觀鎖（JPA @Version）
    active     boolean     NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX product_variants_product_id_idx ON product_variants (product_id);

-- 商品圖片（存 Cloudflare R2 網址）
CREATE TABLE product_images (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id bigint      NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    url        text        NOT NULL,
    alt        text        NOT NULL DEFAULT '',
    sort_order integer     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX product_images_product_id_idx ON product_images (product_id, sort_order);

-- 購物車（每個會員一台）
CREATE TABLE carts (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    bigint      NOT NULL UNIQUE REFERENCES users (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE cart_items (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    cart_id    bigint      NOT NULL REFERENCES carts (id) ON DELETE CASCADE,
    variant_id bigint      NOT NULL REFERENCES product_variants (id) ON DELETE CASCADE,
    quantity   integer     NOT NULL CHECK (quantity > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cart_id, variant_id)
);

-- 訂單主檔
CREATE TABLE orders (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_no        varchar(20) NOT NULL UNIQUE,  -- 給客人看、也當綠界 MerchantTradeNo（上限 20 碼英數）
    user_id         bigint      NOT NULL REFERENCES users (id),
    status          text        NOT NULL DEFAULT 'PENDING_PAYMENT'
                    CHECK (status IN ('PENDING_PAYMENT', 'PAID', 'SHIPPED',
                                      'COMPLETED', 'CANCELLED', 'REFUNDED')),
    subtotal        integer     NOT NULL CHECK (subtotal >= 0),
    shipping_fee    integer     NOT NULL DEFAULT 0 CHECK (shipping_fee >= 0),
    total           integer     NOT NULL CHECK (total >= 0),
    recipient_name  text        NOT NULL,
    recipient_phone text        NOT NULL,
    recipient_email text        NOT NULL,
    expires_at      timestamptz NOT NULL,  -- 逾時未付款就取消（#21）
    paid_at         timestamptz,
    cancelled_at    timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (total = subtotal + shipping_fee)
);
CREATE INDEX orders_user_id_idx ON orders (user_id, created_at DESC);
-- 排程找逾時訂單用
CREATE INDEX orders_pending_expires_idx ON orders (expires_at) WHERE status = 'PENDING_PAYMENT';

-- 訂單明細：存下單當時的品名與價格，不 join 回 products
CREATE TABLE order_items (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id     bigint  NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    variant_id   bigint  REFERENCES product_variants (id) ON DELETE SET NULL,  -- 只用來回補庫存
    product_name text    NOT NULL,
    variant_name text    NOT NULL,
    sku          text    NOT NULL,
    unit_price   integer NOT NULL CHECK (unit_price >= 0),
    quantity     integer NOT NULL CHECK (quantity > 0)
);
CREATE INDEX order_items_order_id_idx ON order_items (order_id);

-- 付款紀錄（綠界交易）
CREATE TABLE payments (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id          bigint      NOT NULL REFERENCES orders (id),
    provider          text        NOT NULL DEFAULT 'ECPAY',
    merchant_trade_no varchar(20) NOT NULL UNIQUE,  -- 我方送給綠界的編號
    trade_no          text        UNIQUE,           -- 綠界回傳的交易編號；UNIQUE 讓重複通知無法寫兩次
    payment_type      text,                         -- 例如 Credit_CreditCard
    amount            integer     NOT NULL CHECK (amount >= 0),
    status            text        NOT NULL DEFAULT 'PENDING'
                      CHECK (status IN ('PENDING', 'PAID', 'FAILED', 'REFUNDED')),
    paid_at           timestamptz,
    raw_notification  jsonb,                        -- 綠界通知原文，查帳用
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX payments_order_id_idx ON payments (order_id);

-- 出貨紀錄（超商門市、物流單號）
CREATE TABLE shipments (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id      bigint      NOT NULL REFERENCES orders (id),
    method        text        NOT NULL
                  CHECK (method IN ('CVS_711', 'CVS_FAMILY', 'CVS_HILIFE', 'CVS_OK', 'HOME')),
    store_id      text,        -- 超商門市代號（宅配為 NULL）
    store_name    text,
    store_address text,
    logistics_id  text UNIQUE, -- 綠界 AllPayLogisticsID
    tracking_no   text,        -- 寄貨編號
    status        text        NOT NULL DEFAULT 'PENDING'
                  CHECK (status IN ('PENDING', 'CREATED', 'SHIPPED', 'ARRIVED',
                                    'PICKED_UP', 'RETURNED')),
    shipped_at    timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CHECK (method = 'HOME' OR store_id IS NOT NULL)
);
CREATE INDEX shipments_order_id_idx ON shipments (order_id);
