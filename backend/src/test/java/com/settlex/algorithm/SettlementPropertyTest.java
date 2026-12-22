package com.settlex.algorithm;

import com.settlex.entity.SettlementAlgorithm;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static com.settlex.algorithm.GreedySettlementAlgorithmTest.assertSettled;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Property-based checks over randomized balance configurations.
 *
 * <p>For every configuration both algorithms must:</p>
 * <ul>
 *   <li>preserve total value and settle every balance to exactly zero,</li>
 *   <li>never transfer more than the total debt,</li>
 *   <li>produce the same (not larger) transfer count for the exact algorithm than greedy,</li>
 *   <li>match a brute-force minimum for small groups (n &lt;= 7).</li>
 * </ul>
 */
class SettlementPropertyTest {

    private static Map<Long, Long> randomZeroSumBalances(Random random, int n, long maxMagnitude) {
        while (true) {
            Map<Long, Long> balances = new LinkedHashMap<>();
            long sum = 0L;
            for (int i = 0; i < n - 1; i++) {
                long value = nextNonZero(random, maxMagnitude);
                balances.put((long) (i + 1), value);
                sum = Math.addExact(sum, value);
            }
            long last = -sum;
            if (last != 0L) {
                balances.put((long) n, last);
                return balances;
            }
        }
    }

    private static long nextNonZero(Random random, long maxMagnitude) {
        long value = 0L;
        while (value == 0L) {
            // Mix small and large magnitudes to exercise remainders and big numbers.
            if (random.nextInt(4) == 0) {
                value = random.nextLong(1L, Math.max(2L, maxMagnitude / 1000L + 1L));
            } else {
                value = random.nextLong(-maxMagnitude, maxMagnitude + 1L);
            }
        }
        return value;
    }

    @RepeatedTest(40)
    void exactMatchesBruteForceMinimumForSmallGroups() {
        Random random = new Random();
        int n = 2 + random.nextInt(6); // 2..7 members
        Map<Long, Long> balances = randomZeroSumBalances(random, n, 50L);

        List<SettlementTransferSuggestion> exact = ExactSettlementAlgorithm.settle(balances);
        List<SettlementTransferSuggestion> greedy = GreedySettlementAlgorithm.settle(balances);

        int bruteForce = bruteForceMinTransfers(balances);
        assertSettled(balances, exact);
        assertSettled(balances, greedy);
        assertThat(exact).hasSize(bruteForce);
        assertThat(exact.size()).isLessThanOrEqualTo(greedy.size());
    }

    @RepeatedTest(20)
    void exactSettlesRandomLargerGroupsAndIsNeverWorseThanGreedy() {
        Random random = new Random();
        int n = 8 + random.nextInt(9); // 8..16 members
        Map<Long, Long> balances = randomZeroSumBalances(random, n, 1_000_000_000L);

        List<SettlementTransferSuggestion> exact = ExactSettlementAlgorithm.settle(balances);
        List<SettlementTransferSuggestion> greedy = GreedySettlementAlgorithm.settle(balances);

        assertSettled(balances, exact);
        assertSettled(balances, greedy);
        assertThat(exact.size()).isLessThanOrEqualTo(greedy.size());
        assertThat(exact.size()).isLessThanOrEqualTo(n - 1);
        assertThat(greedy.size()).isLessThanOrEqualTo(n - 1);
    }

    @Test
    void optimizerFallsBackToGreedyAboveTheExactLimit() {
        SettlementOptimizer optimizer = new SettlementOptimizer(3);

        Map<Long, Long> small = new LinkedHashMap<>();
        small.put(1L, 900L);
        small.put(2L, -400L);
        small.put(3L, -500L);
        SettlementPlan exactPlan = optimizer.plan(small, null);
        assertThat(exactPlan.algorithm()).isEqualTo(SettlementAlgorithm.EXACT);
        assertThat(exactPlan.transfers()).hasSize(2);

        Map<Long, Long> large = new LinkedHashMap<>();
        large.put(1L, 900L);
        large.put(2L, -400L);
        large.put(3L, -300L);
        large.put(4L, -200L);
        SettlementPlan fallbackPlan = optimizer.plan(large, SettlementAlgorithm.EXACT);
        assertThat(fallbackPlan.algorithm()).isEqualTo(SettlementAlgorithm.GREEDY);
        assertSettled(large, fallbackPlan.transfers());
    }

    @Test
    void optimizerUsesGreedyWhenRequestedAndExactWhenAuto() {
        SettlementOptimizer optimizer = new SettlementOptimizer(16);
        Map<Long, Long> balances = Map.of(1L, 800L, 2L, -800L, 3L, 300L, 4L, -300L);

        assertThat(optimizer.plan(balances, SettlementAlgorithm.GREEDY).algorithm()).isEqualTo(SettlementAlgorithm.GREEDY);
        assertThat(optimizer.plan(balances, null).algorithm()).isEqualTo(SettlementAlgorithm.EXACT);
        assertThat(optimizer.plan(balances, SettlementAlgorithm.EXACT).algorithm()).isEqualTo(SettlementAlgorithm.EXACT);
    }

    /**
     * Exact search for the minimum number of transfers (standard debtor/creditor matching DFS).
     * Only practical for small n, which is why it is used here as a test oracle.
     */
    private static int bruteForceMinTransfers(Map<Long, Long> balances) {
        long[] values = balances.values().stream().filter(v -> v != 0L).mapToLong(Long::longValue).toArray();
        return dfs(values, 0);
    }

    private static int dfs(long[] values, int start) {
        int n = values.length;
        int i = start;
        while (i < n && values[i] == 0L) {
            i++;
        }
        if (i == n) {
            return 0;
        }
        int best = Integer.MAX_VALUE;
        for (int j = i + 1; j < n; j++) {
            if ((values[i] > 0 && values[j] < 0) || (values[i] < 0 && values[j] > 0)) {
                // Remember the sign BEFORE the transfer: values[i] may become exactly zero.
                boolean iPositive = values[i] > 0;
                long amount = Math.min(Math.abs(values[i]), Math.abs(values[j]));
                if (iPositive) {
                    values[i] -= amount;
                    values[j] += amount;
                } else {
                    values[i] += amount;
                    values[j] -= amount;
                }
                best = Math.min(best, 1 + dfs(values, i));
                if (iPositive) {
                    values[i] += amount;
                    values[j] -= amount;
                } else {
                    values[i] -= amount;
                    values[j] += amount;
                }
            }
        }
        return best;
    }
}
