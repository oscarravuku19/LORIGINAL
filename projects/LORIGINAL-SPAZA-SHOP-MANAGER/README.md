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
A demo shop named "My Spaza Shop" is created by the migration. Add a customer, open their profile, add debt entries, and record repayments. Balances are calculated from the ledger.

## API
- `GET /api/v1/shops/{shopId}/dashboard`
- `GET /api/v1/shops/{shopId}/customers?search=&sort=NAME_ASC`
- `POST /api/v1/shops/{shopId}/customers`
- `GET /api/v1/shops/{shopId}/customers/{customerId}`
- `GET /api/v1/shops/{shopId}/customers/{customerId}/transactions`
- `POST /api/v1/shops/{shopId}/customers/{customerId}/debts`
- `POST /api/v1/shops/{shopId}/customers/{customerId}/repayments`

Demo shop ID: `11111111-1111-4111-8111-111111111111`

## Important
This is a development starter, not ready for real customer records or public deployment. Authentication, owner/employee permissions, offline-first sync, audit logs, idempotency, statements, alerts, backup/restore and deployment hardening still need implementation. See `documentation/SECURITY-AND-DEPLOYMENT.md`.

Monthly debt clearance is not automatic. Confirm whether the intended action is a write-off/forgiveness or merely marking a month settled after actual payment before implementing it. Never erase original ledger entries.
