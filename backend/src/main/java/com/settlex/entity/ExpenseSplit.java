package com.settlex.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Amount that one user owes toward an expense (the "share").
 * percentage_bp and shares_units keep the original input for PERCENTAGE and SHARES splits.
 */
@Entity
@Table(name = "expense_splits")
public class ExpenseSplit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "expense_id", nullable = false)
    private Long expenseId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "share_minor", nullable = false)
    private long shareMinor;

    @Column(name = "percentage_bp")
    private Integer percentageBp;

    @Column(name = "shares_units")
    private Integer sharesUnits;

    public ExpenseSplit() {
    }

    public ExpenseSplit(Long expenseId, Long userId, long shareMinor, Integer percentageBp, Integer sharesUnits) {
        this.expenseId = expenseId;
        this.userId = userId;
        this.shareMinor = shareMinor;
        this.percentageBp = percentageBp;
        this.sharesUnits = sharesUnits;
    }

    public Long getId() {
        return id;
    }

    public Long getExpenseId() {
        return expenseId;
    }

    public void setExpenseId(Long expenseId) {
        this.expenseId = expenseId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public long getShareMinor() {
        return shareMinor;
    }

    public void setShareMinor(long shareMinor) {
        this.shareMinor = shareMinor;
    }

    public Integer getPercentageBp() {
        return percentageBp;
    }

    public void setPercentageBp(Integer percentageBp) {
        this.percentageBp = percentageBp;
    }

    public Integer getSharesUnits() {
        return sharesUnits;
    }

    public void setSharesUnits(Integer sharesUnits) {
        this.sharesUnits = sharesUnits;
    }
}
