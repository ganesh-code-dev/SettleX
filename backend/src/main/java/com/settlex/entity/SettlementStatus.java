package com.settlex.entity;

/**
 * State of a settlement plan.
 * PENDING -> CONFIRMED (payments recorded by a group member) or CANCELLED
 * (superseded by a new preview or invalidated by an expense change).
 */
public enum SettlementStatus {
    PENDING,
    CONFIRMED,
    CANCELLED
}
