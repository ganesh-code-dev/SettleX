package com.settlex.validation;

import com.settlex.entity.ExpenseCategory;
import com.settlex.entity.SplitType;

import java.time.LocalDate;
import java.util.List;

/**
 * Result of {@link ExpenseValidator}: fully validated expense data with computed
 * integer shares. Payers and splits are sorted by user id.
 */
public record ValidatedExpense(
        String description,
        long amountMinor,
        ExpenseCategory category,
        LocalDate expenseDate,
        SplitType splitType,
        List<ValidatedPayer> payers,
        List<ValidatedSplit> splits) {

    public record ValidatedPayer(long userId, long amountMinor) {
    }

    public record ValidatedSplit(long userId, long shareMinor, Integer percentageBp, Integer sharesUnits) {
    }
}
