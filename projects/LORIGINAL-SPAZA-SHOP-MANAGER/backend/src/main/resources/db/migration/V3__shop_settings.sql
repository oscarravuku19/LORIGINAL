CREATE TABLE shop_settings (
    shop_id UUID PRIMARY KEY REFERENCES shops(id) ON DELETE CASCADE,
    high_borrowing_threshold NUMERIC(14,2) NOT NULL DEFAULT 1000.00
        CHECK (high_borrowing_threshold >= 1.00 AND high_borrowing_threshold <= 100000000.00),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO shop_settings (shop_id)
SELECT id FROM shops;
