package com.settlex.algorithm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Algorithm A - Greedy debt settlement with priority queues.
 *
 * <p>Idea: always match the largest debtor with the largest creditor and transfer
 * the smaller of the two outstanding amounts. The smaller side becomes zero after
 * every step, so at most n - 1 transfers are produced for n non-zero balances.</p>
 *
 * <p>Complexity: O(n log n) time (n heap poll/offer pairs) and O(n) space.
 * The result is deterministic: heaps break ties by user id, and the output is
 * sorted by (fromUserId, toUserId).</p>
 *
 * <p>Limitation: greedy is a heuristic. It finds a valid and usually small plan,
 * but it is NOT guaranteed to use the globally minimum number of transfers.
 * See {@link ExactSettlementAlgorithm} for that.</p>
 */
public final class GreedySettlementAlgorithm {

    /** Largest amount first; equal amounts are ordered by the smaller user id. */
    private static final Comparator<Node> LARGEST_FIRST =
            Comparator.comparingLong(Node::amount).reversed().thenComparingLong(Node::userId);

    private GreedySettlementAlgorithm() {
    }

    public static List<SettlementTransferSuggestion> settle(Map<Long, Long> netBalances) {
        Map<Long, Long> balances = SettlementValidator.validateAndNormalize(netBalances);

        PriorityQueue<Node> creditors = new PriorityQueue<>(LARGEST_FIRST);
        PriorityQueue<Node> debtors = new PriorityQueue<>(LARGEST_FIRST);

        for (Map.Entry<Long, Long> entry : balances.entrySet()) {
            long userId = entry.getKey();
            long net = entry.getValue();
            if (net > 0) {
                creditors.add(new Node(userId, net));
            } else if (net < 0) {
                // Store the amount owed as a positive number; Math.negateExact guards Long.MIN_VALUE.
                debtors.add(new Node(userId, Math.negateExact(net)));
            }
        }

        List<SettlementTransferSuggestion> transfers = new ArrayList<>();
        while (!creditors.isEmpty() && !debtors.isEmpty()) {
            Node creditor = creditors.poll();
            Node debtor = debtors.poll();

            long amount = Math.min(creditor.amount(), debtor.amount());
            transfers.add(new SettlementTransferSuggestion(debtor.userId(), creditor.userId(), amount));

            long creditorLeft = creditor.amount() - amount;
            long debtorLeft = debtor.amount() - amount;
            if (creditorLeft > 0) {
                creditors.add(new Node(creditor.userId(), creditorLeft));
            }
            if (debtorLeft > 0) {
                debtors.add(new Node(debtor.userId(), debtorLeft));
            }
        }

        // A zero-sum input always drains both queues completely.
        if (!creditors.isEmpty() || !debtors.isEmpty()) {
            throw new IllegalStateException("Greedy settlement could not settle all balances");
        }

        transfers.sort(Comparator.comparingLong(SettlementTransferSuggestion::fromUserId)
                .thenComparingLong(SettlementTransferSuggestion::toUserId)
                .thenComparingLong(SettlementTransferSuggestion::amountMinor));
        return List.copyOf(transfers);
    }

    private record Node(long userId, long amount) {
    }
}
