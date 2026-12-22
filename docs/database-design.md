# SettleX – Database Design

SettleX uses **PostgreSQL** in production and **H2 in PostgreSQL mode** for the integration tests.
The schema is owned by **Flyway** (`backend/src/main/resources/db/migration/V1__init.sql`);
Hibernate runs with `ddl-auto: none` and never changes the schema itself.

## 1. Design rules

| Rule | How it is applied |
|---|---|
| Money is never a float | Every amount is `BIGINT` in the smallest currency unit (paise for INR). Column names end in `_minor`. |
| One currency per ledger | `groups.currency` is fixed at creation; `expenses.currency` must equal it (checked in `ExpenseValidator`); percentages use basis points (`INT`, 10000 = 100%). |
| History is never deleted | Expenses are reversed (status `REVERSED`), corrections bump `revision` and write a before/after snapshot to `audit_logs`. |
| Optimistic locking | Every mutable table has `version BIGINT NOT NULL DEFAULT 0` mapped to `@Version`. Stale updates surface as `409 CONCURRENT_MODIFICATION`. |
| Pessimistic locking where needed | Group row and settlement row are locked with `SELECT ... FOR UPDATE` for membership changes, previews and confirmation. |
| Scalar foreign keys | Entities store `Long groupId`, `Long userId`, etc. instead of JPA `@ManyToOne` graphs, so queries are explicit and there are no lazy-loading surprises. |
| Deterministic ordering | Ids are generated `BIGINT ... BY IDENTITY`; list queries order by a business key and then `id`. |
| Portable SQL | The migration avoids PostgreSQL-only syntax so the same script runs on H2 (`MODE=PostgreSQL`) in tests. |

## 2. Entity-relationship diagram

```mermaid
erDiagram
    USERS ||--o{ GROUPS : "creates"
    USERS ||--o{ GROUP_MEMBERS : "joins"
    GROUPS ||--o{ GROUP_MEMBERS : "has"
    GROUPS ||--o{ EXPENSES : "contains"
    EXPENSES ||--o{ EXPENSE_PAYERS : "paid by"
    EXPENSES ||--o{ EXPENSE_SPLITS : "shared by"
    GROUPS ||--o{ SETTLEMENTS : "has plans"
    SETTLEMENTS ||--o{ SETTLEMENT_TRANSFERS : "suggests"
    SETTLEMENTS ||--o{ PAYMENT_RECORDS : "confirms"
    SETTLEMENT_TRANSFERS ||--o| PAYMENT_RECORDS : "one record per transfer"
    GROUPS ||--o{ AUDIT_LOGS : "records"
    USERS ||--o{ IDEMPOTENCY_RECORDS : "owns keys"

    USERS {
        bigint id PK
        varchar name
        varchar email UK
        varchar password_hash
        varchar role "USER | GROUP_ADMIN"
        varchar currency "3 letters"
        timestamptz created_at
        timestamptz updated_at
        bigint version
    }
    GROUPS {
        bigint id PK
        varchar name
        varchar description
        varchar currency "3 letters"
        bigint created_by FK
        timestamptz created_at
        timestamptz updated_at
        bigint version
    }
    GROUP_MEMBERS {
        bigint id PK
        bigint group_id FK
        bigint user_id FK
        varchar member_role "ADMIN | MEMBER"
        timestamptz joined_at
        bigint version
    }
    EXPENSES {
        bigint id PK
        bigint group_id FK
        varchar description
        bigint amount_minor "> 0"
        varchar currency "= group currency"
        varchar category
        date expense_date "not future"
        varchar split_type "EQUAL | EXACT | PERCENTAGE | SHARES"
        varchar status "ACTIVE | REVERSED"
        int revision
        bigint created_by FK
        bigint reversed_by FK
        varchar reversal_reason
        timestamptz created_at
        timestamptz updated_at
        timestamptz reversed_at
        bigint version
    }
    EXPENSE_PAYERS {
        bigint id PK
        bigint expense_id FK
        bigint user_id FK
        bigint amount_minor "> 0"
    }
    EXPENSE_SPLITS {
        bigint id PK
        bigint expense_id FK
        bigint user_id FK
        bigint share_minor ">= 0"
        int percentage_bp "nullable"
        int shares_units "nullable"
    }
    SETTLEMENTS {
        bigint id PK
        bigint group_id FK
        varchar status "PENDING | CONFIRMED | CANCELLED"
        varchar algorithm "GREEDY | EXACT"
        varchar currency
        bigint total_amount_minor
        int transfer_count
        bigint created_by FK
        timestamptz created_at
        bigint confirmed_by FK
        timestamptz confirmed_at
        bigint version
    }
    SETTLEMENT_TRANSFERS {
        bigint id PK
        bigint settlement_id FK
        bigint from_user_id FK
        bigint to_user_id FK
        bigint amount_minor "> 0"
        varchar status "PENDING | CONFIRMED"
        timestamptz created_at
        bigint version
    }
    PAYMENT_RECORDS {
        bigint id PK
        bigint settlement_id FK
        bigint transfer_id FK "UK"
        bigint payer_id FK
        bigint payee_id FK
        bigint amount_minor "> 0"
        varchar currency
        varchar payment_method "CASH | UPI | BANK_TRANSFER | CARD | OTHER"
        varchar reference
        boolean externally_verified "always false"
        bigint recorded_by FK
        timestamptz recorded_at
        bigint version
    }
    AUDIT_LOGS {
        bigint id PK
        bigint group_id "nullable"
        varchar entity_type
        bigint entity_id
        varchar action
        bigint actor_id
        text details "JSON text"
        timestamptz created_at
    }
    IDEMPOTENCY_RECORDS {
        bigint id PK
        varchar idempotency_key
        bigint user_id
        varchar endpoint
        varchar request_hash "sha-256 hex"
        int response_status
        text response_body
        timestamptz created_at
        timestamptz expires_at
    }
```

## 3. Tables

### 3.1 `users`
- `email` is stored lower-case, unique (`uq_users_email`), and looked up case-insensitively.
- `password_hash` stores a BCrypt hash (cost 10) from `BCryptPasswordEncoder`; plain-text passwords are never stored or logged.
- `role` is a **platform** role (`USER`, `GROUP_ADMIN`). It is granted `GROUP_ADMIN` the first time the user creates a group; per-group permissions come from `group_members.member_role`.
- `currency` is the user's preferred display currency (default `INR`, editable through `PUT /api/users/me`). It is **not** a conversion: the dashboard simply groups totals by currency.

### 3.2 `groups`
- `currency` has a check on length only; the application validates the ISO code against the supported list. The column is intentionally **not updatable** (`UpdateGroupRequest` has only name and description), so expenses can never end up in a different currency than their group.
- `created_by` references `users(id)`; the creator is also inserted into `group_members` with role `ADMIN` in the same transaction.

### 3.3 `group_members`
- Unique `(group_id, user_id)`; `ON DELETE CASCADE` from `groups`.
- Index on `user_id` supports "list my groups".
- Deleting a row is allowed only for a member whose net balance is zero and who is not the last admin (`GroupService.removeMember`). Ledger rows keep the `user_id` so history stays intact.

### 3.4 `expenses`, `expense_payers`, `expense_splits`
- `expenses` stores the header. `expense_payers` (who paid how much) and `expense_splits` (who owes how much) store the two sides of the ledger and are replaced together on correction inside one transaction.
- Database checks: `amount_minor > 0 AND amount_minor <= 1000000000000`, `share_minor >= 0`, `status`, `split_type`, `category`.
- `revision` starts at 1 and increments on every correction or reversal. The application also checks the two invariants that SQL cannot express cheaply: `sum(payers) == amount` and `sum(splits) == amount` (`ExpenseValidator`).
- Indexes: `(group_id, expense_date)` for default listing, `(group_id, status)` for active-only balance queries, plus `user_id` indexes on the child tables.

### 3.5 `settlements`, `settlement_transfers`, `payment_records`
- A `settlement` is a **snapshot** of a computed plan. Transfers are stored so the plan can be reviewed and confirmed later.
- Only one plan per group can be `PENDING` in practice: creating a new preview cancels older pending plans (`SETTLEMENT_SUPERSEDED`), and any expense change cancels all pending plans (`SETTLEMENT_INVALIDATED`).
- `payment_records.transfer_id` is **unique** (`uq_payment_records_transfer`). Together with the row lock and status check in `SettlementService.confirm` this makes duplicate payment records impossible even under concurrent confirmations.
- `externally_verified` is `NOT NULL DEFAULT FALSE` and the application always writes `false`: SettleX records a member's confirmation, it does not verify or move money.

### 3.6 `audit_logs`
- Append-only. `details` is JSON text written by `AuditService` using Jackson.
- Actions written today: `GROUP_CREATED`, `GROUP_UPDATED`, `MEMBER_ADDED`, `MEMBER_REMOVED`, `EXPENSE_CREATED`, `EXPENSE_CORRECTED` (with `before`/`after` snapshots and reason), `EXPENSE_REVERSED`, `SETTLEMENT_CREATED`, `SETTLEMENT_SUPERSEDED`, `SETTLEMENT_INVALIDATED`, `SETTLEMENT_CONFIRMED`, `PAYMENT_RECORDED`.
- Indexed by `(group_id, created_at)` for the admin audit endpoint and `(entity_type, entity_id)` for tracing one record.

### 3.7 `idempotency_records`
- Unique `(user_id, idempotency_key, endpoint)` (`uq_idempotency`).
- `request_hash` is SHA-256 of `endpoint|userId|canonical JSON payload`, so reusing a key with a different body is rejected with `422`.
- `response_status = 0` means "reserved but not finished": concurrent duplicates wait briefly for the stored response (`IdempotencyService`), and a failed action deletes the reservation so the client can retry with the same key.
- Expired rows are purged hourly by a scheduled job (`purgeExpiredRecords`); index `idx_idempotency_expires` supports the delete.

## 4. Derived values (not stored)

Balances and analytics are **derived** from active expenses and computed on demand:

```
paid(user)  = sum of expense_payers.amount_minor for ACTIVE expenses in the group
share(user) = sum of expense_splits.share_minor for ACTIVE expenses in the group
net(user)   = paid(user) - share(user)
```

Because every expense satisfies `sum(payers) == sum(splits) == amount`, the sum of all `net` values in a group is always zero (`BalanceCalculator` throws `IllegalStateException` if a broken ledger is ever detected). Nothing derived is persisted, so a correction or reversal can never leave a stale balance column behind. Cached read models (`groupBalances`, `groupAnalytics`, `dashboard`) are evicted after commit on every change.

## 5. State machines

```
Expense:    ACTIVE  --reverse-->  REVERSED          (terminal)
            ACTIVE  --correct--> ACTIVE (revision + 1)

Settlement: PENDING --confirm-->  CONFIRMED         (terminal)
            PENDING --new preview / expense change--> CANCELLED (terminal)
            CONFIRMED / CANCELLED cannot be confirmed

Transfer:   PENDING --confirm-->  CONFIRMED
```
