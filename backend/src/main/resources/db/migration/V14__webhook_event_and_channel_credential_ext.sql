-- V14: Bo sung bang webhook_event truy vet webhook san & mo rong channel_credential (M4)
-- Tham chieu: docs/huong-dan/chuan-cau-hinh-chung.md (muc 5: Quy uoc Flyway & tenant_id, muc 7: truy van theo tenant)

CREATE TABLE webhook_event (
    id                UUID         PRIMARY KEY,
    tenant_id         UUID         NOT NULL REFERENCES tenant (id),
    channel           VARCHAR(20)  NOT NULL,
    external_order_id VARCHAR(100) NOT NULL,
    event_type        VARCHAR(64)  NOT NULL,
    payload           JSONB        NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    error_code        VARCHAR(32),
    error_message     TEXT,
    order_id          UUID         REFERENCES orders (id),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_webhook_event_channel CHECK (channel IN ('SHOPEE', 'TIKTOK')),
    CONSTRAINT ck_webhook_event_status  CHECK (status IN ('SUCCESS', 'FAILED', 'DUPLICATE'))
);

-- Index truy vet theo tenant va thoi gian khi san retry (Chuan muc 5)
CREATE INDEX ix_webhook_event_tenant_created ON webhook_event (tenant_id, created_at);
CREATE INDEX ix_webhook_event_tenant_ext_order ON webhook_event (tenant_id, channel, external_order_id);

-- Bo sung chi nhanh mac dinh (nullable, FK toi branch) va webhook_secret_hash (ho tro HMAC) cho channel_credential
ALTER TABLE channel_credential
    ADD COLUMN default_branch_id   UUID REFERENCES branch (id),
    ADD COLUMN webhook_secret_hash VARCHAR(64);
