package com.settlex.algorithm;

import java.util.Map;
import java.util.TreeMap;

/**
 * Shared input rules for all settlement algorithms.
 *
 * <p>Input is a map userId -&gt; net balance in minor units, where a positive value
 * means the user must receive money and a negative value means the user owes money.
 * Because every rupee paid by one member is a rupee owed by some member, the net
 * balances of a valid ledger always sum to zero.</p>
 */
public final class SettlementValidator {

    private SettlementValidator() {
    }

    /**
     * Validates the balances and returns them without zero balances, sorted by user id.
     *
     * @throws IllegalArgumentException if the map is null, contains null keys/values,
     *                                  or the balances do not sum to zero
     */
    public static TreeMap<Long, Long> validateAndNormalize(Map<Long, Long> netBalances) {
        if (netBalances == null) {
            throw new IllegalArgumentException("netBalances must not be null");
        }
        TreeMap<Long, Long> normalized = new TreeMap<>();
        long sum = 0L;
        for (Map.Entry<Long, Long> entry : netBalances.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("netBalances must not contain null keys or values");
            }
            long value = entry.getValue();
            try {
                sum = Math.addExact(sum, value);
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException("net balances overflow the supported range");
            }
            if (value != 0L) {
                normalized.put(entry.getKey(), value);
            }
        }
        if (sum != 0L) {
            throw new IllegalArgumentException("net balances must sum to zero, but sum to " + sum);
        }
        return normalized;
    }
}
