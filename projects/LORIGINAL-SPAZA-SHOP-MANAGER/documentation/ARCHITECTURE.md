# Architecture

- Mobile: Expo + React Native + TypeScript.
- API: Java 21 + Spring Boot REST.
- Database: PostgreSQL; migrations via Flyway.
- `shops` isolates shop ownership in the schema.
- `customers` belongs to a shop.
- `debt_ledger` stores separate DEBT and REPAYMENT entries.
- Customer balance is derived from the ledger, not overwritten.

Future modules should be kept separate: inventory/products/stock movements, suppliers, statements/reports, alerts, authentication/roles and audit logs. Link future product purchases to ledger entries without coupling the debt ledger to a product catalogue.
