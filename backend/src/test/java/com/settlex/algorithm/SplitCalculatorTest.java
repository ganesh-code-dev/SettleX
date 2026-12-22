package com.settlex.algorithm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SplitCalculatorTest {

    @Test
    void equalSplitDistributesRemainderToFirstParticipants() {
        assertThat(SplitCalculator.equalSplit(10_000L, 4)).containsExactly(2500L, 2500L, 2500L, 2500L);
        assertThat(SplitCalculator.equalSplit(10L, 4)).containsExactly(3L, 3L, 2L, 2L);
        assertThat(SplitCalculator.equalSplit(10L, 3)).containsExactly(4L, 3L, 3L);
        assertThat(SplitCalculator.equalSplit(1L, 3)).containsExactly(1L, 0L, 0L);
        assertThat(SplitCalculator.equalSplit(0L, 3)).containsExactly(0L, 0L, 0L);
    }

    @Test
    void equalSplitAlwaysConservesTheAmount() {
        for (long amount = 1; amount <= 200; amount++) {
            for (int n = 1; n <= 9; n++) {
                long[] shares = SplitCalculator.equalSplit(amount, n);
                assertThat(shares).hasSize(n);
                assertThat(sum(shares)).isEqualTo(amount);
                long min = Long.MAX_VALUE;
                long max = Long.MIN_VALUE;
                for (long share : shares) {
                    min = Math.min(min, share);
                    max = Math.max(max, share);
                }
                assertThat(max - min).isLessThanOrEqualTo(1L);
            }
        }
    }

    @Test
    void proportionalSplitUsesLargestRemainderMethod() {
        // 100 split as 1:1:1 -> 34,33,33 (all remainders equal, lower index first)
        assertThat(SplitCalculator.proportionalSplit(100L, new int[]{1, 1, 1})).containsExactly(34L, 33L, 33L);

        // 100 paise split 50% / 30% / 20%
        assertThat(SplitCalculator.proportionalSplit(100L, new int[]{5000, 3000, 2000}))
                .containsExactly(50L, 30L, 20L);

        // 1001 paise 33.33% each (3333 bp, 3333 bp, 3334 bp)
        long[] shares = SplitCalculator.proportionalSplit(1001L, new int[]{3333, 3333, 3334});
        assertThat(sum(shares)).isEqualTo(1001L);
    }

    @Test
    void proportionalSplitRoundsFairly() {
        // 10 paise split 1:1:1: exact shares are 3.333 each -> 4,3,3
        assertThat(SplitCalculator.proportionalSplit(10L, new int[]{1, 1, 1})).containsExactly(4L, 3L, 3L);
        // weights 2:1 on 10 paise -> 6.667 and 3.333 -> 7 and 3
        assertThat(SplitCalculator.proportionalSplit(10L, new int[]{2, 1})).containsExactly(7L, 3L);
    }

    @Test
    void proportionalSplitConservesAmountForRandomWeights() {
        java.util.Random random = new java.util.Random(42);
        for (int iteration = 0; iteration < 500; iteration++) {
            long amount = random.nextLong(0L, 10_000_000L);
            int n = 1 + random.nextInt(10);
            int[] weights = new int[n];
            for (int i = 0; i < n; i++) {
                weights[i] = 1 + random.nextInt(10_000);
            }
            long[] shares = SplitCalculator.proportionalSplit(amount, weights);
            assertThat(shares).hasSize(n);
            assertThat(sum(shares)).isEqualTo(amount);
            for (long share : shares) {
                assertThat(share).isNotNegative();
            }
        }
    }

    @Test
    void rejectsInvalidInputs() {
        assertThatThrownBy(() -> SplitCalculator.equalSplit(100L, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SplitCalculator.equalSplit(-1L, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SplitCalculator.proportionalSplit(100L, new int[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SplitCalculator.proportionalSplit(100L, new int[]{1, 0}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SplitCalculator.proportionalSplit(-5L, new int[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SplitCalculator.proportionalSplit(100L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void balanceCalculatorComputesPaidMinusShare() {
        java.util.Map<Long, Long> paid = java.util.Map.of(1L, 300_000L, 2L, 150_000L);
        java.util.Map<Long, Long> owed = java.util.Map.of(1L, 137_500L, 2L, 137_500L, 3L, 137_500L, 4L, 37_500L);

        java.util.TreeMap<Long, Long> net = BalanceCalculator.netBalances(paid, owed, java.util.List.of(1L, 2L, 3L, 4L));

        assertThat(net.get(1L)).isEqualTo(162_500L);
        assertThat(net.get(2L)).isEqualTo(12_500L);
        assertThat(net.get(3L)).isEqualTo(-137_500L);
        assertThat(net.get(4L)).isEqualTo(-37_500L);
        assertThat(net.values().stream().mapToLong(Long::longValue).sum()).isZero();
    }

    @Test
    void balanceCalculatorDetectsBrokenLedger() {
        assertThatThrownBy(() -> BalanceCalculator.netBalances(
                java.util.Map.of(1L, 100L), java.util.Map.of(2L, 99L), java.util.List.of(1L, 2L)))
                .isInstanceOf(IllegalStateException.class);
    }

    private static long sum(long[] values) {
        long sum = 0L;
        for (long value : values) {
            sum = Math.addExact(sum, value);
        }
        return sum;
    }
}
