# SettleX – Design Decisions

Each section records the context, the decision and the trade-off. The goal is that a reviewer
can see not only *what* was built but *why*, and what was deliberately left out.

---

## 1. Money is stored as integer minor units everywhere

**Decision.** All amounts are `long`/`BIGINT` in paise (1 INR = 100 paise). Column names end in
`_minor`; JSON fields end in `Minor`. No `double`, `float` or `BigDecimal` is used in the
domain. Input parsing in the frontend (`parseDecimalToMinor`) is string-based and never
multiplies floating point numbers.

**Why.** `0.1 + 0.2 != 0.3` in binary floating point. A shared-expense ledger must satisfy
`Σ payers = Σ shares = amount` exactly, otherwise balances drift by paise and a "settled"
group can show a balance of 0.0000000001. Integers make these invariants testable with `==`.

**Trade-off.** Clients must convert for display (`formatMoney`) and send integers. This is the
same approach used by payment systems (Stripe, UPI).

## 2. Percentages are basis points

**Decision.** `PERCENTAGE` splits use `percentageBp` where `10000 = 100%` (two decimal places
of a percent).

**Why.** `33.33%` cannot be represented exactly in binary floating point, and `int` percentages
would be too coarse. Basis points are integers, so "percentages must sum to exactly 100%" is an
exact integer check (`sumBp == 10000`).

## 3. Split remainders use the largest-remainder method with deterministic tie-breaks

**Decision.** `SplitCalculator`:
- EQUAL: base share + one extra paise to the first `amount % n` participants after sorting by
  user id.
- PERCENTAGE / SHARES: `exactᵢ = amount·weightᵢ / total`, `remainderᵢ = amount·weightᵢ % total`;
  leftover units go to the largest remainders; ties go to the lower user id.

**Why.** Every split must sum exactly to the amount (no lost or invented paise). Sorting by
user id makes the result reproducible regardless of request ordering, which matters for tests
and for comparing two corrected versions of an expense.

**Trade-off.** The member with the lowest id absorbs the extra paise in an equal split. This is
documented in the UI hints and is deterministic, which is preferable to randomness.

## 4. Balances are derived, never stored

**Decision.** `BalanceService` computes `paid`, `share` and `net = paid − share` from active
expenses on demand. No `balances` table exists.

**Why.** Stored balances are a second source of truth that can go stale after a correction,
reversal or bug. Derived balances cannot drift. Performance is handled with a short-lived cache.

**Trade-off.** Each uncached read aggregates expense rows for the group. For the portfolio
scale this is trivial; at large scale the same interface could be backed by materialised views
or incremental projections without changing the API.

## 5. Flyway owns the schema; Hibernate does not

**Decision.** `ddl-auto: none`; `V1__init.sql` is the only source of schema truth. SQL is kept
portable so the same migration runs on PostgreSQL and on H2 in PostgreSQL mode (tests).

**Why.** Explicit DDL with named constraints and indexes is reviewable and repeatable, and
tests execute the *same* migration as production. Named constraints (`uq_...`, `ck_...`) make
errors recognisable and document intent.

**Trade-off.** PostgreSQL-specific features (partial indexes, `EXCLUDE` constraints, JSONB
operators) are not used. `audit_logs.details` is `TEXT` JSON instead of `JSONB`.

## 6. Scalar foreign keys instead of JPA relationships

**Decision.** Entities store `Long groupId`, `Long userId`, etc. Repositories fetch related rows
in explicit batch queries (`findByExpenseIdIn`, `findAllById`) and mappers assemble DTOs.

**Why.** No lazy-loading exceptions outside transactions, no N+1 queries hidden behind getters,
no bidirectional graph serialisation problems, and every SQL query is visible in the repository
interface. It also keeps entities as plain data holders, which is easy to reason about.

**Trade-off.** More manual assembly code in services/mappers than with `@ManyToOne` plus
`@EntityGraph`. `spring.jpa.properties.hibernate.default_batch_fetch_size: 50` is configured but
not relied upon.

## 7. DTOs as nested records in holder classes

**Decision.** Request/response types are Java `record`s grouped in `AuthDtos`, `GroupDtos`,
`ExpenseDtos`, `BalanceDtos`, `SettlementDtos`, `AnalyticsDtos`, `AuditDtos`, `UserDtos`, plus
a generic `PageResponse<T>`.

**Why.** Immutable, concise, and avoids 40 tiny files. Records also make the JSON contract
obvious when reading the code.

## 8. Expense corrections and reversals instead of edits and deletes

**Decision.**
- `PUT /api/expenses/{id}` is a *controlled correction*: creator or group admin only, mandatory
  `correctionReason`, `revision` incremented, before/after snapshot stored in `audit_logs`.
- `POST /api/expenses/{id}/reverse` marks the expense `REVERSED` with a reason; the row and its
  payer/split rows are kept and excluded from balances and analytics.
- No endpoint deletes an expense.

**Why.** Shared money records need an audit trail. "Delete and re-add" loses history; a
reversal preserves what was recorded and who changed it. Reversing twice is rejected with
`409`.

**Trade-off.** The ledger grows monotonically; there is no hard-delete or GDPR erasure flow
(see limitations).

## 9. Optimistic locking for edits, pessimistic locks for plan/membership invariants

**Decision.**
- Every mutable entity has `@Version`. `ExpenseService.updateExpense` calls `saveAndFlush` right
  after changing the row so a concurrent correction fails fast with
  `409 CONCURRENT_MODIFICATION` (mapped from `ObjectOptimisticLockingFailureException`).
- `GroupRepository.findByIdForUpdate` (`SELECT … FOR UPDATE`) is used for group update, member
  add/remove, and settlement preview. `SettlementRepository.findByIdForUpdate` is used for
  confirmation and cancellation.

**Why.** Optimistic locking is cheap and sufficient when conflicts are rare (two people editing
the same expense). Some invariants span rows — "only one pending plan per group", "balance
checks before removing a member", "confirm once" — and need serialisation, so those lock the
parent row explicitly. Lock timeouts map to `409 RESOURCE_BUSY`.

## 10. Idempotency keys stored in the database

**Decision.** `IdempotencyService` reserves a key in a `REQUIRES_NEW` transaction, runs the
business action in a separate `REQUIRES_NEW` transaction, then stores status + response body.
Unique `(user_id, key, endpoint)`; SHA-256 request hash; 24 h TTL with hourly purge.

**Why.** A client that retries a timed-out `POST /expenses` must not create a duplicate expense.
Making the reservation a separate committed transaction means concurrent duplicates see the
reservation through the unique constraint and wait for the stored response. Releasing the key
on business failure keeps legitimate retries possible after fixing validation errors.

**Trade-off.** The business action runs outside the caller's transaction (fine here because
controllers call it at the top level). Failed actions are not replayed; only successes are
cached. The key is optional — non-idempotent clients simply omit it.

## 11. Settlement confirmation is all-or-nothing, and never changes balances

**Decision.** Confirming a plan marks all its transfers `CONFIRMED` and creates one
`payment_records` row per transfer, each with `externally_verified = false`. Balances are not
modified.

**Why.** A plan is derived from balances; marking it paid does not alter the underlying
expenses. Letting members confirm individual transfers would allow a plan to be half-paid
while pending, complicating invalidation if an expense changes in between. "All transfers of
this plan were paid" is the statement the product supports.

**Trade-off.** Partial payments in the real world are not modelled. A member who pays only one
transfer cannot record it alone. This is a documented scope boundary.

## 12. Settlement status machine and invalidation

**Decision.** `PENDING → CONFIRMED` (confirm) or `PENDING → CANCELLED` (superseded by a new
preview, or invalidated by an expense create/correct/reverse). Confirmation re-validates that
the stored transfers still zero the **fresh DB balances**; otherwise `409`.

**Why.** A suggestion computed before an expense change is wrong. Cancelling it eagerly and
re-checking at confirmation gives two layers of protection. Pending plans are shown in the UI
with an explicit "suggestion only" banner and the dashboard counts them as "waiting for
confirmation".

## 13. Two settlement algorithms with a truthful fallback

**Decision.** Greedy (priority queue, `O(n log n)`) and exact subset DP (`O(n·2ⁿ)`, n ≤ 16,
configurable and clamped). `AUTO` uses exact when the count of non-zero balances fits the limit,
otherwise greedy. The plan stores the algorithm actually used.

**Why.** Exact is optimal but exponential; greedy is fast and valid but not always minimal.
For typical groups (≤ 16 non-zero balances) exact is cheap (65,536 masks at n = 16) and gives
the best answer; for large groups the service degrades gracefully instead of failing or
claiming a guarantee it cannot meet.

**Trade-off.** The exact solver is limited to 16 non-zero balances. Larger groups get a valid
but possibly non-minimal plan. Alternative for future work: meet-in-the-middle or branch-and-bound,
or an ILP solver.

## 14. Stateless JWT authentication with a jti blacklist for logout

**Decision.** One HS256 access token (default 1 h) containing `sub`, `email`, `role`, `iss`,
`jti`. Logout stores `jti` in Redis with TTL = remaining token lifetime; when Redis is disabled
or unavailable, a bounded in-process map is used with the same semantics. No refresh tokens.

**Why.** Stateless verification scales and keeps the filter simple; a `jti` allows immediate
revocation on logout without storing sessions. The local fallback means logout works in tests
and local runs without Redis.

**Trade-off.** No refresh token means the user must log in again after token expiry. With
Redis disabled, blacklist state is per-instance and lost on restart (acceptable for local/test;
documented limitation for multi-instance deployments without Redis). The blacklist only needs to
live as long as the token TTL.

## 15. Platform role vs group role

**Decision.** `users.role` is `USER` or `GROUP_ADMIN`. `GROUP_ADMIN` is granted automatically
when a user creates their first group and never removed. Per-group permissions come from
`group_members.member_role` (`ADMIN` / `MEMBER`).

**Why.** `@PreAuthorize("hasRole('GROUP_ADMIN')")` gives a coarse gate at the controller, while
`GroupAccessService.requireAdmin(groupId, actorId)` enforces that the caller is an admin *of
that specific group* — a group admin of group A must not manage group B. Both checks are
applied to update-group, add/remove member and audit endpoints. All group reads call
`requireMember`.

**Trade-off.** Roles are not dynamic; there is no endpoint to promote another member to group
admin or transfer ownership (the creator remains admin). Adding a second admin endpoint would
be a small extension.

## 16. One currency per group, never converted

**Decision.** `groups.currency` is immutable after creation. Every expense must match it.
The dashboard aggregates totals **per currency** (`overview` for the user's preferred currency
plus `otherCurrencies[]`) and never sums different currencies. Group analytics charts cover one
group, so one currency.

**Why.** Converting requires exchange rates and a rate policy; adding amounts of different
currencies produces meaningless numbers. Refusing to mix is the correct financial behaviour.

## 17. Caching: two read models with short TTLs, eviction after commit

**Decision.** Cache names: `groupBalances` (60 s), `groupAnalytics` (60 s), `dashboard` (30 s,
keyed by user id). Redis (`JsonRedisSerializer`, value stored as `className\njson`) when
`settlex.cache.redis-enabled=true`, otherwise `ConcurrentMapCacheManager`. Errors in cache
operations are logged and never fail a request. Every financial mutation calls
`CacheInvalidationService` which registers eviction to run **after the transaction commits**,
evicting the group's balance/analytics entries and the dashboards of all group members.

**Why.** Balances, analytics and dashboard are read-often, change-rarely read models. Redis lets
multiple app instances share them; the in-memory fallback keeps tests and local runs simple.
Evicting after commit avoids the classic race where a concurrent reader re-caches pre-commit
data between the write and the eviction. Cache failures degrade to database reads.

**Why cached data is never used for money decisions.** Settlement preview/confirm and member
removal call `BalanceService.computeFreshBalances`, which bypasses the cache.

**Trade-off.** TTL eviction is time-based, so a reader can see a value up to 30–60 s old if an
eviction is missed (for example cache outage). The next mutation or TTL expiry corrects it, and
money-moving logic never trusts the cache.

## 18. REST errors: one shape, correct status codes, no internals leaked

**Decision.** `@RestControllerAdvice` maps every exception to `ApiError{timestamp,status,error,
code,message,path,fieldErrors?}`. Bean Validation → `400 VALIDATION_FAILED`; ledger-dependent
rules → `422 BUSINESS_RULE_VIOLATION`; state conflicts → `409`; auth → `401`/`403`; unknown →
`500 INTERNAL_ERROR` with a generic message while the stack trace is logged.

**Why.** A single error contract makes the frontend's `apiRequest` and `ApiError` simple and
predictable, and clients can branch on `code`.

## 19. Audit log as append-only rows with JSON details

**Decision.** `audit_logs` rows are written by `AuditService.log(groupId, entityType, entityId,
action, actorId, detailsMap)` inside the same transaction as the change. Group admins can read
them via `GET /api/groups/{id}/audit-logs`.

**Why.** Corrections need before/after snapshots, and settlement transitions need a trace
(who generated, superseded, invalidated, confirmed, which payment records were created).
Storing the details as JSON text keeps the table simple and portable.

**Trade-off.** There is no UI screen for audit logs yet (API only), and no retention job even
though `settlex.audit.retention-days` exists in configuration.

## 20. Testing strategy: pure unit tests + integration tests on H2

**Decision.**
- Algorithm, split, validation and JWT logic are pure and tested with JUnit 5 (including a
  randomized property test with a brute-force minimality oracle).
- Service + web + persistence flows are tested end-to-end with `@SpringBootTest` + `MockMvc` +
  H2 in PostgreSQL mode (`application-test.yml`), with Redis disabled and the in-memory cache.
- The frontend uses Vitest + Testing Library with mocked `fetch` against the real API contract.

**Why.** H2 in PostgreSQL mode lets integration tests run anywhere (including CI) with no
containers, while still executing the production Flyway migration. Pure algorithms get fast,
exhaustive coverage.

**Trade-off.** H2 is not PostgreSQL: locking behaviour, `FOR UPDATE` semantics and SQL
dialect edge cases are not identical. The suite has not been run against a real PostgreSQL
instance in this environment (see the verification section in `README.md`).

## 21. Frontend architecture choices

- **Context + a small `fetch` wrapper** instead of Redux/React Query: the app has few global
  concerns (auth, theme, toasts). Each page owns its data fetching with a `useCallback` loader,
  an explicit loading state and an `ErrorBanner` with retry.
- **Token in `localStorage` (`settlex.token`)** and a single `401` handler that clears the
  session. Trade-off: `localStorage` is readable by XSS; an httpOnly cookie would require CSRF
  handling and a same-site deployment. This is a documented SPA trade-off.
- **`src/lib/expenseForm.ts` mirrors backend validation** so users get instant feedback, but
  the backend is always authoritative: the client sends integer minor units and surfaces `422`
  messages. The form parses decimal strings to integers without float math
  (`parseDecimalToMinor`), and uses `distributeEqually` only as a helper to pre-fill inputs so
  that the sum is correct.
- **Idempotency key per request** (`newIdempotencyKey()` in `endpoints.ts`): the button's
  loading state prevents accidental double clicks, but a manual retry after a network timeout
  generates a *new* key. The server-side idempotency support is fully functional for clients
  that reuse a key (tested); keeping a key stable across UI retries would be a small follow-up.
- **Route structure** mirrors the domain: `/groups/:groupId` renders `GroupLayout` with tabs
  (Overview, Expenses, Balances, Settle up, Analytics, Members), each tab a child route. The
  group detail is fetched once in `GroupLayout` and shared via `Outlet` context, so tabs stay
  in sync after mutations (`reload()` / `applyGroup()`).
- **Theme**: Tailwind `darkMode: 'class'`, key `settlex.theme`, with a pre-paint script in
  `index.html` to avoid a flash. Responsive layouts rely on CSS grid breakpoints and a
  collapsible sidebar on small screens.
- **Charts**: Recharts with chart colours read from `useChartTheme()` so light/dark themes stay
  readable; all chart data comes from the backend (no client-side aggregation of money).

## 22. Packaging and deployment

- **Multi-stage Dockerfiles**: Maven + Temurin 17 build → Temurin 17 JRE Alpine runtime running
  as a non-root user; Node 20 build → nginx 1.27 serving static files with SPA fallback to
  `index.html`, immutable caching for hashed assets and basic security headers.
- **`docker compose`** starts postgres:16, redis:7 (password-protected, AOF), backend and
  frontend. Secrets come only from `.env` (`:?` fails fast when missing). Health checks:
  `pg_isready`, `redis-cli ping`, `/actuator/health`, frontend HTTP probe; the backend waits for
  both data services and the frontend waits for the backend.
- **Frontend API URL is build-time**: `VITE_API_BASE_URL` is baked into the bundle, so the
  compose file passes it as a build arg. Changing the API URL means rebuilding the image.

## 23. Known limitations and honest gaps

1. **Runtime coverage.** Unit and integration tests run on H2. PostgreSQL 16, Redis 7 and the
   full Docker Compose stack were verified separately in a live run (details and limits in
   `README.md` §8). The GitHub Actions workflow has not run on GitHub yet.
2. No refresh-token flow; access tokens expire after `JWT_TTL_SECONDS` and the user logs in again.
3. Exact settlement is limited to 16 non-zero balances; larger groups use greedy.
4. No partial settlement confirmation, no external payment provider integration, and
   `externallyVerified` is always `false` by design.
5. No endpoint/UI to view audit logs (API exists for group admins); no audit retention job.
6. Registration hard-codes `INR` as the initial preferred currency (changeable in Profile);
   supported currency list is fixed in the backend/frontend rather than configurable.
7. `GroupService.listGroups` and `DashboardService` query pending settlements per group in a
   loop (`N` small queries). Fine at portfolio scale, worth batching at larger scale.
8. Frontend bundle is a single chunk (~750 kB minified, ~206 kB gzipped) because Recharts is
   imported eagerly; route-level code splitting is an easy win.
9. H2 is not PostgreSQL for concurrency behaviour; a Testcontainers-based PostgreSQL suite
   would be the next testing step.
10. The Vite dev proxy is not used; the browser calls the API URL directly, which is why CORS
    configuration matters in every environment.
