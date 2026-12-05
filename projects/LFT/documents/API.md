# LFT API Reference

## 1. Overview

The LFT backend exposes a versioned REST API. Local base URL:

```
http://localhost:8080
```

Production must use HTTPS. All paths are versioned under `/api/v1`.

### Response envelope

```json
{
  "success": true,
  "message": "Description.",
  "data": {},
  "timestamp": "2026-12-06T00:00:00Z"
}
```

Error responses use `"success": false` and `"data": null`.

---

## 2. Authentication endpoints

### 2.1 Register

`POST /api/v1/accounts/register`

```json
{
  "email": "user@example.com",
  "password": "A-Secure-Password-12+",
  "firstName": "Example",
  "lastName": "User"
}
```

Responses:

| Status | Condition |
|---|---|
| `201 Created` | Account created |
| `400 Bad Request` | Validation failure |
| `409 Conflict` | Email already exists |

Success data:

```json
{
  "id": "<uuid>",
  "email": "user@example.com",
  "firstName": "Example",
  "lastName": "User",
  "role": "USER",
  "createdAt": "<timestamp>"
}
```

---

### 2.2 Login

`POST /api/v1/accounts/login`

```json
{
  "email": "user@example.com",
  "password": "A-Secure-Password-12+"
}
```

Responses:

| Status | Condition |
|---|---|
| `200 OK` | Credentials valid |
| `400 Bad Request` | Validation failure |
| `401 Unauthorized` | Invalid credentials or inactive account |

Success data:

```json
{
  "tokenType": "Bearer",
  "accessToken": "<jwt>",
  "expiresInSeconds": 900,
  "refreshToken": "<raw-refresh-token>",
  "user": {
    "id": "<uuid>",
    "email": "user@example.com",
    "firstName": "Example",
    "lastName": "User",
    "role": "USER",
    "createdAt": "<timestamp>"
  }
}
```

The `accessToken` must be sent as `Authorization: Bearer <token>` on protected requests.
Store the `refreshToken` securely (e.g. `HttpOnly` cookie or secure storage). Never put tokens in URLs.

---

### 2.3 Refresh token

`POST /api/v1/accounts/refresh`

```json
{
  "refreshToken": "<raw-refresh-token>"
}
```

Responses:

| Status | Condition |
|---|---|
| `200 OK` | Rotation successful |
| `400 Bad Request` | Missing token |
| `401 Unauthorized` | Expired, revoked, reused or unknown token |

Returns the same structure as login. The old refresh token is immediately revoked. Store the new refresh token for the next rotation.

---

### 2.4 Logout

`POST /api/v1/accounts/logout`

```json
{
  "refreshToken": "<raw-refresh-token>"
}
```

Responses: always `200 OK`. Revokes the refresh token; the access token remains valid until it expires.

---

### 2.5 Current user

`GET /api/v1/accounts/me`  
Requires: `Authorization: Bearer <access-token>`

Responses:

| Status | Condition |
|---|---|
| `200 OK` | Valid token and active account |
| `401 Unauthorized` | Missing, invalid, or expired token |

Success data:

```json
{
  "id": "<uuid>",
  "email": "user@example.com",
  "firstName": "Example",
  "lastName": "User",
  "role": "USER",
  "createdAt": "<timestamp>"
}
```

---

## 3. System endpoints

### 3.1 Application health

`GET /api/v1/system/health`

Returns `200 OK` with application name and status.

### 3.2 Actuator health

`GET /actuator/health`

Spring Boot Actuator health. Full details require authentication. Do not expose sensitive datasource details publicly in production.

---

## 4. Planned endpoints (not implemented)

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/v1/market/instruments` | List supported instruments |
| `GET` | `/api/v1/strategies` | List strategies |
| `GET` | `/api/v1/trading/signals` | List signals |
| `GET` | `/api/v1/trading/positions` | List open positions |
| `GET` | `/api/v1/trading/orders` | List orders |
| `GET` | `/api/v1/analytics/performance` | Performance metrics |

---

## 5. API conventions

- Nouns for resource paths.
- Correct HTTP methods and status codes.
- UTC timestamps in ISO 8601 format.
- Paginate large collections.
- Stable error messages; no stack traces.
- Never expose hashes, tokens, broker secrets or internal identifiers.
- Authorization checks on every user-owned resource.
- Idempotent order operations where possible.
