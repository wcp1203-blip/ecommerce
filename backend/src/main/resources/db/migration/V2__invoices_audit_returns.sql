-- V2：電子發票（#75、#147）、後台稽核紀錄（#136）、退貨（#28、#30）
-- 已經合併的 migration 不能再改（Flyway 會檢查內容有沒有變），要改欄位請開新的 V3。

-- ───────────── 電子發票 ─────────────
-- 一張訂單一張發票。建立訂單時就建立一筆 PENDING（存客人選的載具、捐贈、統編），
-- 付款成功後由張的開立發票（#25）填上發票號碼，改成 ISSUED。
CREATE TABLE invoices (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id            bigint      NOT NULL UNIQUE REFERENCES orders (id),
    -- 送給綠界的 RelateNumber（唯一、最多 50 字，大小寫視為相同）。用訂單編號
    relate_number       varchar(50) NOT NULL,
    -- 綠界的 CarrierType：NULL 無載具、'1' 綠界會員載具、'2' 自然人憑證、'3' 手機條碼
    carrier_type        text        CHECK (carrier_type IN ('1', '2', '3')),
    carrier_num         text,       -- 手機條碼或自然人憑證號碼（綠界會員載具不用）
    donation            boolean     NOT NULL DEFAULT false,
    love_code           text,       -- 捐贈碼 3–7 位數字
    customer_identifier varchar(8), -- 統一編號
    status              text        NOT NULL DEFAULT 'PENDING'
                        CHECK (status IN ('PENDING', 'ISSUED', 'VOID')),
    invoice_no          varchar(10) UNIQUE,  -- 例如 AB12345678
    invoice_date        timestamptz,
    random_number       varchar(4),
    void_reason         text,
    voided_at           timestamptz,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    -- 綠界規則：捐贈要有捐贈碼、不能有統編、不能有載具
    CHECK (NOT donation OR (love_code IS NOT NULL AND customer_identifier IS NULL AND carrier_type IS NULL)),
    CHECK (donation OR love_code IS NULL),
    -- 手機條碼、自然人憑證要有號碼；綠界會員載具和無載具不用
    CHECK ((carrier_type IN ('2', '3')) = (carrier_num IS NOT NULL)),
    -- 開立後才有發票號碼
    CHECK (status = 'PENDING' OR invoice_no IS NOT NULL)
);
-- RelateNumber 大小寫視為相同，所以用 lower() 建唯一索引
CREATE UNIQUE INDEX invoices_relate_number_key ON invoices (lower(relate_number));

-- 折讓（部分退貨，或已過作廢期限時，#31）。線上折讓要買家 72 小時內同意才算開立
CREATE TABLE invoice_allowances (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    invoice_id   bigint      NOT NULL REFERENCES invoices (id),
    allowance_no varchar(16) UNIQUE,  -- 綠界折讓單號（16 碼），送出後才有
    amount       integer     NOT NULL CHECK (amount > 0),
    status       text        NOT NULL DEFAULT 'PENDING_CONSENT'
                 CHECK (status IN ('PENDING_CONSENT', 'ISSUED', 'VOID')),
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX invoice_allowances_invoice_id_idx ON invoice_allowances (invoice_id);

-- ───────────── 稽核紀錄 ─────────────
-- 後台改了什麼、誰改的、什麼時候改的（#136）。只能新增，不能修改或刪除：
-- 應用程式沒有改刪的功能，資料庫也用 trigger 擋，就算有人直接下 SQL 也改不了。
CREATE TABLE audit_logs (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- 操作者 users.id；系統自動做的（例如逾時取消）是 NULL。
    -- 不加 FOREIGN KEY：會員被刪掉時紀錄也要留著
    actor_id    bigint,
    action      text        NOT NULL,  -- 例如 PRODUCT_UPDATED、ORDER_STATUS_CHANGED
    target_type text        NOT NULL,  -- 例如 PRODUCT、VARIANT、ORDER、RETURN
    target_id   text        NOT NULL,
    before      jsonb,                 -- 改之前的值（新增時是 NULL），不放密碼、token、完整個資
    after       jsonb,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_logs_target_idx ON audit_logs (target_type, target_id, created_at DESC);
CREATE INDEX audit_logs_created_at_idx ON audit_logs (created_at DESC);

CREATE FUNCTION audit_logs_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_logs 只能新增，不能修改或刪除';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_logs_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION audit_logs_append_only();
-- TRUNCATE 不會觸發 row trigger，另外擋
CREATE TRIGGER audit_logs_no_truncate
    BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION audit_logs_append_only();

-- ───────────── 退貨 ─────────────
-- 目前只做整筆退貨（#28）。流程：REQUESTED（客人申請）→ APPROVED（後台核准）→ REFUNDED（張的綠界退款成功，#29、#30）
--                                              └→ REJECTED（後台駁回）
CREATE TABLE return_requests (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id    bigint      NOT NULL REFERENCES orders (id),
    user_id     bigint      NOT NULL REFERENCES users (id),
    reason      text        NOT NULL,
    status      text        NOT NULL DEFAULT 'REQUESTED'
                CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED', 'REFUNDED')),
    reviewer_id bigint,      -- 審核的管理員 users.id
    review_note text,
    reviewed_at timestamptz,
    refunded_at timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CHECK ((status = 'REQUESTED') = (reviewed_at IS NULL)),
    CHECK ((status = 'REFUNDED') = (refunded_at IS NOT NULL))
);
-- 一張訂單同時只能有一筆進行中或已完成的退貨；被駁回的可以重新申請
CREATE UNIQUE INDEX return_requests_order_active_key ON return_requests (order_id) WHERE status <> 'REJECTED';
CREATE INDEX return_requests_status_idx ON return_requests (status, created_at);
CREATE INDEX return_requests_user_id_idx ON return_requests (user_id, created_at DESC);
