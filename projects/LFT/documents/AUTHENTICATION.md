# LFT Authentication

## 1. Status

The JWT authentication module is fully implemented. The Maven test suite must pass and the API checks in §7 must succeed before treating any environment as operational.

## 2. Endpoints

| Method | Path | Access | Purpose |
|---|---|---|---|
| `POST` | `/api/v1/accounts/register` | Public | Register a new account |
| `POST` | `/api/v1/accounts/login` | Public | Authenticate and receive tokens |
| `POST` | `/api/v1/accounts/refresh` | Public | Rotate refresh token and get new access token |
| `POST` | `/api/v1/accounts/logout` | Public | Revoke the refresh token |
| `GET` | `/api/v1/accounts/me` | JWT required | Return the authenticated user's profile |
| `GET` | `/api/v1/system/health` | Public | Application health |

All other routes require a valid JWT access token.

## 3. Access token

- Algorithm: HMAC-SHA-256 (key length determines exact algorithm — minimum 32-byte key → HS256).
- Subject: the user's UUID.
- Claims: `iss` (issuer = `lft-backend`), `sub` (UUID), `role` (e.g. `USER`), `iat`, `exp`.
- Default lifetime: 900 seconds (15 minutes). Configurable via `lft.jwt.expiration-ms`.
- Signing secret: read from `LFT_JWT_SECRET` environment variable (Base64-encoded). Never hardcoded.
- Validation: signature, issuer, expiry. Invalid tokens return 401.
- Access tokens are **stateless** — there is no server-side revocation for access tokens. Revoke the refresh token to prevent session renewal. Shorten the access-token lifetime to reduce the window of exposure.

## 4. Refresh token

- 256 bits of cryptographically random data, URL-safe Base64-encoded.
- Only the SHA-256 hex digest is stored in `accounts.refresh_tokens`. The raw token is returned once and then discarded.
- Default lifetime: 7 days. Configurable via `lft.refresh-token.expiration-ms`.
- **Rotation**: every use issues a new token and revokes the old one. The family ID links the chain.
- **Reuse detection**: if a previously-used (revoked and replaced) token is presented, the entire token family is immediately revoked. This protects against refresh-token theft.
- Logout revokes the specific refresh token. The access token remains valid until it expires.

## 5. Registration flow

```
POST /api/v1/accounts/register
{
  "email": "user@example.com",
  "password": "A-Secure-Password-12+",
  "firstName": "Example",
  "lastName": "User"
}
```

Validation:
- Email must be valid and ≤ 255 characters. Normalized to lowercase.
- Password must be 12–72 characters. UTF-8 byte length must not exceed 72 bytes (BCrypt limit).
- First name and last name are required, each ≤ 100 characters.

Success: HTTP `201 Created`.
Duplicate email: HTTP `409 Conflict`.
Invalid input: HTTP `400 Bad Request`.

The response never includes the password hash.

## 6. Login flow

```
POST /api/v1/accounts/login
{
  "email": "user@example.com",
  "password": "A-Secure-Password-12+"
}
```

Success: HTTP `200 OK` with `accessToken`, `tokenType`, `expiresInSeconds`, `refreshToken` and a safe user profile.

Failure (wrong password, unknown email, inactive account): HTTP `401 Unauthorized` with the generic message `"Invalid email or password."`. The message does not reveal whether the email exists.

## 7. Refresh flow

```
POST /api/v1/accounts/refresh
{
  "refreshToken": "<raw-refresh-token>"
}
```

Returns a new access token and a new refresh token. The old refresh token is immediately revoked.

Errors: HTTP `401` for expired, revoked, reused, or unknown tokens.

## 8. Logout

```
POST /api/v1/accounts/logout
{
  "refreshToken": "<raw-refresh-token>"
}
```

Revokes the refresh token. The associated access token continues to function until it expires. Keep the access-token lifetime short (default: 15 minutes) to limit post-logout exposure.

Always responds HTTP `200 OK`. Silently does nothing if the token is not found or already revoked.

## 9. Current user

```
GET /api/v1/accounts/me
Authorization: Bearer <access-token>
```

Returns `id`, `email`, `firstName`, `lastName`, `role`, `createdAt`. Never returns `passwordHash` or refresh-token data.

## 10. Required environment variables

| Variable | Purpose | Example |
|---|---|---|
| `LFT_DB_PASSWORD` | PostgreSQL `lft_app` role password | — |
| `LFT_JWT_SECRET` | Base64-encoded JWT signing key | Generate as shown below |
| `LFT_CORS_ORIGIN` | Allowed CORS origin (optional) | `http://localhost:5173` |

### Generating a secure `LFT_JWT_SECRET`

```powershell
# PowerShell — generates 32 random bytes and Base64-encodes them
[Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
```

Set the result as a Windows user environment variable. Never commit it to source control.

## 11. Local testing commands

```powershell
# Register
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/v1/accounts/register `
  -ContentType "application/json" `
  -Body '{"email":"you@example.com","password":"Test-Password-2026!","firstName":"Test","lastName":"User"}'

# Login
$r = Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/v1/accounts/login `
  -ContentType "application/json" `
  -Body '{"email":"you@example.com","password":"Test-Password-2026!"}'
$token = $r.data.accessToken
$refresh = $r.data.refreshToken

# Current user
Invoke-RestMethod -Method Get -Uri http://localhost:8080/api/v1/accounts/me `
  -Headers @{Authorization="Bearer $token"}

# Refresh
$r2 = Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/v1/accounts/refresh `
  -ContentType "application/json" `
  -Body "{`"refreshToken`":`"$refresh`"}"

# Logout
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/v1/accounts/logout `
  -ContentType "application/json" `
  -Body "{`"refreshToken`":`"$refresh`"}"
```

## 12. Remaining limitations

- No login rate limiting or account lockout policy.
- No email verification or password reset.
- Access tokens cannot be individually revoked (stateless by design).
- Role system is minimal — a single `USER` role. Admin/operator roles are future work.
- No multi-device session management.
- Production must use HTTPS, a managed secrets service and key rotation.
