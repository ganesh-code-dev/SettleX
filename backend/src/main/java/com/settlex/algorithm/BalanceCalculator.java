package com.settlex.algorithm;

import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;

/**
 * Pure balance arithmetic shared by balances, analytics and settlement.
 *
 * <pre>
 *   net balance = total amount paid - total expense share
 *   net &gt; 0  ->  the member must receive money
 *   net &lt; 0  ->  the member owes money
 * </pre>
 *
 * All values are minor units held in {@code long}; no floating point is used anywhere.
 */
public final class BalanceCalculator {

    private BalanceCalculator() {
    }

    /**
     * @param paidByUser  userId -&gt; amount paid by that user
     * @param owedByUser  userId -&gt; amount owed by that user
     * @param memberIds   users that must appear in the result, even with a zero balance
     * @return net balance per user, sorted by user id
     * @throws IllegalStateException if total paid does not equal total owed (broken ledger)
     */
    public static TreeMap<Long, Long> netBalances(Map<Long, Long> paidByUser,
                                                  Map<Long, Long> owedByUser,
                                                  Collection<Long> memberIds) {
        TreeMap<Long, Long> result = new TreeMap<>();
        for (Long memberId : memberIds) {
            result.put(memberId, 0L);
        }
        long totalPaid = 0L;
        long totalOwed = 0L;

        for (Map.Entry<Long, Long> entry : paidByUser.entrySet()) {
            result.merge(entry.getKey(), entry.getValue(), Math::addExact);
            totalPaid = Math.addExact(totalPaid, entry.getValue());
        }
        for (Map.Entry<Long, Long> entry : owedByUser.entrySet()) {
            result.merge(entry.getKey(), Math.negateExact(entry.getValue()), Math::addExact);
            totalOwed = Math.addExact(totalOwed, entry.getValue());
        }
        if (totalPaid != totalOwed) {
            throw new IllegalStateException(
                    "Ledger is inconsistent: total paid " + totalPaid + " != total owed " + totalOwed);
        }
        return result;
    }
}
