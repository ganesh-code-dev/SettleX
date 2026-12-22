package com.settlex.entity;

/** Settlement algorithm recorded on a settlement plan. */
public enum SettlementAlgorithm {
    /** Priority-queue greedy matching, O(n log n). Not always the minimum number of transfers. */
    GREEDY,
    /** Exact minimum-transfer optimisation by subset DP, only for small groups. */
    EXACT
}
