package com.settlex.algorithm;

import java.util.Arrays;

/**
 * Integer-only split arithmetic.
 *
 * <p>Every split distributes whole minor units (paise) and returns shares that sum
 * exactly to the expense amount. Remainders from integer division are assigned with the
 * largest-remainder (Hamilton) method; ties are broken by the position in the input list,
 * which callers sort by user id, so the result is deterministic and reproducible.</p>
 */
public final class SplitCalculator {

    private SplitCalculator() {
    }

    /**
     * Equal split. The first {@code amount % n} participants (input order) pay one extra unit.
     *
     * @param amountMinor  amount to split, &gt;= 0
     * @param participants number of participants, &gt; 0
     * @return shares in minor units, length = participants, sum = amountMinor
     */
    public static long[] equalSplit(long amountMinor, int participants) {
        if (participants <= 0) {
            throw new IllegalArgumentException("At least one participant is required");
        }
        if (amountMinor < 0) {
            throw new IllegalArgumentException("Amount must not be negative");
        }
        long base = amountMinor / participants;
        long remainder = amountMinor % participants;
        long[] shares = new long[participants];
        for (int i = 0; i < participants; i++) {
            shares[i] = base + (i < remainder ? 1L : 0L);
        }
        return shares;
    }

    /**
     * Splits an amount proportionally to integer weights using the largest-remainder method.
     *
     * <pre>
     *   exact_i     = amount * weight_i / totalWeight          (integer division)
     *   remainder_i = amount * weight_i % totalWeight
     *   left        = amount - sum(exact_i)   (&lt; participants)
     *   give +1 to the `left` participants with the largest remainder_i (ties: lower index)
     * </pre>
     *
     * This is used for both PERCENTAGE splits (weights in basis points, total 10000)
     * and SHARES splits (custom units).
     *
     * @param amountMinor amount to split, &gt;= 0
     * @param weights     positive weights, at least one
     * @return shares in minor units, same length as weights, sum = amountMinor exactly
     */
    public static long[] proportionalSplit(long amountMinor, int[] weights) {
        if (weights == null || weights.length == 0) {
            throw new IllegalArgumentException("At least one weight is required");
        }
        if (amountMinor < 0) {
            throw new IllegalArgumentException("Amount must not be negative");
        }
        long totalWeight = 0L;
        for (int weight : weights) {
            if (weight <= 0) {
                throw new IllegalArgumentException("All weights must be positive");
            }
            totalWeight = Math.addExact(totalWeight, weight);
        }

        int n = weights.length;
        long[] shares = new long[n];
        long[] remainders = new long[n];
        long allocated = 0L;
        for (int i = 0; i < n; i++) {
            // multiplyExact guards against overflow: amount * weight must fit in a long.
            long numerator = Math.multiplyExact(amountMinor, (long) weights[i]);
            shares[i] = numerator / totalWeight;
            remainders[i] = numerator % totalWeight;
            allocated = Math.addExact(allocated, shares[i]);
        }

        long left = amountMinor - allocated;
        if (left < 0 || left >= n) {
            throw new IllegalStateException("Largest-remainder allocation produced an invalid remainder");
        }
        if (left > 0) {
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) {
                order[i] = i;
            }
            // Largest fractional part first; equal fractions keep the lower index first.
            Arrays.sort(order, (a, b) -> {
                int byRemainder = Long.compare(remainders[b], remainders[a]);
                return byRemainder != 0 ? byRemainder : Integer.compare(a, b);
            });
            for (int k = 0; k < left; k++) {
                shares[order[k]] += 1L;
            }
        }
        return shares;
    }
}
