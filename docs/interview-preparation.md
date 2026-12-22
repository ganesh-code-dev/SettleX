# SettleX – Interview Preparation (36 Questions & Answers)

Every answer below refers to code that exists in this repository. File names are given so you
can jump straight to the implementation.

---

## A. Project overview

**1. What is SettleX and what problem does it solve?**
SettleX is a group expense management and debt settlement web app. Members of a group (a trip,
a flat, a team) record shared expenses with different split rules. SettleX computes each
member's net balance in integer paise and suggests a short list of "who pays whom" transfers
that clears every balance. The settlement engine can use a fast greedy matching or an exact
minimum-transfer solver (`SettlementOptimizer`). It also keeps an audit trail of corrections and
lets members confirm a plan as paid (bookkeeping only — SettleX never moves money).

**2. What are the main modules?**
Backend: Spring Boot 3.5 / Java 17 / PostgreSQL / Flyway / optional Redis / JWT security.
Frontend: React 18 + TypeScript + Vite + Tailwind + Recharts SPA with 12 screens.
Infrastructure: multi-stage Dockerfiles, `docker-compose.yml` (Postgres, Redis, backend,
frontend/nginx), GitHub Actions CI. Tests: 133 JUnit 5 tests (unit + `@SpringBootTest`
integration) and 37 Vitest tests.

**3. Walk me through a request from the React UI to the database.**
Example: adding an expense. `ExpenseFormPage` validates locally with `validateExpenseForm`
(`src/lib/expenseForm.ts`), converts input to integer minor units and calls
`expensesApi.create`, which sends `POST /api/groups/{id}/expenses` with a Bearer token and an
`Idempotency-Key` header. `JwtAuthenticationFilter` authenticates the user, `ExpenseController`
wraps the call in `IdempotencyService.execute`, `ExpenseService.createExpense` checks
membership, `ExpenseValidator` enforces the invariants, rows are inserted in one transaction,
an audit entry is written, pending settlement plans are cancelled and cache eviction is
registered for after commit.

---

## B. Money and splitting

**4. Why store money as integer minor units instead of `double` or `BigDecimal`?**
Binary floating point cannot represent 0.10 exactly, so `0.1 + 0.2 != 0.3` and sums drift.
The ledger has hard invariants — Σ payers = Σ shares = amount, Σ net balances = 0 — and
integers make them exact (`==`). Every amount is a `long` in paise and a `BIGINT` in SQL
(`*_minor` columns). `BigDecimal` would also be exact, but integer arithmetic is simpler, faster
and matches how payment systems represent amounts. The frontend parses decimal input with
string operations (`parseDecimalToMinor`), never float multiplication.

**5. How do you guarantee that shares always sum to the expense amount?**
`SplitCalculator` computes shares in whole minor units:
- EQUAL: `base = amount / n`, `remainder = amount % n`; the first `remainder` participants
  (sorted by user id) get one extra paise. 10.00 split by 3 → 3.34, 3.33, 3.33.
- PERCENTAGE and SHARES: largest-remainder (Hamilton) method on exact integer products:
  `exactᵢ = amount·weightᵢ / total`, `remainderᵢ = amount·weightᵢ % total`, and the
  `amount − Σ exactᵢ` leftover units go to the largest remainders (ties: lower user id).
- EXACT: the client's amounts must sum exactly to the amount.
Afterwards `ExpenseValidator` re-adds the payer amounts and the split amounts and throws
`BusinessRuleException` (`422`) if either sum differs from the expense amount.

**6. Why basis points for percentages?**
`percentageBp` is an integer with `10000 = 100%`, giving two decimal places of a percent.
It makes "percentages must sum to 100%" an exact integer check (`Σ bp == 10000`), avoids
floating-point parsing, and is stored as `INT` in `expense_splits.percentage_bp`. Example from
the tests: 10.00 split 33.33% / 33.33% / 33.34% → 333, 333, 334 paise (the 334 goes to the
largest remainder, i.e. the 33.34% participant).

**7. How is a member's balance defined, and why does the sum of balances equal zero?**
`net = paid − share` (`BalanceCalculator`), where `paid` is the sum of `expense_payers` rows and
`share` is the sum of `expense_splits` rows over ACTIVE expenses of the group. Positive net
means the member should receive money; negative means they owe. Since every expense satisfies
Σ payers = Σ shares = amount, summing `net` over all members gives `Σ paid − Σ shares = 0`.
`BalanceCalculator.netBalances` even throws `IllegalStateException` if total paid ≠ total owed.
Balances are derived on demand, never stored, so corrections cannot leave stale values.

**8. Why are reversed expenses excluded, and how is that implemented?**
A reversal keeps the row for history (`status = REVERSED`, plus `reversedAt`, `reversedBy`,
`reversalReason`) but excludes it from balances and analytics. `BalanceService` first fetches
only ids of ACTIVE expenses (`findIdsByGroupIdAndStatus`) and aggregates payers/splits for
those ids; `AnalyticsService` and `DashboardService` query `status = ACTIVE` directly. There is
no delete endpoint.

---

## C. Settlement algorithms

**9. Explain the greedy settlement algorithm.**
`GreedySettlementAlgorithm.settle` puts creditors (net > 0) in one `PriorityQueue` and debtors
(amount owed as a positive number) in another. Both are ordered by largest amount first, then
smallest user id for deterministic tie-breaking. Each step pops the largest debtor and largest
creditor, transfers `min(debtor, creditor)` and pushes back the side that still has an amount.
Each step zeroes at least one member, so at most `n − 1` transfers are produced for `n`
non-zero balances. Complexity: `O(n log n)` time, `O(n)` space. Output is sorted by
(fromUserId, toUserId, amountMinor) so it is deterministic.

**10. Is greedy always optimal? Give an example where it is not.**
No. Greedy is valid and usually short, but not guaranteed minimal. With balances
A +1000, B +800, C −800, D −600, E −400, greedy produces 4 transfers:
C→A 800, D→B 600, E→B 200, E→A 200. The optimum is 3: C→B 800, D→A 600, E→A 400. Both
behaviours are pinned in `GreedySettlementAlgorithmTest` and `ExactSettlementAlgorithmTest`, and
the UI/docs never claim greedy is minimal.

**11. Explain the exact minimum-transfer algorithm.**
`ExactSettlementAlgorithm`. Key observation: if the `n` non-zero balances can be partitioned
into `g` disjoint zero-sum groups of sizes `sᵢ`, each group needs `sᵢ − 1` transfers (greedy
inside an irreducible zero-sum group achieves exactly `sᵢ − 1`), so the total is
`Σ(sᵢ − 1) = n − g`. Minimising transfers therefore means maximising the number of zero-sum
groups. Subset DP over bitmasks: `sum[mask]` = sum of balances in the mask;
`dp[0] = 0`; `dp[mask] = max over i∈mask (dp[mask\{i}] + (sum[mask]==0 ? 1 : 0))`.
The minimum is `n − dp[full]`. Reconstruction (`decompose`) splits the full mask into zero-sum
groups that achieve `dp` by enumerating submasks that contain the lowest set bit (each
partition considered once), then settles each group with greedy. Complexity `O(n·2ⁿ)` time and
`O(2ⁿ)` memory.

**12. What happens when a group has more than 16 non-zero balances?**
`SettlementOptimizer` clamps the configured `settlex.settlement.exact-max-members` to
`ExactSettlementAlgorithm.MAX_MEMBERS = 16`. For `AUTO` (the default) it uses exact when the
count of non-zero balances fits the limit, otherwise greedy. If a client explicitly requests
`EXACT` above the limit, the optimizer falls back to greedy and stores `algorithm = GREEDY` on
the settlement row, so the response truthfully reports the algorithm that ran. A 17-member test
case in `SettlementIntegrationTest` verifies the fallback.

**13. How do you prevent overflow and runaway memory in the exact solver?**
The hard cap of 16 masks the DP at 65,536 entries. Each balance is additionally rejected if
`|balance| > 1e15` minor units (`MAX_ABS_BALANCE`), so any subset sum is at most
`16 × 1e15 = 1.6e16`, far below `Long.MAX_VALUE ≈ 9.2e18`. Elsewhere in the codebase additions
and multiplications use `Math.addExact`/`Math.multiplyExact` so overflow fails loudly instead of
wrapping.

**14. How do you test that the exact solver is really minimal and that the plans are valid?**
`SettlementPropertyTest` (62 tests) mixes fixed scenarios with randomized property checks:
- validity — applying the produced transfers brings every member to exactly zero, all amounts
  are positive, no self-transfers;
- determinism — same input gives identical output;
- bounds — greedy emits ≤ n−1 transfers; exact emits ≤ greedy for the same input;
- an independent brute-force oracle for small `n` computes the true minimum, and the exact
  solver must match it.
`SplitCalculatorTest`, `ExactSettlementAlgorithmTest` and `GreedySettlementAlgorithmTest` cover
remainders, ties, edge cases (empty input, non-zero-sum input), the greedy-vs-exact
counter-example and the size limit.

**15. Why keep two algorithms instead of always using exact?**
Exact is exponential (`n·2ⁿ`). For a group of 50 active members it would be infeasible; greedy
answers in `O(n log n)` with a valid plan. AUTO gives the optimal answer where it is cheap
(≤ 16 non-zero balances) and degrades gracefully beyond that. Keeping both also lets tests
compare them against each other.

---

## D. Database and persistence

**16. How is the schema managed and why?**
Flyway: `backend/src/main/resources/db/migration/V1__init.sql` creates 11 tables with named
constraints and indexes. Hibernate runs with `ddl-auto: none` so the schema cannot drift from
what Flyway applies. The SQL is portable so the same migration runs on PostgreSQL (production)
and on H2 in PostgreSQL mode (integration tests). `open-in-view` is disabled.

**17. Why scalar foreign keys instead of `@ManyToOne` relations?**
Entities store `Long groupId` / `userId` and services load related rows with explicit batch
queries (`findByExpenseIdIn`, `findAllById`) and assemble DTOs in mappers. This avoids lazy
loading outside transactions, hidden N+1 queries and serialisation cycles, and keeps every SQL
statement visible in repository interfaces. The trade-off is more explicit assembly code.

**18. What is stored in `payment_records` and why is `transfer_id` unique?**
When a member confirms a PENDING plan, `SettlementService.confirm` creates one payment record
per transfer: payer, payee, amount, currency, payment method (`CASH`, `UPI`, `BANK_TRANSFER`,
`CARD`, `OTHER`), optional reference, `recordedBy`, `recordedAt`, and `externallyVerified =
false`. The unique constraint `uq_payment_records_transfer` guarantees at database level that
one transfer can never produce two records, even if two confirmations race past the service
checks.

**19. How do corrections and reversals differ?**
Correction (`PUT /api/expenses/{id}`) edits an ACTIVE expense in place under strict control:
creator or group admin only, mandatory `correctionReason`, `revision` incremented, before and
after snapshots written to `audit_logs` (`EXPENSE_CORRECTED`), payer and split rows replaced in
the same transaction. Reversal (`POST /api/expenses/{id}/reverse`) marks the expense REVERSED
with a reason and keeps all rows for history; it can be done once (second attempt → `409`).
Both invalidate pending settlement plans and evict caches after commit.

**20. What indexes exist and why?**
`groups(created_by)`; `group_members(user_id)` for "my groups" plus unique `(group_id, user_id)`;
`expenses(group_id, expense_date)` for the default sorted listing and `expenses(group_id, status)`
for active-only balance queries; `expense_payers(user_id)` and `expense_splits(user_id)`;
`settlements(group_id, created_at)`; `settlement_transfers(settlement_id)`;
`payment_records(settlement_id)`; `audit_logs(group_id, created_at)` and
`audit_logs(entity_type, entity_id)`; `idempotency_records(expires_at)` for the purge job.

---

## E. Concurrency, idempotency and integrity

**21. How does optimistic locking work in SettleX and where does it trigger?**
Every mutable entity has a `version` column mapped to `@Version`. In
`ExpenseService.updateExpense`, after changing fields, `saveAndFlush` is called immediately so
that if another transaction modified the same expense since it was read, Hibernate throws
`ObjectOptimisticLockingFailureException` right there. `GlobalExceptionHandler` maps it to
`409 CONCURRENT_MODIFICATION` ("The record was changed by another request. Reload it and try
again."). The version also increments on reversal.

**22. Where do you use pessimistic locks and why?**
`GroupRepository.findByIdForUpdate` (`SELECT … FOR UPDATE`) is used in `updateGroup`,
`addMember`, `removeMember` and settlement `preview`. `SettlementRepository.findByIdForUpdate` is
used in `confirm` and when cancelling plans. These operations enforce invariants that span
multiple rows: only one PENDING plan per group, membership/balance checks before removal, and
confirm-once semantics. Lock acquisition failures map to `409 RESOURCE_BUSY`.

**23. Explain the idempotency implementation end to end.**
`IdempotencyService.execute(userId, endpoint, key, payload, successStatus, responseType, action)`
is called by controllers for 7 mutating endpoints with the optional `Idempotency-Key` header:
1. Compute `requestHash = SHA-256(endpoint | userId | JSON payload)`.
2. In a `REQUIRES_NEW` transaction, look up `(userId, key, endpoint)`. If absent (or expired),
   insert a reservation with `response_status = 0`. If another request inserted concurrently,
   the unique constraint `uq_idempotency` throws `DataIntegrityViolationException`, which is
   caught and handled as a replay.
3. Existing record + different hash → `422` ("already used with a different request payload").
   Existing record with stored result + same hash → deserialize and return it with
   `replayed = true` (response header `X-Idempotent-Replayed: true`).
4. Otherwise run the business action in its own `REQUIRES_NEW` transaction. On failure, delete
   the reservation so the client can retry with the same key after fixing the request.
5. On success, store the HTTP status and serialized response body; a scheduled job purges
   expired records hourly (`settlex.idempotency.ttl-hours`, default 24 h).
If a concurrent duplicate finds `response_status = 0`, `waitForCompletedRecord` polls briefly
(25 × 100 ms) for the stored result and otherwise answers `409 CONFLICT` ("still being
processed").

**24. How do you prevent a settlement plan from being confirmed twice, or confirmed after balances changed?**
Five layers: (1) the endpoint is wrapped in idempotency so a retried HTTP request replays the
first response; (2) `confirm` locks the settlement row; (3) status is checked — `CONFIRMED` and
`CANCELLED` both throw `409`; (4) fresh balances are recomputed from the database and
`planMatchesBalances` verifies that applying the stored transfers would zero exactly the current
net balances, otherwise `409` ("Balances changed after this preview was created"); (5) the
unique constraint on `payment_records.transfer_id` blocks duplicate payment records at the DB
level. `IdempotencyAndConcurrencyIntegrationTest` and `SettlementIntegrationTest` exercise
concurrent confirm attempts and the stale-plan scenario.

**25. What happens to a pending settlement plan when an expense is added, corrected or reversed?**
`ExpenseService` calls `settlementService.invalidatePendingSettlements(groupId, actorId,
reason)` inside the same transaction. All PENDING plans are locked and set to `CANCELLED` with
an audit entry `SETTLEMENT_INVALIDATED` (reason names the expense). Creating a new preview
similarly cancels older PENDING plans with `SETTLEMENT_SUPERSEDED` (supersededBy). The frontend
shows a pending-plan banner on the group overview and in the Settle up tab so users know it
must be regenerated.

**26. Why does creating a new preview cancel old pending plans, and how is "at most one pending plan" guaranteed?**
A plan is a snapshot computed from balances at a point in time; two pending plans would confuse
users and the dashboard about which one is current. The group row is locked (`findByIdForUpdate`)
for the whole preview transaction, so two concurrent previews are serialised: the second one
runs after the first commits and cancels the first plan.

---

## F. Security

**27. How does authentication work?**
`JwtService` issues HS256 tokens with `sub` (user id), `email`, `role`, `iss = settlex`, `iat`,
`exp` and a random `jti`. The secret must be at least 32 bytes (`settlex.jwt.secret` via
`JWT_SECRET`), the TTL defaults to 3600 s. `JwtAuthenticationFilter` reads
`Authorization: Bearer …`, verifies signature + issuer + expiry, rejects blacklisted `jti`s,
loads the current user row and sets a `SecurityUser` principal with authority
`ROLE_<role>`. Security is stateless (`SessionCreationPolicy.STATELESS`), CSRF is disabled
because no cookies are used.

**28. How does logout invalidate a token if JWTs are stateless?**
On logout, `AuthController` extracts the token, parses its `jti` and expiry, and calls
`TokenBlacklistService.blacklist(jti, expiresAt)`. With Redis enabled the service stores
`settlex:jwt:blacklist:<jti>` with a TTL equal to the remaining lifetime, so expired entries
clean themselves up. If Redis is disabled or throws, it falls back to a `ConcurrentHashMap` of
`jti → expiry` that is purged opportunistically. The filter checks `isBlacklisted` on every
authenticated request, so a logged-out token gets `401` on the next call.

**29. How is group isolation enforced? Can user A read user B's group by guessing an id?**
No. Beyond route-level authentication and `@PreAuthorize("hasRole('GROUP_ADMIN')")` on admin
endpoints, every group-scoped operation calls `GroupAccessService.requireMember(groupId,
actorId)` or `requireAdmin(...)`, which checks `group_members` for that specific group and
throws `ForbiddenOperationException` (`403`) otherwise. Expense/balance/settlement/analytics
services all call it; `GET /api/groups` only lists groups the caller belongs to.
`AuthAndSecurityIntegrationTest.rbacAndGroupIsolation` and
`SettlementIntegrationTest.confirmRequiresPaymentMethodAndMembership` verify that non-members
cannot read or act on another group's data.

**30. Platform role vs group role — how do they interact?**
`users.role` is `USER` or `GROUP_ADMIN`; `group_members.member_role` is `ADMIN` or `MEMBER`.
Creating a group inserts the creator as group `ADMIN` and promotes the platform role to
`GROUP_ADMIN` if needed. Admin endpoints require both: `@PreAuthorize("hasRole('GROUP_ADMIN')")`
at the controller and `requireAdmin(groupId, actorId)` in the service. So an admin of group A
cannot manage group B, and a `USER` cannot call admin endpoints at all even if they somehow
had a group id.

**31. How are passwords stored?**
Only BCrypt hashes (cost 10, `BCryptPasswordEncoder`) in `users.password_hash`. Registration
enforces 8–72 characters with at least one letter, digit and special character (BCrypt only
uses the first 72 bytes). Login compares with `passwordEncoder.matches` and returns the same
generic "Invalid email or password" whether the email is unknown or the password is wrong.
Login normalizes email to lower case; passwords never appear in logs, responses or audit
entries. One deliberate trade-off: registration returns `409 "An account with this email
already exists"`, which reveals that the email is registered (chosen for usability; the login
endpoint itself stays generic).

---

## G. Caching, errors and performance

**32. What is cached, how is it invalidated, and why is cached data not used for settlements?**
`groupBalances` (60 s, key group id), `groupAnalytics` (60 s, key group id) and `dashboard`
(30 s, key user id) are cache-aside read models (`@Cacheable`). `CacheInvalidationService`
registers eviction with `TransactionSynchronization.afterCommit()` on every group, expense and
settlement mutation, evicting the group's two entries and the dashboard of every current group
member (plus newly added/removed users). Evicting after commit prevents a concurrent reader
from re-caching pre-commit values. Settlement preview/confirm and member removal call
`BalanceService.computeFreshBalances`, which always reads PostgreSQL, because a stale balance
could change who pays whom. Cache failures are swallowed by a `CacheErrorHandler` that logs a
warning — the database remains the source of truth.

**33. How does the backend fall back when Redis is unavailable?**
Two levels. If `settlex.cache.redis-enabled=false` (default in tests), `CacheConfig` creates a
`ConcurrentMapCacheManager` with the same cache names and `TokenBlacklistService` uses its
local map. If Redis is enabled but calls fail at runtime, `CacheErrorHandler` logs and continues
(reads fall through to the database), and `TokenBlacklistService` catches exceptions and falls
back to the local map for that call.

**34. How are errors modelled?**
All errors return `ApiError{timestamp, status, error, code, message, path, fieldErrors?}` from
`GlobalExceptionHandler`. 400 for syntactic validation (`VALIDATION_FAILED` with field errors)
and malformed input; 422 for business rules (`BUSINESS_RULE_VIOLATION`); 403/404 for
authorization and missing resources; 409 for state conflicts, optimistic-lock failures
(`CONCURRENT_MODIFICATION`), lock timeouts (`RESOURCE_BUSY`) and data conflicts; 500 with a
generic message for unexpected errors (stack trace logged only). The frontend `apiRequest`
turns any non-2xx response into an `ApiError` with `status`, `code` and `fieldErrors`.

---

## H. Frontend and testing

**35. How is the frontend structured and how does it stay in sync with the backend?**
`src/api` holds TypeScript types mirroring backend DTOs, a `fetch` wrapper (`apiRequest`,
`ApiError`, token storage in `localStorage` key `settlex.token`, 401 handler) and endpoint
helpers. `AuthContext` restores the session with `GET /api/users/me`; `ProtectedRoute` and
`PublicOnlyRoute` guard routes. `GroupLayout` loads group detail once and shares
`{ group, reload, applyGroup }` with tab pages through outlet context, so after a mutation a
page either calls `reload()` or applies the fresh `GroupDetailResponse` returned by the API.
Amounts are displayed with `Intl.NumberFormat` from integer minor units; input parsing and
client validation live in `src/lib/format.ts` and `src/lib/expenseForm.ts` and deliberately
mirror `ExpenseValidator`, while the server stays authoritative.

**36. What does the test suite cover, and what would you add next?**
Backend (133 tests): algorithm unit tests and property tests with a brute-force oracle (92),
split calculator (8), expense validator (11), JWT service (7), and 23 integration tests across
auth/security (4), expense/balance (7), settlement (6) and idempotency/concurrency (6) using
`@SpringBootTest` + MockMvc + H2 in PostgreSQL mode. Frontend (37 Vitest tests): format and
expense-form logic, `apiRequest` behaviour, LoginPage, DashboardPage and SettlementsPage with
mocked `fetch` against the real API contract. Next steps: a Testcontainers PostgreSQL suite to
cover real row locking and dialect behaviour, frontend tests for the expense form and members
page, and an end-to-end browser test (Playwright) against the compose stack.
