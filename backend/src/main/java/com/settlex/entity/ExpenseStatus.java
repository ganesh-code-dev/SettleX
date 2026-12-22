package com.settlex.entity;

/** Lifecycle of an expense. Reversed expenses are kept for history but excluded from balances. */
public enum ExpenseStatus {
    ACTIVE,
    REVERSED
}
