package com.settlex.algorithm;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GreedySettlementAlgorithmTest {

    @Test
    void allZeroBalancesProduceNoTransfers() {
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, 0L);
        balances.put(2L, 0L);
        balances.put(3L, 0L);

        assertThat(GreedySettlementAlgorithm.settle(balances)).isEmpty();
    }

    @Test
    void emptyMapProducesNoTransfers() {
        assertThat(GreedySettlementAlgorithm.settle(Map.of())).isEmpty();
    }

    @Test
    void oneCreditorAndOneDebtor() {
        Map<Long, Long> balances = Map.of(1L, -5000L, 2L, 5000L);

        List<SettlementTransferSuggestion> transfers = GreedySettlementAlgorithm.settle(balances);

        assertThat(transfers).containsExactly(new SettlementTransferSuggestion(1L, 2L, 5000L));
    }

    @Test
    void tripExampleProducesThreeTransfers() {
        // Bala paid 3000, Rahul 1500, Kiran 1000, Arjun 0; total 5600 -> wait: 3000+1500+1000 = 5500
        // Equal share of 5500 among 4 = 1375 (with 1000 paise odd remainder handled by splitter).
        // Here we test the settlement engine directly with the resulting net balances.
        Map<Long, Long> balances = Map.of(
                1L, 162_500L,   // Bala  +1625.00
                2L, 12_500L,    // Rahul +125.00
                3L, -27_500L,   // Kiran -275.00
                4L, -147_500L); // Arjun -1475.00

        List<SettlementTransferSuggestion> transfers = GreedySettlementAlgorithm.settle(balances);

        assertThat(transfers).hasSize(3);
        assertSettled(balances, transfers);
    }

    @Test
    void multipleCreditorsAndDebtorsAreMatchedLargestFirst() {
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, 7000L);
        balances.put(2L, 3000L);
        balances.put(3L, -4000L);
        balances.put(4L, -6000L);

        List<SettlementTransferSuggestion> transfers = GreedySettlementAlgorithm.settle(balances);

        // Largest debtor (4: -6000) pays largest creditor (1: +7000) 6000; then 3 pays 1 the remaining 1000 and 2 the last 3000.
        assertThat(transfers).containsExactly(
                new SettlementTransferSuggestion(3L, 1L, 1000L),
                new SettlementTransferSuggestion(3L, 2L, 3000L),
                new SettlementTransferSuggestion(4L, 1L, 6000L));
        assertSettled(balances, transfers);
    }

    @Test
    void handlesOddPaiseAmountsExactly() {
        Map<Long, Long> balances = Map.of(1L, 1L, 2L, 1L, 3L, -1L, 4L, -1L);

        List<SettlementTransferSuggestion> transfers = GreedySettlementAlgorithm.settle(balances);

        assertThat(transfers).hasSize(2);
        assertSettled(balances, transfers);
    }

    @Test
    void handlesLargeAmountsWithoutOverflow() {
        long big = 900_000_000_000_000L;
        Map<Long, Long> balances = Map.of(1L, big, 2L, 1L, 3L, -(big + 1L));

        List<SettlementTransferSuggestion> transfers = GreedySettlementAlgorithm.settle(balances);

        assertThat(transfers).hasSize(2);
        assertSettled(balances, transfers);
    }

    @Test
    void identicalBalancesAreDeterministicByUserId() {
        TreeMap<Long, Long> balances = new TreeMap<>();
        balances.put(1L, 500L);
        balances.put(2L, 500L);
        balances.put(3L, -500L);
        balances.put(4L, -500L);

        List<SettlementTransferSuggestion> transfers = GreedySettlementAlgorithm.settle(balances);

        assertThat(transfers).containsExactly(
                new SettlementTransferSuggestion(3L, 1L, 500L),
                new SettlementTransferSuggestion(4L, 2L, 500L));
        assertSettled(balances, transfers);
    }

    @Test
    void outputIsIndependentOfInputOrder() {
        Map<Long, Long> ascending = new LinkedHashMap<>();
        ascending.put(1L, 162_500L);
        ascending.put(2L, 12_500L);
        ascending.put(3L, -27_500L);
        ascending.put(4L, -147_500L);

        Map<Long, Long> descending = new LinkedHashMap<>();
        descending.put(4L, -147_500L);
        descending.put(3L, -27_500L);
        descending.put(2L, 12_500L);
        descending.put(1L, 162_500L);

        assertThat(GreedySettlementAlgorithm.settle(ascending))
                .isEqualTo(GreedySettlementAlgorithm.settle(descending));
    }

    @Test
    void rejectsNullMapAndNonZeroSum() {
        assertThatThrownBy(() -> GreedySettlementAlgorithm.settle(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("null");

        assertThatThrownBy(() -> GreedySettlementAlgorithm.settle(Map.of(1L, 100L, 2L, -99L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sum to zero");
    }

    @Test
    void rejectsNullKeysAndValues() {
        Map<Long, Long> nullKey = new LinkedHashMap<>();
        nullKey.put(null, 100L);
        nullKey.put(2L, -100L);
        assertThatThrownBy(() -> GreedySettlementAlgorithm.settle(nullKey))
                .isInstanceOf(IllegalArgumentException.class);

        Map<Long, Long> nullValue = new LinkedHashMap<>();
        nullValue.put(1L, null);
        assertThatThrownBy(() -> GreedySettlementAlgorithm.settle(nullValue))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsOverflowingSum() {
        Map<Long, Long> balances = new LinkedHashMap<>();
        balances.put(1L, Long.MAX_VALUE);
        balances.put(2L, Long.MAX_VALUE);
        balances.put(3L, Long.MIN_VALUE);

        assertThatThrownBy(() -> GreedySettlementAlgorithm.settle(balances))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Applies the transfers to the balances and checks that every balance becomes zero. */
    static void assertSettled(Map<Long, Long> balances, List<SettlementTransferSuggestion> transfers) {
        Map<Long, Long> remaining = new TreeMap<>(balances);
        long totalTransferred = 0L;
        for (SettlementTransferSuggestion transfer : transfers) {
            assertThat(transfer.amountMinor()).isPositive();
            assertThat(transfer.fromUserId()).isNotEqualTo(transfer.toUserId());
            remaining.merge(transfer.fromUserId(), transfer.amountMinor(), Math::addExact);
            remaining.merge(transfer.toUserId(), -transfer.amountMinor(), Math::addExact);
            totalTransferred = Math.addExact(totalTransferred, transfer.amountMinor());
        }
        assertThat(remaining.values()).allMatch(value -> value == 0L);

        long totalOwed = balances.values().stream().filter(v -> v < 0).mapToLong(v -> -v).sum();
        long totalReceivable = balances.values().stream().filter(v -> v > 0).mapToLong(v -> v).sum();
        assertThat(totalOwed).isEqualTo(totalReceivable);
        assertThat(totalTransferred).isGreaterThanOrEqualTo(totalReceivable);
    }
}
