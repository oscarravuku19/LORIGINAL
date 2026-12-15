# PostgreSQL → Firebase one-time migration

This tool is deliberately separate from the mobile app. It copies existing owners, shop settings, customers and complete ledger history to Firestore, and imports existing Spring BCrypt password hashes into Firebase Authentication using the BCRYPT import algorithm.

## Prerequisites

- A full backup of the Render PostgreSQL database.
- A configured Firebase project with Cloud Firestore.
- A service account with Firebase Authentication user import and Firestore write permissions. Keep its JSON file outside the repository.
- Node.js 22+.

## Run a dry run first

From `migration-tools`:

```powershell
npm install
$env:SOURCE_DATABASE_URL="your Render PostgreSQL external connection string"
$env:FIREBASE_PROJECT_ID="your Firebase project ID"
$env:GOOGLE_APPLICATION_CREDENTIALS="C:\secure\firebase-service-account.json"
npm run migrate
```

The default mode only counts and reports source records. It does not write to Firebase.

## Apply

Only after checking the Firebase project ID and taking a database backup:

```powershell
npm run migrate -- --apply
```

The importer preserves owner UUIDs as Firebase Auth UIDs and maps each owner's existing shop into `shops/{uid}`. It preserves customer and ledger document IDs, archive state, transaction timestamps and due dates. Existing password hashes are imported as BCRYPT so owners can keep their existing passwords.

The script refuses to run if it finds an owner with multiple OWNER memberships or if any source UID already exists in Firebase. Resolve either condition explicitly rather than risking a partial or duplicate import.

After import, compare source and destination counts, verify customer balances and credits, overdue calculations, statements, owner sign-in and cross-shop access. Keep Render/PostgreSQL available read-only until all checks pass.
