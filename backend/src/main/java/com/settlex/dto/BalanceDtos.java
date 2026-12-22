package com.settlex.dto;

import java.util.List;

/** Balance overview payloads. */
public final class BalanceDtos {

    private BalanceDtos() {
    }

    /**
     * Net balance of one member.
     * status is "OWES" (net &lt; 0), "IS_OWED" (net &gt; 0) or "SETTLED" (net == 0).
     */
    public record MemberBalance(
            Long userId,
            String name,
            String email,
            long paidMinor,
            long shareMinor,
            long netBalanceMinor,
            String status) {
    }

    public record GroupBalancesResponse(
            Long groupId,
            String currency,
            long totalExpenseMinor,
            long expenseCount,
            long totalOutstandingMinor,
            List<MemberBalance> balances) {
    }
}
