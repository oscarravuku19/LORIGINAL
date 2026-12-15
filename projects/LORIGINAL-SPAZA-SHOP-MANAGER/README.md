# LORIGINAL Spaza Shop Manager

Expo / React Native app for managing spaza-shop customer accounts, credit purchases, repayments and printable statements.

## Firebase architecture

The Firebase migration branch replaces the hosted Spring Boot REST API, PostgreSQL database and Render service with:

- **Firebase Authentication** for owner email/password accounts and persistent sign-in.
- **Cloud Firestore** for shop settings, customers and append-only transaction ledgers.
- **Firestore Security Rules** to isolate each shop's records to its authenticated owner.
- **EAS Build** for Android release builds.

The mobile app no longer calls the Render API. Customer balances and credits are derived from immutable ledger entries; the client cannot edit or delete ledger records.

## Configure Firebase (required before running or building)

1. Create a Firebase project in the Firebase Console.
2. Register a **Web app** in the Firebase project (the Expo app uses the Firebase JavaScript SDK) and copy its Web app configuration. An Android app registration is optional for this JS-SDK setup; no `google-services.json` is required.
3. In Authentication → Sign-in method, enable **Email/Password**.
4. Create the default Cloud Firestore database. For South African shops, choose **Johannesburg (`africa-south1`)** if it is offered. Choose carefully: the database location cannot be changed later. <https://firebase.google.com/docs/firestore/locations>
5. From the Web app configuration, copy the values into `mobile/.env.local`, using `mobile/.env.example` as the template. The `appId` must be the Web app ID.
6. Deploy the Firestore rules and index manifest from this project root:
   ```powershell
   npm install -g firebase-tools
   firebase login
   firebase use --add
   firebase deploy --only firestore:rules,firestore:indexes
   ```
7. Add the same six `EXPO_PUBLIC_FIREBASE_*` variables to the EAS **preview** and **production** environments before building.

Firebase client configuration is not a secret. Access control is enforced by Firestore Security Rules; never put a service-account private key or Admin SDK credential in the mobile app.

## Mobile setup

From `mobile`:

```powershell
npm install
npx expo start
```

The first run after configuring Firebase will let a shop owner create an account. Firebase Authentication keeps the session on the device; sign out is available in Settings → Sign-in options.

For an Android Play Store bundle:

```powershell
npx eas-cli@latest build --platform android --profile production
```

The production EAS profile uses the `production` environment and creates a store distribution build. Google Play Console registration and submission are separate steps.

## Data migration and cutover

Existing PostgreSQL records are **not copied automatically** by changing the mobile app. Before shutting down the old Render service or deleting the PostgreSQL database, export any shop, customer, settings and ledger data that must be retained, then run and verify a one-time import into Firestore. Existing Spring Boot password hashes also require a planned Firebase Authentication user import or account password-reset flow.

Keep the old Render service and database available read-only until the data migration is verified. Do not enter real customer debt records into the new Firebase build until the Firebase project is configured, rules are deployed and the security checks have passed.

## Features

- Shop dashboard, customer search and sorting
- Customer accounts, debt purchases and repayments
- Credit balances for overpaid accounts
- Overdue and high-borrowing customer views
- Customer statements as printable/shareable PDFs
- Shop profile and borrowing threshold settings
- Dark/light mode and tablet-responsive layout
