# LFT Database Design

## 1. Database overview

LFT uses PostgreSQL. The local development database is named `lft_db`. The application connects using the restricted PostgreSQL login role `lft_app`, rather than the PostgreSQL superuser.

The database is divided into domain schemas to keep responsibilities separate.

## 2. Schemas

| Schema | Domain | Current status |
|---|---|---|
| `accounts` | Application users and identity | Initial user table implemented |
| `market` | Instruments and market data | Schema created; domain tables planned |
| `strategies` | Strategy definitions and versions | Schema created; domain tables planned |
| `trading` | Signals, orders, fills and positions | Schema created; domain tables planned |
| `risk` | Limits, policies and risk decisions | Schema created; domain tables planned |
| `analytics` | Reports and performance metrics | Schema created; domain tables planned |
| `ai` | AI research metadata and artefacts | Schema created; domain tables planned |
| `audit` | Audit events | Schema created; domain tables planned |

## 3. Implemented table: `accounts.system_users`

The initial user table contains:

| Column | Type | Purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `email` | `VARCHAR(255)` | Unique normalized email |
| `password_hash` | `VARCHAR(255)` | BCrypt hash; never plaintext |
| `first_name` | `VARCHAR(100)` | User first name |
| `last_name` | `VARCHAR(100)` | User last name |
| `active` | BOOLEAN | Account active flag |
| `created_at` | TIMESTAMPTZ | Creation timestamp |
| `updated_at` | TIMESTAMPTZ | Last update timestamp |

The `id` column has a database default using `gen_random_uuid()`, although the current service also assigns a UUID before saving. The email column is unique and required.

## 4. Migrations

Flyway manages schema evolution. Migration files are located at:

```text
backend/src/main/resources/db/migration/
```

Applied migrations are recorded in `accounts.flyway_schema_history`.

Current known migration history:
- `V1__connection_check.sql` — initial connection-check migration; its file was emptied after application to preserve the applied migration checksum.
- `V2__create_system_users.sql` — creates `accounts.system_users`.

Important:
- Never modify a migration after it has been applied.
- Add a new versioned migration for every schema change.
- Review SQL before applying it to persistent or production databases.
- Back up important data before destructive migrations.

## 5. Database access

The application configuration uses:
- JDBC URL: `jdbc:postgresql://localhost:5432/lft_db`
- Username: `lft_app`
- Password: supplied through `LFT_DB_PASSWORD`
- Flyway default schema: `accounts`
- Flyway schemas: all eight domain schemas
- Hibernate DDL mode: `validate`

`ddl-auto=validate` means Hibernate checks entity mappings against the database; it does not create or update the schema automatically.

## 6. Database security

- Do not use the `postgres` superuser as the application's runtime account.
- Grant only the database and schema permissions required by the application.
- Never commit passwords or connection secrets.
- Restrict network access to PostgreSQL.
- Use encrypted connections where required by the deployment environment.
- Back up the database and test restoration.
- Avoid logging password hashes, credentials or sensitive personal data.

## 7. Planned data domains

The following are design areas, not finalized table definitions:
- User roles, permissions, verification and recovery.
- Broker connections and encrypted credential references.
- Instruments, candles, ticks and data-source metadata.
- Strategy definitions, versions, parameters and test results.
- Signals, risk decisions, orders, fills and positions.
- Account-level exposure, risk limits and trading sessions.
- AI research jobs, source references and reviewed outputs.
- Immutable or append-oriented audit events.

Before creating these tables, define ownership, retention, indexes, constraints, time-series volume and privacy requirements.
