CREATE TABLE accounts.refresh_tokens (
    id              UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID        NOT NULL
                                REFERENCES accounts.system_users(id) ON DELETE CASCADE,
    token_hash      VARCHAR(255) NOT NULL UNIQUE,
    family_id       UUID        NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at      TIMESTAMPTZ,
    replaced_by_id  UUID        REFERENCES accounts.refresh_tokens(id)
);

CREATE INDEX idx_refresh_tokens_user_id
    ON accounts.refresh_tokens(user_id);

CREATE INDEX idx_refresh_tokens_family_id
    ON accounts.refresh_tokens(family_id);

COMMENT ON TABLE accounts.refresh_tokens IS
    'Stores hashed refresh tokens. Raw tokens are never persisted.';
