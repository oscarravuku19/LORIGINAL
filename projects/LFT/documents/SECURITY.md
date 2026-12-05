# LFT Security Design

## 1. Security objectives

LFT handles user identities and is intended to interact with brokerage accounts and automated trading. Security must be designed into every component. This document records current controls and required future work.

## 2. Application passwords

Current implementation:
- User passwords are hashed with Spring Security BCrypt.
- The application configures BCrypt strength 12.
- Password hashes are stored in `accounts.system_users.password_hash`.
- The registration response does not include the password or hash.

Requirements:
- Never store plaintext passwords.
- Never log passwords or password hashes.
- Enforce password policy and request limits.
- Account for BCrypt's 72-byte input limit, not only character count.
- Use generic login failure messages to reduce account enumeration.
- Add rate limiting and abuse monitoring to authentication endpoints.

## 3. Database credentials

The local backend uses the PostgreSQL role `lft_app`, not the `postgres` superuser.

The password is supplied through the Windows user environment variable `LFT_DB_PASSWORD` and referenced by Spring configuration. This is suitable as a local development convenience, but an environment variable is not an encrypted secrets vault.

Production should use a managed secrets service or an appropriately protected secret-injection mechanism. Never commit secrets to Git, documentation, logs or screenshots.

## 4. Authentication and authorization

Current state:
- Spring Security is installed.
- Registration and health endpoints are permitted.
- HTTP Basic and form login are disabled.
- Stateless session policy is configured.
- Other routes require authentication.
- JWT issuance and validation are not yet implemented.

Planned controls:
- Short-lived signed access tokens.
- Secure refresh-token lifecycle, rotation and revocation.
- Role- and permission-based authorization.
- Ownership checks on all user-specific resources.
- Secure token storage on the frontend.
- Key rotation and signing-key protection.
- Rate limiting for login and token endpoints.

JWT signing keys must be generated securely, kept outside source control and never embedded in frontend code.

## 5. Broker credentials

Broker/MT5 credentials are distinct from LFT application passwords.

Requirements:
- Do not reuse LFT user passwords for broker login.
- Store broker secrets only if the integration requires it.
- Encrypt secrets using a managed key or secrets service.
- Restrict access to the MT5 adapter.
- Avoid returning broker credentials to the frontend after setup.
- Support credential rotation and disconnection.
- Audit credential-management actions without logging the secret itself.

## 6. Trading safety

- No strategy or AI component may bypass the central risk gateway.
- Validate instrument, quantity, price, stop-loss and take-profit parameters.
- Enforce account-level and system-level exposure limits.
- Provide trading enable/disable controls with authorization.
- Record accepted and rejected signals with reasons.
- Reconcile uncertain order outcomes before retrying.
- Provide an emergency stop procedure.
- Test in demo/paper environments before any live trading.

## 7. Web and API security

Before production:
- Enforce HTTPS.
- Configure CORS with explicit trusted origins.
- Validate all input and constrain payload sizes.
- Apply rate limits and abuse detection.
- Keep Actuator details private.
- Use secure headers.
- Review CSRF decisions in the context of the final token/cookie design.
- Avoid leaking stack traces or internal identifiers.
- Keep dependencies patched and scan for known vulnerabilities.

## 8. Audit and monitoring

Record security-relevant events such as:
- Successful and failed authentication.
- Account changes.
- Permission changes.
- Broker connection changes.
- Strategy activation/deactivation.
- Risk configuration changes.
- Trade approval, rejection and execution events.

Audit records should be protected from unauthorized modification and should not contain passwords, access tokens or raw broker secrets.

## 9. Release checklist

- [ ] JWT design and implementation reviewed.
- [ ] Refresh-token rotation and revocation tested.
- [ ] Password byte-length policy enforced.
- [ ] Login rate limiting enabled.
- [ ] Secrets removed from source and build artefacts.
- [ ] HTTPS configured.
- [ ] CORS restricted.
- [ ] Authorization and ownership tests pass.
- [ ] Broker secrets protected.
- [ ] Risk gateway cannot be bypassed.
- [ ] Audit events verified.
- [ ] Backup and recovery tested.
- [ ] Demo trading and failure scenarios tested.
