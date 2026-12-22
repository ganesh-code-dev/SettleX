package com.settlex.algorithm;

import com.settlex.entity.SettlementAlgorithm;

import java.util.List;

/**
 * Result of a settlement computation.
 *
 * @param algorithm        algorithm that produced the transfers (never a guess - it is the one actually used)
 * @param transfers        suggested transfers in a deterministic order
 * @param totalAmountMinor sum of all transfer amounts
 */
public record SettlementPlan(SettlementAlgorithm algorithm, List<SettlementTransferSuggestion> transfers, long totalAmountMinor) {
}
