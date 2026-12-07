# Not production ready

Before real customer data or public deployment:
- Implement authentication and owner/employee authorisation.
- Derive shop access from authenticated membership, not a client-supplied shop ID.
- Remove wildcard CORS and configure trusted origins.
- Use HTTPS and managed secrets; rotate development credentials.
- Add audit logs and reversible correction workflows.
- Add idempotency keys to prevent duplicate transactions on retries.
- Implement offline local storage and conflict-safe sync.
- Configure encrypted backups and test restores.
- Review privacy notices, retention/export/deletion and POPIA obligations.
- Add rate limiting, monitoring and deployment hardening.

Development database credentials are intentionally simple and must never be reused in production.
