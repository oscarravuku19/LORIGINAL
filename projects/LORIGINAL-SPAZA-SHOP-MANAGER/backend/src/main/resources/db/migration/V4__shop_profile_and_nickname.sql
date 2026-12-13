ALTER TABLE shops ADD COLUMN shop_nickname VARCHAR(10);
UPDATE shops SET shop_nickname='My Shop' WHERE shop_nickname IS NULL OR BTRIM(shop_nickname)='';
ALTER TABLE shops ALTER COLUMN shop_nickname SET NOT NULL;
ALTER TABLE shops ADD CONSTRAINT chk_shop_nickname_length CHECK (char_length(BTRIM(shop_nickname)) BETWEEN 1 AND 10);

ALTER TABLE shop_settings ADD COLUMN owner_name VARCHAR(160);
ALTER TABLE shop_settings ADD COLUMN owner_phone VARCHAR(40);
ALTER TABLE shop_settings ADD COLUMN owner_email VARCHAR(254);
