# SettleX – Architecture

## 1. High-level view

SettleX is a two-tier web application: a stateless Spring Boot REST API backed by PostgreSQL
(and optionally Redis for caching/revocation) and a React single-page application served as
static files.

```mermaid
flowchart LR
    subgraph Browser["Browser"]
        SPA["React SPA<br/>React 18 · TypeScript · Vite · Tailwind · Recharts"]
    end

    subgraph Runtime["docker compose (local stack)"]
        FE["frontend<br/>nginx :8081 (prod) / Vite :5173 (dev)"]
        API["backend<br/>Spring Boot 3.5 · Java 17 · :8080"]
        PG[("PostgreSQL 16<br/>schema via Flyway")]
        RD[("Redis 7<br/>cache + JWT blacklist")]
    end

    SPA -->|"HTTP :80 / :5173"| FE
    FE -->|"serves static bundle"| SPA
    SPA -->|"fetch JSON + Bearer JWT"| API
    API -->|"JPA / HikariCP"| PG
    API -->|"cache-aside, jti blacklist"| RD
```

- The browser talks **directly** to the API at `VITE_API_BASE_URL` (default
  `http://localhost:8080`); CORS is configured on the backend.
- PostgreSQL is always the source of truth. Redis is optional: when
  `settlex.cache.redis-enabled=false` the backend uses an in-memory cache manager and a local
  token blacklist map, which keeps tests and local runs dependency-free.
- The API is stateless: no HTTP session, no server-side conversation state. Identity is a
  signed JWT, revocation is a `jti` entry with TTL.

## 2. Backend package layout

All backend code lives under `com.settlex`:

| Package | Responsibility |
|---|---|
| `SettleXApplication` | `@SpringBootApplication`, enables scheduling (`IdempotencyService.purgeExpiredRecords`) |
| `config` | `SecurityConfig` (filter chain, CORS, BCrypt), `CacheConfig` (Redis or in-memory cache, error handler), `JsonRedisSerializer`, `OpenApiConfig` |
| `security` | `JwtService` (issue/parse HS256 tokens), `JwtAuthenticationFilter`, `SecurityUser` (principal), `TokenBlacklistService`, `RestAuthenticationEntryPoint`, `RestAccessDeniedHandler` |
| `controller` | Thin REST layer: `AuthController`, `UserController`, `GroupController`, `ExpenseController`, `BalanceController`, `SettlementController`, `AnalyticsController`. Maps HTTP ↔ DTOs, wraps idempotent actions |
| `service` | Business use cases: `AuthService`, `UserService`, `GroupService`, `GroupAccessService`, `ExpenseService`, `BalanceService`, `SettlementService`, `AnalyticsService`, `DashboardService`, `IdempotencyService`, `CacheInvalidationService` |
| `repository` | Spring Data JPA repositories with explicit queries (batch `findByExpenseIdIn`, `findByIdForUpdate`, aggregate queries) |
| `entity` | JPA entities and enums (`User`, `Group`, `GroupMember`, `Expense`, `ExpensePayer`, `ExpenseSplit`, `Settlement`, `SettlementTransfer`, `PaymentRecord`, `AuditLog`, `IdempotencyRecord`, enums) |
| `dto` | Immutable request/response records grouped in holder classes + `PageResponse<T>` |
| `mapper` | `UserMapper`, `ExpenseMapper` (incl. audit snapshots), `SettlementMapper` |
| `algorithm` | Pure, framework-free logic: `SplitCalculator`, `BalanceCalculator`, `GreedySettlementAlgorithm`, `ExactSettlementAlgorithm`, `SettlementOptimizer`, `SettlementValidator`, `SettlementPlan`, `SettlementTransferSuggestion` |
| `validation` | `ExpenseValidator` (financial invariants, share computation), `ValidatedExpense` |
| `exception` | Domain exceptions + `GlobalExceptionHandler` producing `ApiError` |
| `audit` | `AuditService` (append-only audit rows inside the caller's transaction) |
| `common` | `IdempotentResponses` (201/200 with `X-Idempotent-Replayed` header) |

Dependencies point inward: controllers → services → repositories/entities, and algorithms have
no Spring or JPA imports at all, which is why they can be unit-tested at full speed and reused
inside services.

## 3. Request lifecycle

### 3.1 Authentication

```mermaid
sequenceDiagram
    participant C as Client
    participant F as JwtAuthenticationFilter
    participant B as TokenBlacklistService
    participant R as UserRepository
    participant S as SecurityContext

    C->>F: Authorization: Bearer <jwt>
    F->>F: jwtService.parse(token) — signature, issuer, exp
    alt invalid or expired
        F->>S: clear context (request continues unauthenticated → 401 on protected routes)
    else valid
        F->>B: isBlacklisted(jti)?
        alt not revoked
            F->>R: findById(sub)
            R-->>F: current user row
            F->>S: SecurityUser(id, email, ROLE_<role>)
        end
    end
```

- `JwtAuthenticationFilter` runs before `UsernamePasswordAuthenticationFilter`.
- The principal (`SecurityUser`) is rebuilt from the **current database row** on every request,
  so a role change (for example promotion to `GROUP_ADMIN` after creating a group) applies to
  the next request without re-login, and a deleted user's token stops working.
- `RestAuthenticationEntryPoint` and `RestAccessDeniedHandler` return the JSON `ApiError`
  format for `401` / `403`.

### 3.2 Authorization layers

1. **Route level** (`SecurityConfig`): only register/login, Swagger/OpenAPI and health are
   public; everything else requires authentication.
2. **Method level** (`@PreAuthorize("hasRole('GROUP_ADMIN')")`): group update, add/remove
   member, audit logs.
3. **Resource level** (`GroupAccessService.requireMember` / `requireAdmin` called by every
   group-scoped service and controller): the caller must be a member (or admin) of *that*
   group. A user who is not a member receives `403`, a missing group receives `404`.
4. **Record level** (`ExpenseService.authorizeMutation`): only the expense creator or a group
   admin may correct or reverse an expense.

### 3.3 Write path example – create expense

```mermaid
sequenceDiagram
    participant C as Client
    participant EC as ExpenseController
    participant I as IdempotencyService
    participant ES as ExpenseService
    participant V as ExpenseValidator
    participant DB as PostgreSQL
    participant A as AuditService
    participant SS as SettlementService
    participant CI as CacheInvalidationService

    C->>EC: POST /api/groups/7/expenses + Idempotency-Key
    EC->>I: execute(user, endpoint, key, payload, 201, ...)
    I->>DB: reserve key (REQUIRES_NEW, unique constraint)
    I->>ES: action in its own transaction
    ES->>DB: membership + group currency
    ES->>V: validate sums, compute shares
    ES->>DB: insert expense, payers, splits; flush
    ES->>A: EXPENSE_CREATED(snapshot)
    ES->>SS: invalidatePendingSettlements(group, actor, reason)
    ES->>CI: evictGroupAfterCommit(group) — runs after commit
    ES-->>I: ExpenseResponse
    I->>DB: store status 201 + response body (REQUIRES_NEW)
    I-->>EC: IdempotentResult(replayed=false)
    EC-->>C: 201 + X-Idempotent-Replayed: false
```

Transactions are declared on service methods with `@Transactional`. Runtime exceptions roll
back the business transaction; the idempotency reservation lives in separate `REQUIRES_NEW`
transactions so it can survive/compensate independently. Audit rows are written inside the
business transaction, so they commit or roll back together with the change.

## 4. Cross-cutting concerns

### 4.1 Validation

- **Syntactic validation**: Bean Validation on DTO records (`@NotBlank`, `@Size`, `@Email`,
  `@Pattern`, `@Max`, `@Min`, …) plus `@Validated` on controllers for request-parameter
  constraints. Failures → `400 VALIDATION_FAILED` with `fieldErrors`.
- **Semantic/financial validation**: `ExpenseValidator` (payer sum, share sum, membership,
  group currency, future dates, percentage basis points, share units, maximum amount).
  Failures → `422 BUSINESS_RULE_VIOLATION`.
- The frontend mirrors the same rules in `src/lib/expenseForm.ts` for instant feedback only.

### 4.2 Error handling

All exceptions are converted by `GlobalExceptionHandler` into `ApiError`. The mapping table is
in `api-documentation.md`. Unexpected exceptions log the stack trace server-side and return a
generic message (`server.error.include-stacktrace: never`, `include-message: never`).

### 4.3 Caching

| Cache | Key | TTL | Populated by | Invalidated by |
|---|---|---|---|---|
| `groupBalances` | group id | 60 s (`CACHE_BALANCES_TTL`) | `BalanceService.getGroupBalances` | any group/expense/settlement mutation |
| `groupAnalytics` | group id | 60 s (`CACHE_ANALYTICS_TTL`) | `AnalyticsService.getGroupAnalytics` | any group/expense/settlement mutation |
| `dashboard` | user id | 30 s (`CACHE_DASHBOARD_TTL`) | `DashboardService.getDashboard` | mutations, evicting all current group members (and the newly added/removed user) |

- `CacheInvalidationService` registers eviction with `TransactionSynchronization.afterCommit()`
  so readers cannot re-cache pre-commit values in the window before commit.
- `BalanceService.computeFreshBalances` always reads the database and is used by settlement
  preview/confirm and member removal, where a stale balance would change money outcomes.
- `CacheConfig.cachingConfigurer()` installs a `CacheErrorHandler` that logs and swallows cache
  errors: a Redis outage degrades performance, never correctness or availability.
- With Redis enabled, values are serialized by `JsonRedisSerializer` as `className\n<json>`
  and keys are plain strings. With Redis disabled (tests, local runs) a
  `ConcurrentMapCacheManager` with the same cache names is used.

### 4.4 Concurrency and integrity

| Mechanism | Where | Purpose |
|---|---|---|
| `@Version` optimistic locking | all mutable entities; flush right after expense update | reject losing concurrent corrections with `409 CONCURRENT_MODIFICATION` |
| `findByIdForUpdate` on `groups` | group update, add/remove member, settlement preview | serialise membership changes and "one pending plan per group" |
| `findByIdForUpdate` on `settlements` | confirm, supersede, invalidate | confirm/cancel once |
| Unique constraints | `uq_users_email`, `uq_group_members`, `uq_expense_payers`, `uq_expense_splits`, `uq_payment_records_transfer`, `uq_idempotency` | last line of defence against duplicates |
| Idempotency keys | 7 mutating endpoints | safe client retries (see `design-decisions.md` §10) |
| Fresh-balance re-check | settlement confirm, member removal | plan must still match the ledger |
| Check constraints | amounts, enums, currency length, distinct transfer users | invalid rows cannot exist |

### 4.5 Logging and observability

- SLF4J/Logback via Spring Boot defaults; audit events are persisted in `audit_logs`.
- Spring Boot Actuator exposes `/actuator/health` (and `/actuator/info`), used by the Docker
  health check. Health details are hidden (`show-details: never`).
- No metrics/tracing backend is wired in (out of scope for this project).

## 5. Frontend architecture

```
frontend/src
├── api/            client.ts (fetch wrapper, ApiError, token storage), endpoints.ts, types.ts
├── components/     ui.tsx (primitives), Layout.tsx (shell, route guards), GroupLayout.tsx (group tabs),
│                   charts.tsx (chart theme helpers)
├── context/        AuthContext, ThemeContext, ToastContext
├── lib/            format.ts (money/date formatting, decimal↔minor parsing), expenseForm.ts (form model + validation)
├── pages/          LoginPage, RegisterPage, DashboardPage, GroupsPage, GroupOverviewPage, MembersPage,
│                   ExpensesPage, ExpenseFormPage, BalancesPage, SettlementsPage, AnalyticsPage, ProfilePage
└── test/           setup.ts (jest-dom, ResizeObserver mock for Recharts, cleanup)
```

**Routes** (`App.tsx`):

| Path | Page | Guard |
|---|---|---|
| `/login`, `/register` | Login, Registration | public only (redirect to `/` when signed in) |
| `/` | Dashboard | authenticated |
| `/groups` | Groups list + create group | authenticated |
| `/groups/:groupId` | Group overview (default tab) | authenticated + member (server enforces) |
| `/groups/:groupId/members` | Members | same |
| `/groups/:groupId/expenses` | Expense history (search, filters, sort, pagination, details, reverse) | same |
| `/groups/:groupId/expenses/new` | Add expense | same |
| `/groups/:groupId/expenses/:expenseId/edit` | Correct expense | same |
| `/groups/:groupId/balances` | Balances | same |
| `/groups/:groupId/settlements` | Settlement recommendations & history | same |
| `/groups/:groupId/analytics` | Analytics (Recharts) | same |
| `/profile` | Profile | authenticated |
| `*` | Not found | authenticated shell |

**Data flow.**
- `AuthContext` owns `user`, `initializing`, `login`, `register`, `logout`, `updateUser`. On
  startup, if a token exists in `localStorage` (`settlex.token`), it calls `GET /api/users/me`;
  a `401` from any authenticated request triggers the registered unauthorized handler, which
  clears the token and user, and `ProtectedRoute` redirects to `/login` with the original path
  in router state.
- `GroupLayout` loads `GET /api/groups/{id}` once, renders the tab bar and shares
  `{ group, reload, applyGroup }` through `Outlet` context (`useGroupContext()`). Child pages
  call `reload()` after mutations (reverse, remove member) or `applyGroup(updated)` when an
  endpoint returns the fresh group detail (add member, edit group, create group).
- Each page owns its loading/error/data state with an explicit `PageLoader` and `ErrorBanner`
  with retry.
- Mutating endpoints send an `Idempotency-Key` header generated by `newIdempotencyKey()`
  (`crypto.randomUUID` with a fallback).

**Theming and layout.** Tailwind with `darkMode: 'class'`; `ThemeContext` persists
`settlex.theme` in `localStorage` and an inline script in `index.html` applies the class before
first paint. `AppLayout` provides a fixed sidebar on `lg+`, a slide-over menu on small screens,
a sticky top bar with theme toggle and profile link, and a `max-w-7xl` content area.

**Money handling in the UI.** The API returns integer minor units; `formatMoney` converts to a
display string only. Decimal inputs are parsed by `parseDecimalToMinor` (regex + string
splitting, safe-integer bounds) and converted back by `minorToInput`. The form's "split equally"
helpers use `distributeEqually` so prefilled payer and participant inputs already sum exactly.

**Charts.** Recharts is used for the dashboard (monthly area chart, category donut) and group
analytics (monthly trend, category donut, paid-vs-share bars). All values come from backend
aggregations; `useChartTheme()` supplies grid/axis/tooltip colours for light and dark mode.

## 6. Deployment topology (local stack)

`docker-compose.yml` defines four services on one bridge network:

| Service | Image / build | Ports | Health check | Depends on |
|---|---|---|---|---|
| `postgres` | `postgres:16-alpine`, named volume `postgres-data` | 5432 (optional host access) | `pg_isready` | – |
| `redis` | `redis:7-alpine`, AOF, password from `.env`, volume `redis-data` | 6379 | `redis-cli ping` | – |
| `backend` | built from `backend/Dockerfile` (Maven build → Temurin 17 JRE Alpine, non-root user) | 8080 | `wget /actuator/health` (busybox) | postgres + redis healthy |
| `frontend` | built from `frontend/Dockerfile` (Node 20 build → nginx 1.27) | 8081 → 80 | HTTP probe on `/` | backend healthy |

- `backend` runs Flyway migrations at startup (schema versioning is automatic).
- `frontend` is a pure static server: nginx serves hashed assets with long cache headers and
  falls back to `index.html` for SPA routes.
- **Note:** the compose stack was verified end to end with Docker Desktop 29.9.3 / Compose
  v5.7.1 (results in `README.md` §8). The backend runtime image installs no packages; its
  health check uses the busybox `wget` that is already in Alpine, so the build needs no apk
  mirror.

## 7. CI

`.github/workflows/ci.yml` runs on pushes to `main` and on pull requests, with two jobs:

1. **backend** – Temurin 17, Maven cache, `mvn -B verify` in `backend/` (compile, 133 tests
   including integration tests on H2, package), uploads Surefire reports as an artifact.
2. **frontend** – Node 20, npm cache, `npm ci`, `npm run build` (type-check + production
   bundle), `npm test` (Vitest).

No database service container is needed because backend tests use H2 and the in-memory cache.
