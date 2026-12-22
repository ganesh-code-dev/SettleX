package com.settlex.algorithm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Algorithm B - Exact minimum-transfer settlement by subset dynamic programming.
 *
 * <h2>Key observation</h2>
 * If a zero-sum set of {@code s} members can be partitioned into {@code g} disjoint
 * zero-sum groups, each group of size {@code s_i} can be settled with {@code s_i - 1}
 * transfers (repeatedly match the largest debtor of that group with its largest
 * creditor). Total transfers = {@code sum(s_i - 1) = s - g}. Minimising transfers is
 * therefore the same as maximising {@code g}, the number of zero-sum groups.
 *
 * <h2>DP</h2>
 * <pre>
 *   sum[mask] = sum of balances in mask
 *   dp[0]     = 0
 *   dp[mask]  = max over i in mask of dp[mask \ {i}]  +  (sum[mask] == 0 ? 1 : 0)
 * </pre>
 * {@code dp[mask]} is the maximum number of pairwise disjoint zero-sum subsets inside
 * {@code mask}. For the full mask (which sums to zero) the minimum number of transfers
 * is {@code n - dp[full]}.
 *
 * <h2>Complexity</h2>
 * Time O(n * 2^n), space O(2^n). Safe limit is enforced by the caller
 * (default 16 non-zero balances, i.e. 65,536 masks). Larger inputs are rejected here
 * and must use {@link GreedySettlementAlgorithm} or {@link SettlementOptimizer}.
 *
 * <p>All arithmetic uses {@code long} minor units. Intermediate subset sums are bounded
 * by {@link #MAX_ABS_BALANCE} * {@link #MAX_MEMBERS}, well below {@link Long#MAX_VALUE}.</p>
 */
public final class ExactSettlementAlgorithm {

    /** Hard upper bound of the exact solver (2^16 masks). */
    public static final int MAX_MEMBERS = 16;

    /** Balances above this absolute value are rejected, which keeps subset sums overflow-free. */
    public static final long MAX_ABS_BALANCE = 1_000_000_000_000_000L; // 1e15 minor units

    private ExactSettlementAlgorithm() {
    }

    /**
     * Computes a minimum-transfer settlement plan.
     *
     * @param netBalances map userId -&gt; net balance (minor units), must sum to zero
     * @return transfers in deterministic order; the count is minimal for the given balances
     * @throws IllegalArgumentException if the input is invalid or has more than
     *                                  {@link #MAX_MEMBERS} non-zero balances
     */
    public static List<SettlementTransferSuggestion> settle(Map<Long, Long> netBalances) {
        TreeMap<Long, Long> balances = SettlementValidator.validateAndNormalize(netBalances);
        int n = balances.size();
        if (n == 0) {
            return List.of();
        }
        if (n == 1) {
            // Cannot happen with a zero sum, kept as a safety guard.
            throw new IllegalArgumentException("A single non-zero balance cannot sum to zero");
        }
        if (n > MAX_MEMBERS) {
            throw new IllegalArgumentException(
                    "Exact settlement supports at most " + MAX_MEMBERS + " non-zero balances, got " + n);
        }

        long[] userIds = new long[n];
        long[] amounts = new long[n];
        int index = 0;
        for (Map.Entry<Long, Long> entry : balances.entrySet()) {
            long amount = entry.getValue();
            if (Math.abs(amount) > MAX_ABS_BALANCE) {
                throw new IllegalArgumentException("Balance exceeds the exact solver limit: " + amount);
            }
            userIds[index] = entry.getKey();
            amounts[index] = amount;
            index++;
        }

        int totalMasks = 1 << n;
        long[] subsetSum = new long[totalMasks];
        int[] dp = new int[totalMasks];

        for (int mask = 1; mask < totalMasks; mask++) {
            int lowestBit = mask & -mask;
            int bitIndex = Integer.numberOfTrailingZeros(lowestBit);
            int rest = mask ^ lowestBit;
            subsetSum[mask] = subsetSum[rest] + amounts[bitIndex];

            int best = 0;
            for (int bits = mask; bits != 0; bits &= bits - 1) {
                int withoutOne = mask ^ (bits & -bits);
                if (dp[withoutOne] > best) {
                    best = dp[withoutOne];
                }
            }
            dp[mask] = subsetSum[mask] == 0L ? best + 1 : best;
        }

        List<Integer> groups = new ArrayList<>();
        decompose(totalMasks - 1, subsetSum, dp, groups);

        List<SettlementTransferSuggestion> transfers = new ArrayList<>();
        for (int groupMask : groups) {
            transfers.addAll(settleGroup(groupMask, userIds, amounts));
        }

        transfers.sort(Comparator.comparingLong(SettlementTransferSuggestion::fromUserId)
                .thenComparingLong(SettlementTransferSuggestion::toUserId)
                .thenComparingLong(SettlementTransferSuggestion::amountMinor));
        return List.copyOf(transfers);
    }

    /**
     * Splits a zero-sum mask into zero-sum groups that achieve dp[mask].
     * Enumerates submasks containing the lowest bit so every partition is found once.
     */
    private static void decompose(int mask, long[] subsetSum, int[] dp, List<Integer> groups) {
        if (mask == 0) {
            return;
        }
        if (dp[mask] <= 1) {
            groups.add(mask);
            return;
        }
        int lowestBit = mask & -mask;
        for (int sub = (mask - 1) & mask; sub != 0; sub = (sub - 1) & mask) {
            if ((sub & lowestBit) == 0) {
                continue;
            }
            int other = mask ^ sub;
            if (other == 0) {
                continue;
            }
            if (subsetSum[sub] == 0L && dp[sub] > 0 && dp[other] > 0 && dp[sub] + dp[other] == dp[mask]) {
                decompose(sub, subsetSum, dp, groups);
                decompose(other, subsetSum, dp, groups);
                return;
            }
        }
        // Unreachable for valid DP states; keeps the method total.
        groups.add(mask);
    }

    /**
     * Settles one zero-sum group. Greedy matching inside a zero-sum group that has no
     * proper zero-sum subset uses exactly (size - 1) transfers, which is optimal for
     * that group, so the total over all groups is n - dp[full].
     */
    private static List<SettlementTransferSuggestion> settleGroup(int groupMask, long[] userIds, long[] amounts) {
        TreeMap<Long, Long> groupBalances = new TreeMap<>();
        for (int i = 0; i < userIds.length; i++) {
            if ((groupMask & (1 << i)) != 0) {
                groupBalances.put(userIds[i], amounts[i]);
            }
        }
        return GreedySettlementAlgorithm.settle(groupBalances);
    }
}
