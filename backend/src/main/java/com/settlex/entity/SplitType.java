package com.settlex.entity;

/** Supported ways to divide one expense between participants. */
public enum SplitType {
    /** Every participant owes the same amount; leftover paise go to the lowest user ids. */
    EQUAL,
    /** Every participant owes an explicitly given amount in minor units. */
    EXACT,
    /** Every participant owes a percentage given in basis points (10000 = 100%). */
    PERCENTAGE,
    /** Every participant owes a share proportional to integer units (custom/unequal split). */
    SHARES
}
