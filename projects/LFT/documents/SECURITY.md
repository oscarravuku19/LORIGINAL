# LFT Security Design

## 1. Security objectives

LFT handles user identities and is intended to interact with brokerage accounts and automated trading. Security must be designed into every component.

## 2. Application passwords

Current implementation:
- User passwords are hashed with BCrypt, configured at strength 12.
- Hashes are stored in `accounts.system_users.password_hash`.
- The service validates UTF-8 byte length before hashing to enforce BCrypt's 72-byte limit.
- Registration and login responses never include the password or hash.

Requirements (remaining):
- Enforce login rate limiting and account lockout policy.
- Monitor and alert on repeated failed authentication attempts.

## 3. Database credentials

The backend connects as `lft_app`, not `postgres`. The password is supplied through `LFT_DB_PASSWORD`. This is suitable for local development.

Production must use a managed secrets service. Never commit secrets to source control.

## 4. Authentication — implemented

### Access tokens
- Stateless signed JWT, subject = user UUID.
- Claims: `iss`, `sub`, `role`, `iat`, `exp`.
- Signed with HMAC-SHA (key size ≥ 32 bytes → HS256, 64 bytes → HS512).
- Signing key from `LFT_JWT_SECRET` (Base64-encoded).
- Validated on every request: signature, issuer, expiry.
- Default lifetime: 15 minutes.

### Refresh tokens
- 256 bits from `SecureRandom`, URL-safe Base64 encoded.
- Only the SHA-256 hex digest is stored.
- Rotate on each use; old token is immediately revoked.
- Reuse detection: if a revoked+replaced token is reused, the entire family is revoked.
- Default lifetime: 7 days.

### Session management
- Stateless — no server-side HTTP session.
- CSRF is disabled; safe for stateless Bearer-token APIs where tokens are not stored in cookies.

### Planned controls
- Refresh-token lifetime rotation and sliding-window support.
- Role- and permission-based authorization (currently all users get `ROLE_USER`).
- Ownership checks on user-specific resources.
- Rate limiting for login and registration.
- Key rotation procedure.
- Email verification and password reset.

## 5. CORS

Configured via `lft.cors.allowed-origin` (defaults to `http://localhost:5173`). Only the configured origin is allowed. No wildcard CORS is acceptable in production.

Override for production: set `LFT_CORS_ORIGIN` environment variable to the actual frontend domain.

## 6. Broker credentials

Requirements (not yet implemented):
- Never reuse LFT passwords for broker login.
- Store broker secrets encrypted.
- Restrict to the MT5 adapter component.
- Support rotation and audit.

## 7. Trading safety

- No strategy or AI component may bypass the central risk gateway.
- The risk gateway is not yet implemented — live trading must remain disabled until it is complete.
- `live_trading_enabled` must default to `false`.
- Validate every order parameter server-side.
- Record all signal approvals and rejections with reasons.
- Provide an emergency stop.

## 8. Web and API security

Before production:
- Enforce HTTPS.
- Restrict CORS to the actual frontend domain.
- Apply rate limits on auth endpoints.
- Keep Actuator detail protected (`when-authorized`).
- Use secure headers.
- Audit security-relevant events.
- Keep dependencies patched.

## 9. Actuator

`management.endpoint.health.show-details=when-authorized` — health details are only exposed to authenticated requests.
Exposed endpoints: `health` and `info` only.

## 10. Release checklist

- [x] JWT implemented and tested.
- [x] Refresh-token rotation implemented and tested.
- [x] BCrypt byte-length guard implemented.
- [x] No secrets in source code.
- [x] CORS configured (not wildcard).
- [ ] Login rate limiting.
- [ ] Refresh-token sliding-window / absolute expiry.
- [ ] Role-based authorization beyond ROLE_USER.
- [ ] HTTPS enforced.
- [ ] Broker credentials protected.
- [ ] Risk gateway complete and non-bypassable.
- [ ] Audit events persisted.
- [ ] Demo trading and failure scenarios tested.
