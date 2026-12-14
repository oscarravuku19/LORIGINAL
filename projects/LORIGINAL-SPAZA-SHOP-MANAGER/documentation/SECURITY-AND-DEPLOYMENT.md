# Security and deployment readiness

## Implemented on the private-release branch

- Owner registration and email/password sign-in.
- Passwords are hashed with BCrypt; plaintext passwords are never stored.
- Random bearer session tokens are stored as SHA-256 hashes and expire after 30 days.
- Authenticated shop membership is checked on every shop API route, including customer, statement, debt and repayment routes.
- A new owner receives a separate shop. The first registered owner on an existing installation claims the seeded legacy shop so its existing customer records remain accessible.
- The mobile app stores the session token using Expo SecureStore and uses a configurable API URL.
- Wildcard controller CORS has been removed.

## Still required before distributing to real shop owners

- Deploy the API behind HTTPS and configure `EXPO_PUBLIC_API_URL` to that HTTPS endpoint for the APK build.
- Use a managed production PostgreSQL database, unique production credentials and managed secret storage. Do not reuse development credentials.
- Configure backups, encryption at rest, retention and a tested restore procedure.
- Add login and registration rate limits, account recovery/password reset, session management and operational monitoring.
- Add audit logs and idempotency protection for financial transactions.
- Review privacy notices, data retention/export/deletion and POPIA obligations.
- Complete production deployment and security testing, including two independent owner accounts and cross-shop isolation.

This branch is a security implementation in progress, not a declaration that the application is production-ready. Do not distribute it for real customer records until the remaining deployment and verification work is complete.
