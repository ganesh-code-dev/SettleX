package com.settlex.algorithm;

import com.settlex.entity.SettlementAlgorithm;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Chooses and runs the settlement algorithm.
 *
 * <ul>
 *   <li>{@code GREEDY}: always {@link GreedySettlementAlgorithm}.</li>
 *   <li>{@code EXACT}: {@link ExactSettlementAlgorithm} when the number of non-zero
 *       balances is within the configured limit, otherwise greedy is used and the plan
 *       reports {@code GREEDY} truthfully.</li>
 *   <li>{@code AUTO}: exact when within the limit, otherwise greedy.</li>
 * </ul>
 */
@Component
public class SettlementOptimizer {

    private final int exactMaxMembers;

    public SettlementOptimizer(@Value("${settlex.settlement.exact-max-members:16}") int exactMaxMembers) {
        // The subset DP needs 2^n memory, so the configured limit is clamped to the hard cap.
        this.exactMaxMembers = Math.max(1, Math.min(exactMaxMembers, ExactSettlementAlgorithm.MAX_MEMBERS));
    }

    public SettlementPlan plan(Map<Long, Long> netBalances, SettlementAlgorithm preference) {
        Map<Long, Long> normalized = SettlementValidator.validateAndNormalize(netBalances);
        long nonZero = normalized.size();

        SettlementAlgorithm chosen;
        List<SettlementTransferSuggestion> transfers;
        if (preference == SettlementAlgorithm.GREEDY) {
            chosen = SettlementAlgorithm.GREEDY;
            transfers = GreedySettlementAlgorithm.settle(normalized);
        } else if (nonZero > 0 && nonZero <= exactMaxMembers) {
            chosen = SettlementAlgorithm.EXACT;
            transfers = ExactSettlementAlgorithm.settle(normalized);
        } else {
            // EXACT requested above the limit, or AUTO above the limit: fall back to greedy.
            chosen = SettlementAlgorithm.GREEDY;
            transfers = GreedySettlementAlgorithm.settle(normalized);
        }

        long total = 0L;
        for (SettlementTransferSuggestion transfer : transfers) {
            total = Math.addExact(total, transfer.amountMinor());
        }
        return new SettlementPlan(chosen, transfers, total);
    }

    public int exactMaxMembers() {
        return exactMaxMembers;
    }
}
