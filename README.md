# SettleX — Intelligent Group Expense Management & Debt Settlement Engine

SettleX is a full-stack web application for splitting shared expenses and settling debts with
the fewest possible transfers. Groups record expenses with equal, exact, percentage or custom
share splits; balances are computed in integer paise; and a settlement engine produces a
"who pays whom" plan using either greedy matching or an exact minimum-transfer solver.
Corrections, reversals and settlement confirmations are audited, idempotent and protected
against duplicate submissions.

> **Scope of money handling.** SettleX suggests transfers and records member confirmations as
> bookkeeping entries (`externallyVerified = false`). It does **not** connect to any payment
> provider or move money.

---

## 1. Features

**Accounts and security**
- Register / login with BCrypt password hashing and HS256 JWT access tokens.
- Logout revokes the token's `jti` until expiry (Redis, with a local fallback when Redis is off).
- Roles: `USER` and `GROUP_ADMIN` (granted when a user creates a group); per-group roles
  `ADMIN` / `MEMBER`. Group data is isolated: non-members get `403`.
- Group admins can manage group details, members and view the audit trail.

**Groups and members**
- Create groups with one fixed currency per group (currencies are never mixed or converted).
- Add registered users by email; remove a member only when their net balance is zero and they
  are not the last admin.
- Unique constraints prevent duplicate membership.

**Expenses**
- Multiple payers per expense; four split methods: `EQUAL`, `EXACT`, `PERCENTAGE` (basis
  points), `SHARES` (integer units). Remainders use the deterministic largest-remainder method
  so shares always sum exactly to the amount.
- Invariants enforced on the server: Σ payers = amount and Σ shares = amount; payer and
  participant must be current members; currency must equal the group currency.
- History with pagination, search (`q`), filters (status, category, date range) and sorting.
- **Corrections** (`PUT`) require a reason, bump `revision`, keep before/after snapshots in the
  audit log and use optimistic locking. **Reversals** keep the row as `REVERSED` and remove its
  effect from balances and analytics. Nothing is hard-deleted.

**Balances and settlement**
- `net = paid − share` per member, derived from active expenses. Sum of all net balances is
  always zero.
- Settlement preview with `AUTO`, `GREEDY` or `EXACT`:
  - **Greedy** — priority-queue matching, `O(n log n)`, at most `n − 1` transfers, deterministic,
    valid but **not guaranteed minimal**.
  - **Exact** — subset DP, `O(n·2ⁿ)`, guaranteed minimum number of transfers, limited to 16
    non-zero balances (clamped config); above the limit the optimizer falls back to greedy and
    records the algorithm actually used.
- Settlement lifecycle: `PENDING` → `CONFIRMED` or `CANCELLED`. A new preview or any expense
  change cancels pending plans. Confirmation locks the settlement, re-checks the plan against
  fresh database balances, and creates one `payment_records` row per transfer
  (`uq_payment_records_transfer`).
- Confirmation is idempotent, duplicate-confirm attempts return `409`, and a client can send
  `Idempotency-Key` on seven mutating endpoints (`X-Idempotent-Replayed` header on replay).

**Analytics and dashboard**
- Dashboard across groups: totals per currency (preferred currency overview + other
  currencies), group cards, recent expenses, spending trend, category breakdown, pending
  settlement alerts.
- Group analytics: total, average and largest expense, category breakdown, 12-month trend,
  paid vs share by member, settlement history.
- Cached read models: Redis (or in-memory fallback) with TTL 60 s / 60 s / 30 s and eviction
  after transaction commit. Financial decisions always recompute balances from PostgreSQL.

**Frontend (React SPA)**
- 12 screens: Login, Registration, Dashboard, Groups, Group overview, Members, Add/Edit
  expense, Expense history, Balances, Settlement recommendations, Analytics, Profile.
- Light/dark theme (persisted, pre-paint applied), responsive layout with sidebar / mobile
  drawer, loading and error states with retry, toast notifications, Recharts visualisations
  fed only by backend aggregations.

**Operations and quality**
- Flyway-managed schema on PostgreSQL; integration tests run the same migration on H2 in
  PostgreSQL mode.
- Swagger UI / OpenAPI.
- Multi-stage Dockerfiles (non-root backend runtime, nginx SPA fallback), `docker-compose.yml`
  with PostgreSQL, Redis, backend and frontend plus health checks and `.env`-driven secrets.
- GitHub Actions CI for backend (`mvn verify`) and frontend (`npm ci`, build, tests).
- 133 backend tests (JUnit 5, Mockito/Spring Boot Test) and 37 frontend tests (Vitest +
  Testing Library).

---

## 2. Tech stack

| Layer | Technologies |
|---|---|
| Backend | Java 17, Spring Boot 3.5.16, Spring Web, Spring Security, Spring Data JPA (Hibernate), Bean Validation, Spring Cache, Spring Data Redis, jjwt 0.12.7, springdoc-openapi 2.10.2, Flyway, PostgreSQL driver, Maven |
| Tests (backend) | JUnit 5, Spring Boot Test, MockMvc, H2 in PostgreSQL mode |
| Frontend | React 18.3, TypeScript 5.7, Vite 6, React Router 6, Tailwind CSS 3.4, Recharts 2, Lucide React |
| Tests (frontend) | Vitest 3, Testing Library, jsdom, jest-dom |
| Data | PostgreSQL 16 (production target), Redis 7 (optional cache + token blacklist) |
| Infra | Docker, Docker Compose, nginx, GitHub Actions |

---

## 3. Project structure

```
SettleX/
├── README.md
├── .env.example                 # every env var docker compose needs (placeholders only)
├── .gitignore
├── docker-compose.yml           # postgres + redis + backend + frontend
├── .github/workflows/ci.yml     # backend and frontend CI jobs
├── docs/
│   ├── architecture.md          # components, request lifecycle, caching, deployment, CI
│   ├── database-design.md       # ER diagram, tables, constraints, indexes, state machines
│   ├── settlement-algorithm.md  # greedy vs exact DP, limits, tests, lifecycle
│   ├── api-documentation.md     # endpoints, payloads, status codes, curl examples
│   ├── design-decisions.md      # 23 decision records incl. known limitations
│   └── interview-preparation.md # 36 Q&A grounded in the implementation
├── backend/
│   ├── pom.xml, mvnw, mvnw.cmd, .mvn/
│   ├── Dockerfile, .dockerignore
│   └── src/
│       ├── main/java/com/settlex/{algorithm,audit,common,config,controller,dto,entity,exception,mapper,repository,security,service,validation}
│       ├── main/resources/application.yml
│       ├── main/resources/db/migration/V1__init.sql
│       └── test/java/com/settlex/{algorithm,integration,security,support,validation}
└── frontend/
    ├── package.json, package-lock.json, vite.config.ts, tsconfig.json, tailwind.config.js, index.html
    ├── Dockerfile, nginx.conf, .dockerignore
    └── src/{api,components,context,lib,pages,test}
```

---

## 4. Running with Docker Compose

> Requires Docker with the Compose plugin. **Verified** with Docker Desktop 29.9.3 / Docker
> Compose v5.7.1 on Windows 11 (see §8). Host ports 5432, 6379, 8080 and 8081 must be free, so
> stop any local backend and PostgreSQL first. The backend image installs no packages; its
> health check uses the busybox `wget` that already ships with Alpine.

```bash
cd SettleX
cp .env.example .env          # then edit .env and replace every placeholder value
docker compose up --build
```

| URL | What |
|---|---|
| http://localhost:8081 | SettleX web app (nginx) |
| http://localhost:8080 | REST API |
| http://localhost:8080/swagger-ui.html | Swagger UI |
| http://localhost:8080/actuator/health | Health probe |

Compose starts PostgreSQL 16 and Redis 7 (both health-checked), then the backend (Flyway
migrates on startup), then the frontend. `VITE_API_BASE_URL` (default
`http://localhost:8080`) is passed as a build arg because Vite bakes it into the bundle.
`.env` values required by compose: `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`,
`REDIS_PASSWORD`, `JWT_SECRET` (≥ 32 bytes), `VITE_API_BASE_URL`; optional:
`JWT_TTL_SECONDS`, `CACHE_REDIS_ENABLED`, `SETTLEMENT_EXACT_MAX_MEMBERS`, `CORS_ALLOWED_ORIGINS`.

To try the app after startup:
1. Register two users (for example in two browser profiles) at `/register`.
2. User 1 creates a group (currency INR) and adds User 2 by email.
3. Add an expense paid by User 1, split equally between both.
4. Open **Balances** (User 2 owes half) → **Settle up** → **Generate plan** → **Confirm as paid**.
5. Check **Analytics**, the **Dashboard**, and try correcting or reversing the expense and
   regenerating the plan.

---

## 5. Running locally without Docker

**Prerequisites:** JDK 17, Node 20+ (Node 22 tested), PostgreSQL 16 (required by the backend;
there is no in-memory profile for normal runs).

### 1. Database (first time only)

Start PostgreSQL 16 so that it listens on `127.0.0.1:5432`. Then create the role and database
with any SQL client, for example `psql` from a standard PostgreSQL install:

```bash
psql -U postgres -c "CREATE ROLE settlex LOGIN PASSWORD 'settlex';"
psql -U postgres -c "CREATE DATABASE settlex OWNER settlex;"
```

### 2. Backend

These are the exact commands that worked in the verification run (Windows 11, Git Bash,
JDK 17.0.20 Eclipse Adoptium, Maven wrapper 3.9.16). Run them from the `backend` folder:

```bash
cd backend
export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot"   # any JDK 17
export PATH="$JAVA_HOME/bin:$PATH"
./mvnw -B -DskipTests package

export DB_URL="jdbc:postgresql://127.0.0.1:5432/settlex"
export DB_USERNAME="settlex"
export DB_PASSWORD="settlex"
export CACHE_REDIS_ENABLED="false"
export JWT_SECRET="settlex-local-verification-secret-key-0123456789-abcdefghijklmnopqrstuvwxyz"
export SERVER_PORT="8080"
"$JAVA_HOME/bin/java.exe" -jar target/settlex-backend-1.0.0.jar --server.address=127.0.0.1
```

On Linux or macOS use `java -jar target/settlex-backend-1.0.0.jar --server.address=127.0.0.1` with
the same variables. `--server.address=127.0.0.1` keeps the API on this computer only; remove it
if other devices must reach the API.
Replace `JWT_SECRET` with your own random string of at least 32 bytes for any real deployment.

Flyway creates the schema on the first start (the log shows `Successfully applied 1 migration`;
later starts show `Schema "public" is up to date`). Startup takes about 12–17 s. Check it:

```bash
curl http://127.0.0.1:8080/actuator/health
# {"status":"UP","groups":["liveness","readiness"]}
```

Notes from the verified run:

- `CACHE_REDIS_ENABLED=false` uses the in-memory cache and local token blacklist. It also turns
off the Redis health check, so `/actuator/health` is `UP` without a Redis server (see §8).
- On Windows, stop the backend with `Ctrl+C` before you run `./mvnw package` again. The running
process locks `target/settlex-backend-1.0.0.jar`, and the build then fails at the repackage step.
- No PostgreSQL install was needed for the verification run: the official PostgreSQL 16.2
Windows binaries were started from a temp folder with `initdb` and `pg_ctl start` on
`127.0.0.1:5432`, and the role and database were created with a small JDBC snippet because
that binary set has no `psql`. Any PostgreSQL 16 server on `127.0.0.1:5432` works the same way.

### 3. Frontend

```bash
cd frontend
npm install --no-audit --no-fund
npm run dev        # http://127.0.0.1:5173, API base defaults to http://localhost:8080
```

Set `VITE_API_BASE_URL` in `frontend/.env.local` if the API runs elsewhere, and add that
frontend origin to `CORS_ALLOWED_ORIGINS` on the backend.

---

## 6. Configuration

| Env var | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/settlex` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `settlex` / `settlex` | Database credentials |
| `DB_POOL_SIZE` | `10` | HikariCP max pool size |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost` / `6379` / empty | Redis connection |
| `CACHE_REDIS_ENABLED` | `true` | `false` → in-memory cache + local token blacklist, and the Redis health check is off |
| `CACHE_BALANCES_TTL` / `CACHE_ANALYTICS_TTL` / `CACHE_DASHBOARD_TTL` | `60` / `60` / `30` s | Cache TTLs |
| `JWT_SECRET` | dev placeholder (override in real deployments) | HS256 key, ≥ 32 bytes; startup fails if shorter |
| `JWT_TTL_SECONDS` | `3600` | Access token lifetime |
| `SETTLEMENT_EXACT_MAX_MEMBERS` | `16` | Exact solver limit; clamped to 16 |
| `IDEMPOTENCY_TTL_HOURS` | `24` | Stored idempotent responses lifetime |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://127.0.0.1:5173` | Comma-separated browser origins |
| `SERVER_PORT` | `8080` | HTTP port |
| `VITE_API_BASE_URL` (frontend, build-time) | `http://localhost:8080` | API base URL inside the bundle |

---

## 7. Tests and builds

### Backend

```bash
cd backend
export JAVA_HOME="/path/to/jdk-17"
./mvnw test                 # 133 tests
./mvnw -DskipTests package  # executable jar in target/
```

| Test class | Tests | Focus |
|---|---|---|
| `GreedySettlementAlgorithmTest` | 12 | greedy validity, determinism, edge cases, tie-breaking |
| `ExactSettlementAlgorithmTest` | 10 | optimality, counter-example (greedy 4 vs exact 3), limits |
| `SettlementPropertyTest` | 62 | randomized validity/determinism/bounds + brute-force minimality oracle |
| `SplitCalculatorTest` | 8 | equal and largest-remainder splits, exact sums |
| `ExpenseValidatorTest` | 11 | payer/share invariants, membership, currency, splits |
| `JwtServiceTest` | 7 | issue/parse, expiry, tampering, issuer, secret length |
| `AuthAndSecurityIntegrationTest` | 4 | register/login/logout, revoked token, 401/403, group isolation |
| `ExpenseBalanceIntegrationTest` | 7 | CRUD, all four split types, correction, reversal, balances |
| `SettlementIntegrationTest` | 6 | preview/history/confirm, invalidation, stale plan, 17-member fallback |
| `IdempotencyAndConcurrencyIntegrationTest` | 6 | replay, payload mismatch, key release, duplicate confirm, concurrent creates |

Integration tests use `@ActiveProfiles("test")`: H2 in PostgreSQL mode, Flyway applies
`V1__init.sql`, Redis disabled.

### Frontend

```bash
cd frontend
npm ci
npm run build     # tsc --noEmit && vite build
npm test          # vitest run — 37 tests in 6 files
```

Frontend tests: `src/lib/format.test.ts`, `src/lib/expenseForm.test.ts`,
`src/api/client.test.ts`, `src/pages/LoginPage.test.tsx`, `src/pages/DashboardPage.test.tsx`,
`src/pages/SettlementsPage.test.tsx`.

---

## 8. Verification status (honest)

**Verified on Windows 11 (JDK 17.0.20, Node 22.14, Maven wrapper 3.9.16, PostgreSQL 16.2 locally; Docker Desktop 29.9.3 / Docker Compose v5.7.1 with PostgreSQL 16.16 and Redis 7 in containers):**

| Check | Result |
|---|---|
| Backend `mvn -B test` (Maven 3.9.16; `./mvnw` resolves to the same version) | **133 tests, 0 failures, 0 errors** — BUILD SUCCESS |
| Backend `mvn -B -DskipTests package` | **SUCCESS**, `target/settlex-backend-1.0.0.jar` (72 MB) |
| Backend start against **real PostgreSQL 16.2** | **Started**; Flyway applied `V1__init.sql` (version 1, `success = true`); `GET /actuator/health` → `200 {"status":"UP",...}` with `CACHE_REDIS_ENABLED=false` |
| End-to-end API flow against PostgreSQL 16.2 | **45/45 checks passed** (run twice, each time on fresh users and a fresh group; the first run reported 44/45 because the check script expected the wrong response shape for add member — the API and the docs agree on `GroupDetailResponse`): health, register 3 users, duplicate register `409`, weak password `400`, wrong password `401`, login (email is not case-sensitive), `/users/me`, no token `401`, create group + `GROUP_ADMIN` promotion, non-member `403`, add member + duplicate `409`, two expenses + history, balances (total 120000, outstanding 30000, net +30000 / −30000, sum zero), analytics, dashboard, settlement preview (`EXACT`, 1 transfer B → A, 30000), preview replay with the same key (`X-Idempotent-Replayed: true`), confirm (`CONFIRMED`, one payment record, `externallyVerified: false`), confirm replay, duplicate confirm `409`, pending settlement cleared, settlement history, audit log `SETTLEMENT_CONFIRMED`, logout + revoked token `401` |
| Rows read back from PostgreSQL | 6 users, 2 groups, 4 expenses, 2 settlements, 2 payment records; passwords stored as BCrypt `$2a$10$` hashes; settlement row: `Bala Iyer -> Asha Rao, 30000 minor, UPI, externallyVerified=false` |
| Data survives a backend restart | After a full stop and start: login `200`, group with total 120000, confirmed settlement and payment record read back, dashboard overview `INR 120000 / owed 30000` |
| Browser check (Vite dev server + live backend) | **Register** page created a user and opened the dashboard with API data; **Login** page signed a second user in and opened the dashboard |
| Frontend `npm run build` (`tsc --noEmit && vite build`) | **SUCCESS** — bundle built (Vite warns the single JS chunk is ~752 kB minified / ~206 kB gzip) |
| Frontend `npm test` (`vitest run`) | **37 tests passed in 6 files** |
| `docker compose config -q` (with placeholder env vars) | **SUCCESS** — compose file and `.env` interpolation are valid |
| `docker compose up -d --build` (with a local `.env`) | **All 4 containers healthy** — `settlex-postgres`, `settlex-redis`, `settlex-backend`, `settlex-frontend`; backend ran with `CACHE_REDIS_ENABLED=true`, Flyway applied `V1__init.sql` to PostgreSQL 16.16, `GET /actuator/health` → `200 {"status":"UP",...}`, 0 `ERROR` lines in backend logs; frontend image built from Node 20 + nginx 1.27 |
| End-to-end API flow against the compose stack | **45/45 checks passed** on a fresh PostgreSQL volume with Redis enabled |
| Redis 7 path (`CACHE_REDIS_ENABLED=true`) | `/actuator/health` → `503 DOWN` with the `settlex-redis` container stopped, `200 UP` after it started again; after the API flow Redis held `settlex:jwt:blacklist:<jti>` (revoked token from logout) and `groupBalances::1` (cached balances); both keys survived a Redis restart (AOF volume `redis-data`) |
| Compose frontend at `http://localhost:8081` | nginx served `/` and `/login` (SPA fallback) with `200`; the built bundle contains `http://localhost:8080`; in a separate incognito tab, login on port 8081 opened the dashboard, and the groups, group overview, balances and settlements pages showed live data with every API call returning `200` |

**Fixed during this verification:** with `CACHE_REDIS_ENABLED=false`, Spring Boot's Redis
health indicator still ran, so `/actuator/health` returned `503 DOWN` although the in-memory
cache worked. `application.yml` now sets
`management.health.redis.enabled: ${CACHE_REDIS_ENABLED:true}`, which is what the test profile
already did. The backend test suite was re-run after the change: 133/133.

**Fixed during Docker verification:** the first `docker compose up --build` failed in the
backend runtime stage. `eclipse-temurin:17-jre-alpine` now ships Alpine 3.24, and
`apk add --no-cache curl` failed after ~18 minutes on the slow network here
(`...APKINDEX.tar.gz: v2 database format error`, then `unable to select packages`). The
backend image now installs no packages: `backend/Dockerfile` and the compose backend health
check use the busybox `wget` that already exists in the Alpine image (the frontend image
already did). After this change the backend image built and its health check passed.

**Not verified / not executed here:**

- The GitHub Actions workflow has not run on GitHub yet.
- Redis was verified through Docker only; no native Redis server for Windows was installed.
  A Redis outage is tested only up to `/actuator/health` turning `DOWN`; the backend then
  keeps running, but the in-memory cache and token blacklist are used only when
  `CACHE_REDIS_ENABLED=false`.
- The compose stack was stopped with `docker compose down -v` after verification, and the
  local PostgreSQL + backend run was started again, so `http://localhost:8081` is not running
  now. The local `.env` used for the test stays in the project folder (it is git-ignored and
  holds local test passwords only).
- The browser click tool does not submit forms in this environment, so the register, login
  and settlement confirmation forms were submitted with `form.requestSubmit()` (the plan
  buttons themselves were clicked). The expense create/edit form, member removal, profile
  save and group create form were not exercised in the browser; their endpoints are covered
  by the API flow and the automated tests.

---

## 9. Documentation

- [docs/architecture.md](docs/architecture.md) — components, request lifecycle, security,
  caching, transactions, frontend architecture, deployment topology, CI.
- [docs/database-design.md](docs/database-design.md) — ER diagram, table-by-table design,
  constraints, indexes, derived values, state machines.
- [docs/settlement-algorithm.md](docs/settlement-algorithm.md) — balance math, greedy vs exact
  DP, safety limits, what the tests prove, settlement lifecycle, split arithmetic.
- [docs/api-documentation.md](docs/api-documentation.md) — every endpoint, payloads, validation
  rules, status codes, idempotency, curl walkthrough.
- [docs/design-decisions.md](docs/design-decisions.md) — decision records with trade-offs and a
  candid list of limitations.
- [docs/interview-preparation.md](docs/interview-preparation.md) — 36 interview questions with
  answers tied to the actual classes.

---

## 10. Known limitations

- The PostgreSQL 16.2 runtime path, Redis (`CACHE_REDIS_ENABLED=true`) and the Docker Compose
  stack are verified (§8). The local run uses `CACHE_REDIS_ENABLED=false`, so it needs no Redis;
  Redis is used in the compose stack.
- No refresh-token flow; the access token expires after `JWT_TTL_SECONDS`.
- Exact settlement supports up to 16 non-zero balances; larger groups get a valid greedy plan
  that is not guaranteed minimal.
- No partial settlement confirmation and no external payment integration (`externallyVerified`
  is always `false`).
- Audit logs are exposed via API for group admins only (no UI screen, no retention job yet).
- The SPA sends a fresh `Idempotency-Key` per request; double clicks are prevented by the
  button's loading state, but a manual retry after a timeout would use a new key.
- Frontend is a single JS bundle (Recharts imported eagerly); route-level code splitting is a
  possible improvement.
- The frontend calls the API directly (no Vite proxy), so CORS must be configured per origin.
