package com.settlex.entity;

/** Platform-level role of a user. */
public enum Role {
    /** Regular user. Can join groups and record expenses. */
    USER,
    /** User who administers at least one group. Granted when the user creates a group. */
    GROUP_ADMIN
}
