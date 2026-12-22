package com.settlex.mapper;

import com.settlex.dto.ExpenseDtos;
import com.settlex.entity.Expense;
import com.settlex.entity.ExpensePayer;
import com.settlex.entity.ExpenseSplit;
import com.settlex.entity.User;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Maps expense entities and their payer/split rows to API DTOs and audit snapshots. */
public final class ExpenseMapper {

    private ExpenseMapper() {
    }

    public static ExpenseDtos.ExpenseResponse toResponse(Expense expense,
                                                         String groupName,
                                                         List<ExpensePayer> payers,
                                                         List<ExpenseSplit> splits,
                                                         Map<Long, User> users) {
        return new ExpenseDtos.ExpenseResponse(
                expense.getId(),
                expense.getGroupId(),
                groupName,
                expense.getDescription(),
                expense.getAmountMinor(),
                expense.getCurrency(),
                expense.getCategory(),
                expense.getExpenseDate(),
                expense.getSplitType(),
                expense.getStatus(),
                expense.getRevision(),
                expense.getCreatedBy(),
                nameOf(users, expense.getCreatedBy()),
                expense.getCreatedAt(),
                expense.getUpdatedAt(),
                expense.getReversedAt(),
                expense.getReversedBy(),
                expense.getReversalReason(),
                toPayerViews(payers, users),
                toSplitViews(splits, users));
    }

    public static List<ExpenseDtos.PayerView> toPayerViews(List<ExpensePayer> payers, Map<Long, User> users) {
        List<ExpenseDtos.PayerView> views = new ArrayList<>();
        for (ExpensePayer payer : payers) {
            views.add(new ExpenseDtos.PayerView(payer.getUserId(), nameOf(users, payer.getUserId()), payer.getAmountMinor()));
        }
        return views;
    }

    public static List<ExpenseDtos.SplitView> toSplitViews(List<ExpenseSplit> splits, Map<Long, User> users) {
        List<ExpenseDtos.SplitView> views = new ArrayList<>();
        for (ExpenseSplit split : splits) {
            views.add(new ExpenseDtos.SplitView(split.getUserId(), nameOf(users, split.getUserId()),
                    split.getShareMinor(), split.getPercentageBp(), split.getSharesUnits()));
        }
        return views;
    }

    /** Immutable JSON-friendly snapshot used in audit logs for corrections and reversals. */
    public static Map<String, Object> snapshot(Expense expense, List<ExpensePayer> payers, List<ExpenseSplit> splits) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("description", expense.getDescription());
        snapshot.put("amountMinor", expense.getAmountMinor());
        snapshot.put("currency", expense.getCurrency());
        snapshot.put("category", expense.getCategory().name());
        snapshot.put("expenseDate", expense.getExpenseDate().toString());
        snapshot.put("splitType", expense.getSplitType().name());
        snapshot.put("status", expense.getStatus().name());
        snapshot.put("revision", expense.getRevision());

        List<Map<String, Object>> payerList = new ArrayList<>();
        for (ExpensePayer payer : payers) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", payer.getUserId());
            item.put("amountMinor", payer.getAmountMinor());
            payerList.add(item);
        }
        snapshot.put("payers", payerList);

        List<Map<String, Object>> splitList = new ArrayList<>();
        for (ExpenseSplit split : splits) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", split.getUserId());
            item.put("shareMinor", split.getShareMinor());
            item.put("percentageBp", split.getPercentageBp());
            item.put("sharesUnits", split.getSharesUnits());
            splitList.add(item);
        }
        snapshot.put("splits", splitList);
        return snapshot;
    }

    private static String nameOf(Map<Long, User> users, Long userId) {
        User user = userId == null ? null : users.get(userId);
        return user != null ? user.getName() : "Unknown user";
    }
}
