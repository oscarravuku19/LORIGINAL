CREATE TABLE owner_accounts (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 email VARCHAR(254) NOT NULL UNIQUE,
 password_hash VARCHAR(100) NOT NULL,
 owner_name VARCHAR(160),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE shop_memberships (
 user_id UUID NOT NULL REFERENCES owner_accounts(id) ON DELETE CASCADE,
 shop_id UUID NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
 role VARCHAR(20) NOT NULL DEFAULT 'OWNER' CHECK (role IN ('OWNER','STAFF')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 PRIMARY KEY(user_id,shop_id)
);
CREATE TABLE auth_sessions (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 user_id UUID NOT NULL REFERENCES owner_accounts(id) ON DELETE CASCADE,
 token_hash CHAR(64) NOT NULL UNIQUE,
 expires_at TIMESTAMPTZ NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 revoked_at TIMESTAMPTZ
);
CREATE INDEX idx_auth_sessions_token ON auth_sessions(token_hash) WHERE revoked_at IS NULL;
