CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE TABLE shops (
 id UUID PRIMARY KEY, name VARCHAR(160) NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE customers (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 shop_id UUID NOT NULL REFERENCES shops(id),
 name VARCHAR(160) NOT NULL, phone VARCHAR(40), notes TEXT,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), archived_at TIMESTAMPTZ
);
CREATE INDEX idx_customers_shop_name ON customers(shop_id, lower(name));
CREATE INDEX idx_customers_shop_phone ON customers(shop_id, phone);
CREATE TABLE debt_ledger (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 shop_id UUID NOT NULL REFERENCES shops(id),
 customer_id UUID NOT NULL REFERENCES customers(id),
 entry_type VARCHAR(20) NOT NULL CHECK (entry_type IN ('DEBT','REPAYMENT','ADJUSTMENT')),
 amount NUMERIC(14,2) NOT NULL CHECK (amount > 0),
 description VARCHAR(500) NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_ledger_customer_date ON debt_ledger(customer_id, created_at DESC);
CREATE INDEX idx_ledger_shop_date ON debt_ledger(shop_id, created_at DESC);
INSERT INTO shops(id,name) VALUES ('11111111-1111-4111-8111-111111111111','My Spaza Shop');
