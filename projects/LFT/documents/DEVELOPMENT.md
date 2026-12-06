# LFT Development Guide

## 1. Development environment

Current local development baseline:
- Windows 11
- Java 21
- Maven wrapper
- Python 3.13 virtual environment
- Node.js and npm
- PostgreSQL 18
- Git
- Visual Studio Code

Check actual installed versions when troubleshooting. Do not assume every developer machine has the same setup.

## 2. Repository structure

```text
LORIGINAL/
├── tools/
│   └── apache-maven/
└── projects/
    └── LFT/
        ├── README.md
        ├── ARCHITECTURE.md
        ├── DATABASE.md
        ├── API.md
        ├── SECURITY.md
        ├── TRADING_ENGINE.md
        ├── AI_SYSTEM.md
        ├── DEVELOPMENT.md
        ├── backend/
        ├── frontend/
        ├── python-services/
        ├── strategies/
        ├── documents/
        └── tests/
```

## 3. Python market-data service commands

Run from `python-services/`.

Install dependencies (first time):

```powershell
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
```

Configure environment:

```powershell
Copy-Item .env.example .env
# Edit .env with your MT5 credentials if needed
```

Start the service:

```powershell
.\.venv\Scripts\python.exe run.py
```

The service starts on `http://localhost:8000`. Docs at `http://localhost:8000/docs`.

Verify import health:

```powershell
.\.venv\Scripts\python.exe -c "from app.main import app; print('OK')"
```

## 4. Backend commands

Run commands from `backend/`.

Start the application:

```powershell
.\mvnw.cmd spring-boot:run
```

Run automated tests:

```powershell
.\mvnw.cmd test
```

Compile:

```powershell
.\mvnw.cmd clean compile
```

Inspect dependencies:

```powershell
.\mvnw.cmd dependency:tree
```

## 4. Database configuration

The backend reads the PostgreSQL password from `LFT_DB_PASSWORD`.

Do not paste the password into source code, a terminal command that may be saved in shell history, Git, screenshots or documentation.

For manual `psql` use in PowerShell, the environment variable can be temporarily copied to `PGPASSWORD` for the process, then removed:

```powershell
$env:PGPASSWORD = $env:LFT_DB_PASSWORD
psql -w -U lft_app -h localhost -p 5432 -d lft_db -c "\conninfo"
Remove-Item Env:PGPASSWORD
```

## 5. Testing policy

- Add tests with each meaningful feature.
- Unit-test business logic without external dependencies where possible.
- Add integration tests for database and API behavior.
- Test validation and failure paths, not only successful paths.
- Never use live broker accounts for ordinary automated tests.
- Use mocks or a demo/sandbox integration for execution tests.
- Keep test data deterministic and isolated.

Current known test baseline: initial `SystemUserService` tests have passed locally. Confirm the current test count from the latest Maven output rather than relying on a fixed number in documentation.

## 6. Java source layout

The backend currently uses domain-oriented packages such as:
- `accounts`
- `ai`
- `analytics`
- `audit`
- `common`
- `config`
- `market`
- `risk`
- `strategies`
- `system`
- `trading`

Keep controllers thin. Put business rules in services. Use repositories for persistence. Use DTOs for API input/output rather than exposing JPA entities directly.

## 7. Coding conventions

- Use clear, descriptive class and method names.
- Keep methods focused.
- Validate external input at API boundaries.
- Use transactions for multi-step database operations.
- Avoid leaking implementation exceptions to clients.
- Keep secrets out of logs.
- Add tests for security and risk-sensitive code.
- Prefer explicit contracts between services.
- Document non-obvious trading calculations and assumptions.

## 8. Database migration workflow

1. Create a new versioned Flyway migration.
2. Review SQL and constraints.
3. Run migration against a local development database.
4. Verify resulting schema.
5. Update entity mappings and repository tests.
6. Never edit an already-applied migration; create a new migration instead.

## 9. Git workflow

Suggested branch naming:
- `main` — stable branch.
- `feature/<short-description>` — new features.
- `fix/<short-description>` — bug fixes.
- `docs/<short-description>` — documentation changes.

Before committing:
- Run tests.
- Review `git diff`.
- Confirm no passwords, tokens, local database files, build output or private data are staged.
- Use meaningful commit messages.

## 10. Documentation maintenance

Update the relevant documentation whenever:
- An architecture boundary changes.
- An API route or payload changes.
- A migration or table is added.
- Authentication or security behavior changes.
- A trading rule or risk policy changes.
- A component moves from planned to implemented.

Only mark a feature as implemented after it exists and has been tested.
