# SettleX – API Documentation

- **Base URL (local):** `http://localhost:8080`
- **Interactive docs (Swagger UI):** `http://localhost:8080/swagger-ui.html`
- **OpenAPI JSON:** `http://localhost:8080/v3/api-docs`
- **Health probe:** `GET /actuator/health` (public)

All request and response bodies are JSON (`application/json`). All monetary values are
**integers in minor units** (paise for INR): `125050` means ₹1,250.50. Field names for money
end with `Minor` (`amountMinor`, `shareMinor`, `netBalanceMinor`, `totalExpenseMinor`, …).

## 1. Authentication

Send the access token from register/login as a bearer header:

```
Authorization: Bearer <accessToken>
```

Access tokens are HS256 JWTs (default lifetime 3600 s, `JWT_TTL_SECONDS`) with claims
`sub` (user id), `email`, `role`, `iss`, `jti`, `iat`, `exp`. `POST /api/auth/logout` revokes the
`jti` until the token expires, so a logged-out token is rejected with `401` immediately.

**Public endpoints:** `POST /api/auth/register`, `POST /api/auth/login`, Swagger/OpenAPI paths,
`GET /actuator/health`, `OPTIONS /**`. Everything else requires a valid, non-revoked token.

## 2. Idempotency

Mutating endpoints accept an optional `Idempotency-Key` header (max 100 characters):

| Method & path | Wrapped by idempotency |
|---|---|
| `POST /api/groups` | yes |
| `POST /api/groups/{groupId}/members` | yes |
| `POST /api/groups/{groupId}/expenses` | yes |
| `PUT /api/expenses/{expenseId}` | yes |
| `POST /api/expenses/{expenseId}/reverse` | yes |
| `POST /api/groups/{groupId}/settlements/preview` | yes |
| `POST /api/settlements/{settlementId}/confirm` | yes |

Behaviour (`IdempotencyService`):

1. First request with a key: the action runs and the success status + JSON body are stored for
   24 hours (`IDEMPOTENCY_TTL_HOURS`). Response header `X-Idempotent-Replayed: false`.
2. Same key + same payload again: the stored response is returned **without running the action
   again**; header `X-Idempotent-Replayed: true`.
3. Same key + a different payload: `422 BUSINESS_RULE_VIOLATION`.
4. The action fails (business error): the key is released, so the client may retry with the
   same key.
5. Concurrent duplicate while the first request is still running: the server waits briefly for
   the stored response, otherwise returns `409 CONFLICT` ("still being processed").
6. Keys are scoped to `(user, endpoint)`.

## 3. Error format

Every error uses the same body (`ApiError`):

```json
{
  "timestamp": "2026-12-22T10:15:30Z",
  "status": 400,
  "error": "Bad Request",
  "code": "VALIDATION_FAILED",
  "message": "Request validation failed",
  "path": "/api/groups/7/expenses",
  "fieldErrors": [
    { "field": "amountMinor", "message": "must be greater than 0" }
  ]
}
```

`fieldErrors` is present only for validation errors. Unexpected exceptions return a generic
`500 INTERNAL_ERROR` message; details are logged on the server, never returned.

| HTTP | `code` | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bean Validation failure (`@Valid` on body, `@Min/@Max` on params) |
| 400 | `BAD_REQUEST` | Malformed JSON, wrong enum value, invalid query parameter type |
| 401 | `UNAUTHORIZED` | Missing/invalid/expired/revoked token, or bad login credentials |
| 403 | `FORBIDDEN` | Not a member of the group, not a group admin, not expense creator/admin |
| 404 | `NOT_FOUND` | Group, expense, settlement or user does not exist |
| 409 | `CONFLICT` | Duplicate email/member, already confirmed/cancelled/reversed, balances changed |
| 409 | `CONCURRENT_MODIFICATION` | Optimistic lock failure (`@Version`) |
| 409 | `RESOURCE_BUSY` | Could not acquire a pessimistic row lock |
| 409 | `DATA_CONFLICT` | Other database integrity conflict |
| 422 | `BUSINESS_RULE_VIOLATION` | Business rule broken (payer/share sums, nothing to settle, key reuse, removal with balance, …) |
| 405 | `METHOD_NOT_ALLOWED` | Unsupported HTTP method |
| 500 | `INTERNAL_ERROR` | Unexpected server error |

Validation messages that depend on the ledger (sums, membership, group currency, last admin)
are reported as `422 BUSINESS_RULE_VIOLATION`.

## 4. Endpoint reference

### 4.1 Auth – `/api/auth`

| Method | Path | Auth | Success | Notes |
|---|---|---|---|---|
| POST | `/api/auth/register` | public | `201 AuthResponse` | Creates a `USER` account; returns token |
| POST | `/api/auth/login` | public | `200 AuthResponse` | Generic error on bad email or password |
| POST | `/api/auth/logout` | bearer | `200 {message}` | Blacklists the token's `jti` |

`RegisterRequest`:

```json
{ "name": "Asha Rao", "email": "asha@example.com", "password": "Secret@123" }
```

- `name`: 2–100 characters.
- `email`: valid email, stored lower-case; duplicate → `409`.
- `password`: 8–72 characters, at least one letter, one digit and one special character. Stored
  only as a BCrypt hash.

`AuthResponse`:

```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "tokenType": "Bearer",
  "expiresInSeconds": 3600,
  "user": { "id": 1, "name": "Asha Rao", "email": "asha@example.com", "role": "USER", "currency": "INR", "createdAt": "2026-12-22T10:00:00Z" }
}
```

### 4.2 Users – `/api/users`

| Method | Path | Auth | Success | Notes |
|---|---|---|---|---|
| GET | `/api/users/me` | bearer | `200 UserResponse` | Current profile |
| PUT | `/api/users/me` | bearer | `200 UserResponse` | `{ "name": "…", "currency": "INR" }`; currency is 3 upper-case letters |

### 4.3 Groups – `/api/groups`

| Method | Path | Auth | Success | Notes |
|---|---|---|---|---|
| POST | `/api/groups` | bearer | `201 GroupDetailResponse` | Caller becomes group `ADMIN` and platform role `GROUP_ADMIN` |
| GET | `/api/groups` | bearer | `200 GroupResponse[]` | Only groups the caller belongs to |
| GET | `/api/groups/{groupId}` | member | `200 GroupDetailResponse` | Members + balances; non-member → `403` |
| PUT | `/api/groups/{groupId}` | `GROUP_ADMIN` + group `ADMIN` | `200 GroupDetailResponse` | Name/description only; currency cannot change |
| POST | `/api/groups/{groupId}/members` | `GROUP_ADMIN` + group `ADMIN` | `201 GroupDetailResponse` | Body `{ "email": "…" }`; user must already exist; duplicate → `409` |
| DELETE | `/api/groups/{groupId}/members/{userId}` | `GROUP_ADMIN` + group `ADMIN` | `204` | Refused (`422`) if the member's net balance is not zero or they are the last admin |
| GET | `/api/groups/{groupId}/audit-logs?page=0&size=20` | `GROUP_ADMIN` + group `ADMIN` | `200 PageResponse<AuditLogResponse>` | Newest first; `size` ≤ 100 |

Create group request:

```json
{ "name": "Goa Trip 2026", "description": "Beach trip with friends", "currency": "INR" }
```

`currency` must match `^[A-Z]{3}$` and is validated against the supported ISO list
(INR, USD, EUR, GBP, AED, SGD, AUD, CAD). Every expense in the group must use this currency.

`GroupDetailResponse` (abridged):

```json
{
  "id": 7,
  "name": "Goa Trip 2026",
  "description": "Beach trip with friends",
  "currency": "INR",
  "createdBy": 1,
  "createdByName": "Asha Rao",
  "myRole": "ADMIN",
  "memberCount": 4,
  "pendingSettlementId": 3,
  "createdAt": "2026-12-01T10:00:00Z",
  "updatedAt": "2026-12-20T18:00:00Z",
  "members": [
    { "userId": 1, "name": "Asha Rao", "email": "asha@example.com", "memberRole": "ADMIN", "joinedAt": "2026-12-01T10:00:00Z" }
  ],
  "balances": {
    "groupId": 7,
    "currency": "INR",
    "totalExpenseMinor": 162500,
    "expenseCount": 3,
    "totalOutstandingMinor": 175000,
    "balances": [
      { "userId": 1, "name": "Asha Rao", "email": "asha@example.com", "paidMinor": 0, "shareMinor": 37500, "netBalanceMinor": -37500, "status": "OWES" }
    ]
  }
}
```

### 4.4 Expenses – `/api`

| Method | Path | Auth | Success | Notes |
|---|---|---|---|---|
| POST | `/api/groups/{groupId}/expenses` | member | `201 ExpenseResponse` | Validated by `ExpenseValidator`; invalid → `422` |
| GET | `/api/groups/{groupId}/expenses` | member | `200 PageResponse<ExpenseResponse>` | Filters below |
| GET | `/api/expenses/{expenseId}` | member of that group | `200 ExpenseResponse` | 404 if missing, 403 if not a member |
| PUT | `/api/expenses/{expenseId}` | creator or group `ADMIN` | `200 ExpenseResponse` | Requires `correctionReason`; bumps `revision`; audit snapshot |
| POST | `/api/expenses/{expenseId}/reverse` | creator or group `ADMIN` | `200 ExpenseResponse` | Body `{ "reason": "…" }`; keeps row as `REVERSED`; already reversed → `409` |

List query parameters:

| Param | Default | Allowed |
|---|---|---|
| `status` | – | `ACTIVE`, `REVERSED` |
| `category` | – | `FOOD`, `TRANSPORT`, `ACCOMMODATION`, `UTILITIES`, `ENTERTAINMENT`, `SHOPPING`, `HEALTH`, `TRAVEL`, `OTHER` |
| `from`, `to` | – | ISO dates `yyyy-MM-dd` on `expenseDate` |
| `q` | – | Case-insensitive substring of the description |
| `page` | `0` | ≥ 0 |
| `size` | `20` | 1–100 |
| `sort` | `expenseDate` | `expenseDate`, `createdAt`, `updatedAt`, `amountMinor`, `description`, `revision` |
| `direction` | `desc` | `asc`, `desc` |

`ExpenseResponse` is ordered by the requested sort with `id desc` as tie-breaker, so pagination
is stable.

Create request (example: EQUAL split, one payer; amounts in paise):

```json
{
  "description": "Beach shack dinner",
  "amountMinor": 55000,
  "currency": "INR",
  "category": "FOOD",
  "expenseDate": "2026-12-20",
  "splitType": "EQUAL",
  "payers": [{ "userId": 2, "amountMinor": 55000 }],
  "participants": [{ "userId": 1 }, { "userId": 2 }, { "userId": 3 }, { "userId": 4 }]
}
```

`participants` per `splitType`:

| splitType | Field used per participant |
|---|---|
| `EQUAL` | only `userId`; shares split equally, leftover paise go to the lowest user ids |
| `EXACT` | `amountMinor` (≥ 0); sum must equal the expense amount |
| `PERCENTAGE` | `percentageBp` (0–10000); sum must equal 10000 (100.00%) |
| `SHARES` | `sharesUnits` (≥ 1); total ≤ 1,000,000 |

Rules enforced on create and update:

- `description` 1–255 chars; `amountMinor` in `[1, 1_000_000_000_000]`; `expenseDate` not in the
  future; `currency` equals the group currency.
- `payers`: 1–50 entries, unique `userId`, each is a current member, each `amountMinor > 0`,
  **sum = amount**.
- `participants`: 1–50 entries, unique `userId`, each is a current member, **shares sum =
  amount** (computed or exact depending on split type).

Update request = create request + `"correctionReason": "Wrong split between Rahul and Kiran"`
(1–300 chars, required).

### 4.5 Balances – `/api/groups/{groupId}/balances`

| Method | Path | Auth | Success |
|---|---|---|---|
| GET | `/api/groups/{groupId}/balances` | member | `200 GroupBalancesResponse` |

Response fields per member: `paidMinor`, `shareMinor`, `netBalanceMinor = paidMinor −
shareMinor`, `status` ∈ `OWES` (`net < 0`), `IS_OWED` (`net > 0`), `SETTLED` (`net = 0`).
`totalOutstandingMinor` is the sum of positive net balances; the sum of all `netBalanceMinor`
values is always zero. This read model is cached for 60 s (see caching in `architecture.md`).

### 4.6 Settlements – `/api`

| Method | Path | Auth | Success | Notes |
|---|---|---|---|---|
| POST | `/api/groups/{groupId}/settlements/preview` | member | `201 SettlementResponse` | Body optional: `{ "algorithm": "AUTO" \| "GREEDY" \| "EXACT" }`, default `AUTO`. Cancels older pending plans. All-zero balances → `422` |
| GET | `/api/groups/{groupId}/settlements` | member | `200 SettlementResponse[]` | Full history, newest first, with transfers and payment records |
| POST | `/api/settlements/{settlementId}/confirm` | member | `200 SettlementResponse` | Body `{ "paymentMethod": "UPI", "reference": "TXN-1" }`; `paymentMethod` ∈ `CASH`, `UPI`, `BANK_TRANSFER`, `CARD`, `OTHER`; `reference` optional, ≤ 100 chars |

Confirm errors:

- `409 CONFLICT` – already confirmed, cancelled, or "Balances changed after this preview was
  created. Create a new preview."
- `422 BUSINESS_RULE_VIOLATION` – plan has no transfers.
- `404 NOT_FOUND` – settlement does not exist.

`SettlementResponse` (abridged):

```json
{
  "id": 3,
  "groupId": 7,
  "status": "PENDING",
  "algorithm": "EXACT",
  "currency": "INR",
  "totalAmountMinor": 175000,
  "transferCount": 3,
  "createdBy": 1,
  "createdByName": "Asha Rao",
  "createdAt": "2026-12-21T09:00:00Z",
  "confirmedBy": null,
  "confirmedAt": null,
  "transfers": [
    { "id": 10, "fromUserId": 4, "fromUserName": "Arjun", "toUserId": 2, "toUserName": "Bala", "amountMinor": 137500, "status": "PENDING" }
  ],
  "paymentRecords": []
}
```

After confirmation, `status` is `CONFIRMED`, each transfer is `CONFIRMED`, and
`paymentRecords` contains one entry per transfer:

```json
{
  "id": 21,
  "transferId": 10,
  "payerId": 4,
  "payerName": "Arjun",
  "payeeId": 2,
  "payeeName": "Bala",
  "amountMinor": 137500,
  "currency": "INR",
  "paymentMethod": "UPI",
  "reference": "TXN-1",
  "externallyVerified": false,
  "recordedBy": 1,
  "recordedAt": "2026-12-21T09:30:00Z"
}
```

`externallyVerified` is always `false`: SettleX records a member's confirmation and never moves
or verifies money. `algorithm` reports the algorithm that was actually used (`GREEDY` when an
`EXACT` request exceeded the size limit and fell back).

### 4.7 Analytics and dashboard – `/api`

| Method | Path | Auth | Success | Notes |
|---|---|---|---|---|
| GET | `/api/groups/{groupId}/analytics` | member | `200 GroupAnalyticsResponse` | Active expenses only; cached 60 s |
| GET | `/api/dashboard` | bearer | `200 DashboardResponse` | Cross-group view; cached 30 s per user |

`GroupAnalyticsResponse` contains: `totalExpenseMinor`, `activeExpenseCount`, `memberCount`,
`averageExpenseMinor` (integer division), `largestExpenseMinor`, `categoryBreakdown[]`
(`category`, `amountMinor`, `expenseCount`, `shareBps`), `monthlySpending[]` (continuous months
up to 12, `month: "2026-12"`), `memberSpending[]` (`paidMinor`, `shareMinor`,
`netBalanceMinor`), and `settlements[]` summaries (id, status, algorithm, total, transferCount,
createdAt, confirmedAt).

`DashboardResponse` contains `defaultCurrency` (the user's preferred currency), `overview`
(totals for that currency), `otherCurrencies[]` (one overview per other currency — currencies
are **never added together**), `groups[]` cards, `recentExpenses[]` (up to 8, with
`paidByNames`, `myShareMinor`, `paidByMe`), `categoryBreakdown[]` (the caller's own share per
category in the default currency), `monthlySpending[]` (last 6 months, default currency only)
and `pendingSettlements[]`.

## 5. Quick examples (curl, Git Bash)

```bash
BASE=http://localhost:8080

# Register and capture the token (no jq required)
TOKEN=$(curl -s -X POST "$BASE/api/auth/register" \
  -H "Content-Type: application/json" \
  -d '{"name":"Asha Rao","email":"asha@example.com","password":"Secret@123"}' \
  | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')

AUTH="Authorization: Bearer $TOKEN"

# Create a group (idempotent)
curl -s -X POST "$BASE/api/groups" -H "$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: create-trip-001" \
  -d '{"name":"Goa Trip","currency":"INR"}'

# Add a member by email (that user must have registered first)
curl -s -X POST "$BASE/api/groups/1/members" -H "$AUTH" -H "Content-Type: application/json" \
  -d '{"email":"bala@example.com"}'

# Add an expense (EQUAL split: 900.00 paid by user 1, split between users 1 and 2)
curl -s -X POST "$BASE/api/groups/1/expenses" -H "$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: exp-001" \
  -d '{"description":"Dinner","amountMinor":90000,"currency":"INR","category":"FOOD","expenseDate":"2026-12-20","splitType":"EQUAL","payers":[{"userId":1,"amountMinor":90000}],"participants":[{"userId":1},{"userId":2}]}'

# Balances
curl -s "$BASE/api/groups/1/balances" -H "$AUTH"

# Preview a settlement plan, then confirm it
curl -s -X POST "$BASE/api/groups/1/settlements/preview" -H "$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: preview-001" -d '{"algorithm":"AUTO"}'
curl -s -X POST "$BASE/api/settlements/1/confirm" -H "$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: confirm-001" -d '{"paymentMethod":"UPI","reference":"TXN-123456"}'
```

## 6. CORS

Allowed origins come from `CORS_ALLOWED_ORIGINS` (default `http://localhost:5173,http://127.0.0.1:5173`;
the compose file overrides it to include `http://localhost:8081`). Allowed methods: `GET, POST,
PUT, DELETE, OPTIONS`; allowed headers: `Authorization, Content-Type, Idempotency-Key`; exposed
header: `Location`; credentials are not used (tokens travel in the `Authorization` header).
