# LFT Database Design

## 1. Overview

LFT uses PostgreSQL. The local development database is `lft_db`. The application connects as the restricted role `lft_app`.

The database uses domain schemas to separate responsibilities.

## 2. Schemas

| Schema | Domain | Status |
|---|---|---|
| `accounts` | Users, auth, refresh tokens | Implemented |
| `market` | Instruments and market data | Schema exists; tables planned |
| `strategies` | Strategy definitions | Schema exists; tables planned |
| `trading` | Signals, orders, fills, positions | Schema exists; tables planned |
| `risk` | Limits, policies, decisions | Schema exists; tables planned |
| `analytics` | Reports, metrics | Schema exists; tables planned |
| `ai` | AI research artefacts | Schema exists; tables planned |
| `audit` | Audit events | Schema exists; tables planned |

## 3. Applied migrations

| Version | File | Purpose |
|---|---|---|
| V1 | `V1__connection_check.sql` | Empty baseline (applied, do not modify) |
| V2 | `V2__create_system_users.sql` | `accounts.system_users` table |
| V3 | `V3__create_refresh_tokens.sql` | `accounts.refresh_tokens` table |
| V4 | `V4__add_user_role_and_updated_at_trigger.sql` | `role` column on `system_users`; `updated_at` trigger |

**Never modify an applied migration.** Add a new versioned migration for every schema change.

## 4. Table: `accounts.system_users`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | Primary key |
| `email` | VARCHAR(255) | Unique, normalized lowercase |
| `password_hash` | VARCHAR(255) | BCrypt-12 hash; never plaintext |
| `first_name` | VARCHAR(100) | Trimmed |
| `last_name` | VARCHAR(100) | Trimmed |
| `role` | VARCHAR(50) | Default `USER` |
| `active` | BOOLEAN | Account active flag |
| `created_at` | TIMESTAMPTZ | Set at creation, immutable |
| `updated_at` | TIMESTAMPTZ | Maintained by DB trigger |

Index: `idx_system_users_email` on `email`.

## 5. Table: `accounts.refresh_tokens`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | Primary key |
| `user_id` | UUID | FK → `system_users.id` ON DELETE CASCADE |
| `token_hash` | VARCHAR(255) | SHA-256 hex of the raw token; unique |
| `family_id` | UUID | Groups a rotation chain for reuse detection |
| `expires_at` | TIMESTAMPTZ | Token expiry |
| `created_at` | TIMESTAMPTZ | Immutable creation time |
| `revoked_at` | TIMESTAMPTZ | NULL = active; set on rotation or logout |
| `replaced_by_id` | UUID | FK → `refresh_tokens.id`; tracks the successor token |

Indexes: `idx_refresh_tokens_user_id`, `idx_refresh_tokens_family_id`.

The raw refresh token is **never stored**. Only the SHA-256 hex digest is persisted.

## 6. Database access

| Property | Value |
|---|---|
| JDBC URL | `jdbc:postgresql://localhost:5432/lft_db` |
| Username | `lft_app` |
| Password | `${LFT_DB_PASSWORD}` environment variable |
| Flyway default schema | `accounts` |
| Hibernate DDL mode | `validate` |

Hibernate `validate` checks mappings against the database but does not modify the schema.

## 7. Database security

- Use `lft_app`, not the `postgres` superuser, for all application runtime connections.
- Grant only the permissions the application needs on each schema.
- Never commit passwords or connection strings.
- Restrict PostgreSQL network access.
- Avoid logging password hashes, tokens or personal data.
- Back up the database regularly and test restoration.

## 8. Planned data domains

Before creating tables in these schemas, define ownership, indexes, retention, privacy and volume requirements:

- User roles and permission extensions.
- Broker connections and encrypted credential references.
- Instruments, candles, ticks and data-source metadata.
- Strategy definitions, versions, parameters and test results.
- Signals, risk decisions, orders, fills and positions.
- Risk limits, exposure tracking and trading-session controls.
- AI research jobs, source references and reviewed outputs.
- Immutable append-only audit events.
