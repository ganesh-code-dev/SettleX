# SettleX – Settlement Algorithms

This document explains how SettleX turns group balances into a short list of "who pays whom",
why there are two algorithms, and exactly when each one is used.

## 1. From expenses to balances

All amounts are integer minor units (`long` in Java, `BIGINT` in PostgreSQL). For each member of a group:

```
paid(user)  = Σ expense_payers.amount_minor    over ACTIVE expenses of the group
share(user) = Σ expense_splits.share_minor     over ACTIVE expenses of the group
net(user)   = paid(user) - share(user)
```

- `net > 0` → the member should **receive** money (creditor).
- `net < 0` → the member **owes** money (debtor).
- `net = 0` → the member is settled.

Every expense is validated so that `Σ payers = Σ shares = amount`, which means
`Σ net(user) = 0` for the whole group. That zero-sum property is the only precondition
the settlement algorithms need, and `SettlementValidator` enforces it before either
algorithm runs (it rejects non-zero-sum input with `IllegalArgumentException`).

> A settlement plan **does not change balances**. Balances are derived from expenses.
> Confirming a plan only records that members said the transfers were paid.

## 2. Algorithm A – Greedy matching (`GreedySettlementAlgorithm`)

**Idea.** Always match the largest debtor with the largest creditor and transfer the
smaller of the two outstanding amounts. After each step at least one of the two becomes zero.

**Implementation.**
- Two `PriorityQueue`s: creditors (positive net) and debtors (amount owed, as a positive number).
- Comparator: largest amount first, then **smaller user id** first, so ties are deterministic.
- Loop: poll the largest from each heap, transfer `min(debtor, creditor)`, push back a node
  with the remaining amount if it is still positive.
- With `n` non-zero balances, at most `n − 1` transfers are produced.
- Output is sorted by `(fromUserId, toUserId, amountMinor)` so the same input always produces
  the same plan, byte for byte.

**Complexity.** `O(n log n)` time (at most `n` poll/push pairs), `O(n)` space.

**Guarantee and limitation.** The plan is always *valid*: applying the transfers cancels every
balance. It is **not guaranteed to use the globally minimum number of transfers**. Greedy can
lock itself into a plan with more transfers than necessary.

**Counter-example used in the tests** (`GreedySettlementAlgorithmTest` / `ExactSettlementAlgorithmTest`):

| User | Balance |
|---|---|
| A | +1000 |
| B | +800 |
| C | −800 |
| D | −600 |
| E | −400 |

Greedy:
1. C (−800) pays A (+1000) 800 → A has +200 left.
2. D (−600) pays B (+800) 600 → B has +200 left.
3. E (−400) pays B (+200) 200 → E has −200 left.
4. E (−200) pays A (+200) 200.

→ **4 transfers**.

Optimal:
- C → B 800
- D → A 600
- E → A 400

→ **3 transfers**. Greedy is valid here, but not minimal.

## 3. Algorithm B – Exact minimum transfers (`ExactSettlementAlgorithm`)

**Key observation.** Take any set of `s` members whose balances sum to zero and that cannot
be split into smaller zero-sum sets. Any valid plan for that set uses at least `s − 1`
transfers (a connected graph on `s` nodes needs `s − 1` edges), and greedy *within that set*
achieves exactly `s − 1`, because every greedy step zeroes one member. So:

```
If the n non-zero members can be partitioned into g disjoint zero-sum groups,
total transfers = Σ(sᵢ − 1) = n − g
```

**Minimising the number of transfers is therefore the same as maximising `g`, the number
of disjoint zero-sum groups.**

**Subset DP.**

```
sum[mask] = Σ balance[i] for i in mask
dp[0]     = 0
dp[mask]  = max over i in mask ( dp[mask \ {i}] + (sum[mask] == 0 ? 1 : 0) )
```

`dp[mask]` is the maximum number of pairwise disjoint zero-sum subsets contained in `mask`.
For the full mask (which sums to zero):

```
minimum transfers = n − dp[full]
```

**Reconstruction.** `decompose()` splits the full mask into zero-sum groups that achieve
`dp`: it tries submasks that contain the lowest set bit, so each partition is considered once.
Each resulting group is then settled with `GreedySettlementAlgorithm.settle(...)`. Because a
group from the decomposition contains no proper zero-sum subset, greedy inside it uses exactly
`size − 1` transfers, and the total equals `n − dp[full]`.

Finally all transfers are sorted by `(fromUserId, toUserId, amountMinor)` for determinism.

**Complexity.** `O(n · 2ⁿ)` time and `O(2ⁿ)` memory (`sum` and `dp` arrays).
For `n = 16` there are 65,536 masks — small enough for a request thread.

**Safety limits.**
- `MAX_MEMBERS = 16` (hard cap). `SettlementOptimizer` clamps the configured
  `settlex.settlement.exact-max-members` to this value, so configuration cannot blow up memory.
- `MAX_ABS_BALANCE = 1e15` minor units per balance. With `n ≤ 16`, every subset sum stays far
  below `Long.MAX_VALUE`, so the `long` arithmetic cannot overflow.
- Inputs larger than the limit are rejected by `ExactSettlementAlgorithm.settle` with an
  `IllegalArgumentException`; callers go through `SettlementOptimizer` instead.

## 4. Choosing an algorithm (`SettlementOptimizer`)

The preview request may carry `algorithm`: `AUTO` (default), `GREEDY` or `EXACT`.
Let `k` be the number of **non-zero** balances and `limit = min(configured limit, 16)`.

| Request | `k ≤ limit` | `k > limit` |
|---|---|---|
| `AUTO` | `EXACT` | `GREEDY` |
| `EXACT` | `EXACT` | `GREEDY` (fallback) |
| `GREEDY` | `GREEDY` | `GREEDY` |

The stored plan always records the algorithm that was **actually used** (`settlements.algorithm`),
so a fallback is reported truthfully as `GREEDY` — the API never claims an exact result it did
not compute. All-zero balances are rejected before planning with
`422 BUSINESS_RULE_VIOLATION` ("All balances are settled. There is nothing to settle.").

## 5. What the tests prove

`SettlementPropertyTest` (62 tests) combines fixed cases with randomized property checks:

- **Validity**: for every generated balance vector, applying the produced transfers brings
  every member to exactly zero, no transfer has a non-positive amount, and no user pays
  themselves. Checked for greedy, exact and optimizer output.
- **Determinism**: running the same input twice gives identical transfer lists.
- **Performance guarantee**: greedy never emits more than `n − 1` transfers; exact never emits
  more transfers than greedy for the same input.
- **Minimality oracle**: for small `n` (up to about 8), a brute-force search over all
  partitions/transfer counts computes the true minimum, and `ExactSettlementAlgorithm` is
  asserted to match it.

`ExactSettlementAlgorithmTest` (10 tests) and `GreedySettlementAlgorithmTest` (12 tests) cover
edge cases: empty input, zero-sum violations, single creditor/debtor, many duplicates with
deterministic tie-breaking, negative values, the counter-example above (greedy 4 vs exact 3),
the 16-member boundary and overflow guards. `SplitCalculatorTest` (8 tests) and the integration
tests cover remainder allocation and the end-to-end flow (see below).

## 6. Settlement lifecycle

```
                  new preview (locks group row)
   ┌──────────┐  ───────────────────────────────►  old PENDING → CANCELLED
   │ PENDING  │
   └────┬─────┘
        │ confirm (locks settlement row, re-checks plan against fresh DB balances)
        ▼
   ┌──────────┐      one payment_record per transfer
   │CONFIRMED │      externally_verified = FALSE
   └──────────┘

   any expense create / correct / reverse  →  all PENDING plans → CANCELLED
```

- **Preview** (`POST /api/groups/{id}/settlements/preview`) locks the `groups` row
  (`findByIdForUpdate`), computes balances **from the database** (not from cache), stores the
  plan as `PENDING`, cancels any older pending plan and writes audit entries.
- **Confirm** (`POST /api/settlements/{id}/confirm`) locks the settlement row, rejects a
  `CONFIRMED` or `CANCELLED` plan with `409`, recomputes fresh balances and verifies that
  applying the stored transfers would zero exactly those balances. If anything changed, it
  refuses with `409` ("Balances changed after this preview was created"). Only then does it mark
  transfers `CONFIRMED` and insert one `payment_records` row per transfer.
- **Duplicate protection**: the service check is backed by the unique constraint
  `uq_payment_records_transfer`; a concurrent second confirmation cannot create a second row.
  The confirm endpoint also accepts an `Idempotency-Key`, so a retried HTTP request returns the
  original response instead of `409`.

The three concepts are kept strictly separate:

1. **Suggestion** – a `PENDING` plan. Nothing happened to the money.
2. **Member-confirmed payment record** – what a group member says was paid outside SettleX.
3. **External payment processing** – **not implemented**. SettleX never talks to a payment
   provider and never sets `externally_verified = true`.

## 7. Split arithmetic (how balances stay exact)

Settlement is only as exact as the expense splits feeding it. Splits are computed in
`SplitCalculator` with integer arithmetic only:

- **EQUAL**: `base = amount / n`, `remainder = amount % n`; the first `remainder` participants
  (sorted by user id) get one extra paise. Example: 100.00 split by 3 → 33.34, 33.33, 33.33.
- **EXACT**: entered shares must sum exactly to the amount.
- **PERCENTAGE**: percentages are stored as basis points (10000 = 100%). Shares are computed
  by the **largest-remainder (Hamilton) method**: `exactᵢ = amount · weightᵢ / total`,
  `remainderᵢ = amount · weightᵢ % total`; the `amount − Σ exactᵢ` leftover units go to the
  participants with the largest remainder (ties: lower user id). Example: 10.00 split
  33.33% / 33.33% / 33.34% → 333, 333, 334 paise.
- **SHARES**: integer units, same largest-remainder proportional allocation.

For every split type the shares sum exactly to the expense amount, so no paise are ever lost
or invented, and the zero-sum balance invariant holds.
