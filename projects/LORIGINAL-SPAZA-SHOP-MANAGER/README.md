# LORIGINAL Spaza Shop Manager

Starter project: Expo/React Native mobile app, Spring Boot API, PostgreSQL database and setup documentation.

## Included
- Dashboard showing total outstanding customer debt
- Customer creation, search and sorting
- Customer profile and transaction history
- Add customer debt and record partial/full customer repayments
- Charcoal `#1e1e1c`, Sand `#d8cbb3`, Electric Blue `#2f6bff`
- Light/dark mode follows the device setting
- Phone and tablet responsive layout
- Spring Boot REST API, PostgreSQL and Flyway migration
- Separate shop IDs in the data model

## Excluded for now
No app purchase, subscriptions, licensing, or payment processing. **Customer repayments to the shop are included** because they are needed to calculate balances. Stock management is reserved for a later module.

## Requirements
Install Node.js LTS, Java 21 JDK, Maven 3.9+, Docker Desktop, and Expo Go on your phone.

## Start the database
From the project root in PowerShell:
```powershell
docker compose up -d db
```

## Start the backend
In another PowerShell window:
```powershell
cd backend
$env:DB_URL="jdbc:postgresql://localhost:5432/spaza_manager"
$env:DB_USERNAME="spaza_app"
$env:DB_PASSWORD="spaza_dev_password"
mvn spring-boot:run
```
Health check: http://localhost:8080/actuator/health

## Start the mobile app
In another PowerShell window:
```powershell
cd mobile
npm install
```
Edit `mobile/src/config.ts`:
- Android emulator: `http://10.0.2.2:8080`
- Physical Android/iPhone: `http://YOUR-COMPUTER-LAN-IP:8080`
- iOS simulator: `http://localhost:8080`

Your phone and computer must share Wi-Fi. Then run:
```powershell
npx expo start
```
Scan the QR code with Expo Go. For Android emulator, press `a`.

## First use
The app opens on owner sign-in. Choose **Create account** to register an owner email, password (at least 10 characters), owner name and shop name. The first account on a database claims the seeded legacy shop so existing local records remain attached; each later registration receives a separate shop. Sign in on another device with the same owner credentials to access the same shop.

The mobile app stores its session token in Expo SecureStore. Sessions expire after 30 days. Sign out from Settings → Sign-in options.

## API configuration
For local Android emulator development, the default API is `http://10.0.2.2:8080`. For a physical device, set `EXPO_PUBLIC_API_URL` to the computer's LAN URL while testing. For release builds, it must be the hosted API's HTTPS URL.

## Authentication API
- `POST /api/v1/auth/register`
- `POST /api/v1/auth/login`
- `GET /api/v1/auth/me` (Bearer token required)
- `POST /api/v1/auth/logout`

Shop endpoints are protected by a bearer session token. The backend verifies the authenticated account's shop membership on every shop route; a client-supplied shop ID alone grants no access.

## Important
Authentication and shop-membership checks are now implemented on the private-release branch, but this branch is **not yet production-ready**. Hosting, HTTPS, production database/secrets, backups, rate limiting, account recovery, audit logging, idempotency, POPIA review and full security verification remain. See `documentation/SECURITY-AND-DEPLOYMENT.md`.
Monthly debt clearance is not automatic. Confirm whether the intended action is a write-off/forgiveness or merely marking a month settled after actual payment before implementing it. Never erase original ledger entries.
