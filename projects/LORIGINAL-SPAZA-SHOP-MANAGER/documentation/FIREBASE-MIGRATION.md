# Firebase migration notes

## Firestore data model

- `shops/{ownerUid}`: one shop per Firebase Authentication owner; contains owner profile and shop settings.
- `shops/{ownerUid}/customers/{customerId}`: customer identity and archive status.
- `shops/{ownerUid}/customers/{customerId}/ledger/{entryId}`: append-only DEBT and REPAYMENT entries.

The Firebase Auth UID is the shop document ID. The rules require the signed-in UID to match the shop's `ownerUid`. A client cannot update or delete ledger entries. Customer balances are calculated from ledger entries instead of stored as editable totals.

## Migration / release gates

- Create Firebase project and register Android app.
- Enable Email/Password Authentication.
- Create Firestore database in the chosen region.
- Set mobile Firebase config in local and EAS environments.
- Deploy and test Firestore rules.
- Import any retained PostgreSQL shop/customer/ledger data; do not delete Render/PostgreSQL until verified.
- Decide how existing owner accounts will be imported or reset. Do not assume existing Spring BCrypt passwords can be used directly by Firebase Auth.
- Run mobile typecheck, Expo dependency checks, backend-independent CI and EAS production build.
- Complete POPIA, privacy notice, data retention, account recovery, backup/export and security review before accepting real shop debt data.

## Current limitation

This branch prepares the app for Firebase but still requires a real Firebase project configuration and a data migration run. The old backend directory and Render deployment are retained temporarily as rollback/data-export sources; they are no longer the mobile app's API target.
