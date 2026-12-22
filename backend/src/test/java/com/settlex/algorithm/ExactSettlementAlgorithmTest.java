package com.settlex.algorithm;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.settlex.algorithm.GreedySettlementAlgorithmTest.assertSettled;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExactSettlementAlgorithmTest {

    @Test
    void allZeroBalancesProduceNoTransfers() {
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, 0L);
        balances.put(2L, 0L);

        assertThat(ExactSettlementAlgorithm.settle(balances)).isEmpty();
    }

    @Test
    void oneCreditorAndOneDebtor() {
        List<SettlementTransferSuggestion> transfers = ExactSettlementAlgorithm.settle(Map.of(1L, -1234L, 2L, 1234L));

        assertThat(transfers).containsExactly(new SettlementTransferSuggestion(1L, 2L, 1234L));
    }

    @Test
    void usesFewerTransfersThanGreedyWhenGreedyIsSuboptimal() {
        // Groups {10, -6, -4} and {8, -8}: 3 transfers are enough; greedy produces 4.
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, 1000L);
        balances.put(2L, 800L);
        balances.put(3L, -800L);
        balances.put(4L, -600L);
        balances.put(5L, -400L);

        List<SettlementTransferSuggestion> greedy = GreedySettlementAlgorithm.settle(balances);
        List<SettlementTransferSuggestion> exact = ExactSettlementAlgorithm.settle(balances);

        assertThat(greedy).hasSize(4);
        assertThat(exact).hasSize(3);
        assertSettled(balances, greedy);
        assertSettled(balances, exact);
    }

    @Test
    void findsMaximumZeroSumPartition() {
        // {6,-6}, {5,-5}, {4,-4} -> 3 groups -> 6 - 3 = 3 transfers.
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, 600L);
        balances.put(2L, -600L);
        balances.put(3L, 500L);
        balances.put(4L, -500L);
        balances.put(5L, 400L);
        balances.put(6L, -400L);

        List<SettlementTransferSuggestion> transfers = ExactSettlementAlgorithm.settle(balances);

        assertThat(transfers).hasSize(3);
        assertSettled(balances, transfers);
    }

    @Test
    void handlesOddPaiseAndLargeAmounts() {
        long big = 100_000_000_000L;
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, big + 1L);
        balances.put(2L, 3L);
        balances.put(3L, -big);
        balances.put(4L, -4L);

        List<SettlementTransferSuggestion> transfers = ExactSettlementAlgorithm.settle(balances);

        // {big+1, -big, ...}: no clean pair except 3 with -? ; the full set is zero-sum.
        assertThat(transfers.size()).isLessThanOrEqualTo(3);
        assertSettled(balances, transfers);
    }

    @Test
    void identicalBalancesAreSettledPairwise() {
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, 250L);
        balances.put(2L, 250L);
        balances.put(3L, -250L);
        balances.put(4L, -250L);

        List<SettlementTransferSuggestion> transfers = ExactSettlementAlgorithm.settle(balances);

        // Two transfers are the minimum; the exact pairing depends on the deterministic
        // group decomposition, so we check size, validity and repeatability.
        assertThat(transfers).hasSize(2);
        assertThat(transfers).allMatch(transfer -> transfer.amountMinor() == 250L);
        assertSettled(balances, transfers);
        assertThat(ExactSettlementAlgorithm.settle(balances)).isEqualTo(transfers);
    }

    @Test
    void deterministicOutputForSameInput() {
        Map<Long, Long> first = new LinkedHashMap<>();
        first.put(1L, 700L);
        first.put(2L, 300L);
        first.put(3L, -400L);
        first.put(4L, -600L);

        Map<Long, Long> second = new LinkedHashMap<>();
        second.put(4L, -600L);
        second.put(3L, -400L);
        second.put(2L, 300L);
        second.put(1L, 700L);

        assertThat(ExactSettlementAlgorithm.settle(first)).isEqualTo(ExactSettlementAlgorithm.settle(second));
    }

    @Test
    void supportsMaximumGroupSizeOfSixteen() {
        Map<Long, Long> balances = new LinkedHashMap<>();
        // 8 pairs of +1000 / -1000 -> optimal is 8 transfers.
        for (int i = 1; i <= 8; i++) {
            balances.put((long) i, 1000L);
            balances.put((long) (i + 8), -1000L);
        }

        List<SettlementTransferSuggestion> transfers = ExactSettlementAlgorithm.settle(balances);

        assertThat(transfers).hasSize(8);
        assertSettled(balances, transfers);
    }

    @Test
    void rejectsMoreThanSixteenNonZeroBalances() {
        Map<Long, Long> balances = new LinkedHashMap<>();
        for (int i = 1; i <= 16; i++) {
            balances.put((long) i, 100L);
            balances.put((long) (i + 16), -100L);
        }

        assertThatThrownBy(() -> ExactSettlementAlgorithm.settle(balances))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 16");
    }

    @Test
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> ExactSettlementAlgorithm.settle(Map.of(1L, 10L, 2L, -5L)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> ExactSettlementAlgorithm.settle(Map.of(1L, 5L)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> ExactSettlementAlgorithm.settle(Map.of(1L, ExactSettlementAlgorithm.MAX_ABS_BALANCE + 1L, 2L, -(ExactSettlementAlgorithm.MAX_ABS_BALANCE + 1L))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
    }
}
