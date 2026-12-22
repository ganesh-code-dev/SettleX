package com.settlex.service;

import com.settlex.config.CacheConfig;
import com.settlex.dto.AnalyticsDtos;
import com.settlex.dto.SettlementDtos;
import com.settlex.entity.Expense;
import com.settlex.entity.ExpenseCategory;
import com.settlex.entity.ExpensePayer;
import com.settlex.entity.ExpenseSplit;
import com.settlex.entity.ExpenseStatus;
import com.settlex.entity.Group;
import com.settlex.entity.Settlement;
import com.settlex.entity.User;
import com.settlex.exception.ResourceNotFoundException;
import com.settlex.mapper.SettlementMapper;
import com.settlex.repository.ExpensePayerRepository;
import com.settlex.repository.ExpenseRepository;
import com.settlex.repository.ExpenseSplitRepository;
import com.settlex.repository.GroupMemberRepository;
import com.settlex.repository.GroupRepository;
import com.settlex.repository.SettlementRepository;
import com.settlex.repository.UserRepository;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Group analytics computed from active expenses in the database.
 * Nothing is hardcoded: every number comes from the current ledger.
 * Callers must check membership first ({@code GroupAccessService.requireMember}).
 */
@Service
public class AnalyticsService {

    private static final int MONTHS_OF_TREND = 12;

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final ExpenseRepository expenseRepository;
    private final ExpensePayerRepository expensePayerRepository;
    private final ExpenseSplitRepository expenseSplitRepository;
    private final SettlementRepository settlementRepository;
    private final UserRepository userRepository;

    public AnalyticsService(GroupRepository groupRepository,
                            GroupMemberRepository groupMemberRepository,
                            ExpenseRepository expenseRepository,
                            ExpensePayerRepository expensePayerRepository,
                            ExpenseSplitRepository expenseSplitRepository,
                            SettlementRepository settlementRepository,
                            UserRepository userRepository) {
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.expenseRepository = expenseRepository;
        this.expensePayerRepository = expensePayerRepository;
        this.expenseSplitRepository = expenseSplitRepository;
        this.settlementRepository = settlementRepository;
        this.userRepository = userRepository;
    }

    @Cacheable(cacheNames = CacheConfig.GROUP_ANALYTICS, key = "#groupId")
    @Transactional(readOnly = true)
    public AnalyticsDtos.GroupAnalyticsResponse getGroupAnalytics(Long groupId) {
        Group group = groupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));

        List<Long> memberIds = groupMemberRepository.findUserIdsByGroupId(groupId);
        List<Expense> expenses = expenseRepository
                .findByGroupIdAndStatusOrderByExpenseDateDescIdDesc(groupId, ExpenseStatus.ACTIVE);
        List<Long> expenseIds = expenses.stream().map(Expense::getId).toList();
        List<ExpensePayer> payers = expenseIds.isEmpty() ? List.of() : expensePayerRepository.findByExpenseIdIn(expenseIds);
        List<ExpenseSplit> splits = expenseIds.isEmpty() ? List.of() : expenseSplitRepository.findByExpenseIdIn(expenseIds);

        long totalExpense = 0L;
        long largestExpense = 0L;
        Map<ExpenseCategory, long[]> categoryTotals = new EnumMap<>(ExpenseCategory.class);
        TreeMap<YearMonth, Long> monthlyTotals = new TreeMap<>();

        for (Expense expense : expenses) {
            long amount = expense.getAmountMinor();
            totalExpense = Math.addExact(totalExpense, amount);
            largestExpense = Math.max(largestExpense, amount);

            long[] categoryAggregate = categoryTotals.computeIfAbsent(expense.getCategory(), key -> new long[2]);
            categoryAggregate[0] = Math.addExact(categoryAggregate[0], amount);
            categoryAggregate[1]++;

            monthlyTotals.merge(YearMonth.from(expense.getExpenseDate()), amount, Math::addExact);
        }

        List<AnalyticsDtos.CategoryItem> categoryBreakdown = new ArrayList<>();
        for (Map.Entry<ExpenseCategory, long[]> entry : categoryTotals.entrySet()) {
            long amount = entry.getValue()[0];
            int shareBps = totalExpense == 0L ? 0 : (int) ((amount * 10_000L) / totalExpense);
            categoryBreakdown.add(new AnalyticsDtos.CategoryItem(
                    entry.getKey().name(), amount, entry.getValue()[1], shareBps));
        }
        categoryBreakdown.sort((a, b) -> {
            int byAmount = Long.compare(b.amountMinor(), a.amountMinor());
            return byAmount != 0 ? byAmount : a.category().compareTo(b.category());
        });

        List<AnalyticsDtos.MonthItem> monthlySpending = buildMonthlyTrend(monthlyTotals, MONTHS_OF_TREND);

        Map<Long, Long> paidByUser = new HashMap<>();
        for (ExpensePayer payer : payers) {
            paidByUser.merge(payer.getUserId(), payer.getAmountMinor(), Math::addExact);
        }
        Map<Long, Long> owedByUser = new HashMap<>();
        for (ExpenseSplit split : splits) {
            owedByUser.merge(split.getUserId(), split.getShareMinor(), Math::addExact);
        }

        Set<Long> allUserIds = new LinkedHashSet<>(memberIds);
        allUserIds.addAll(paidByUser.keySet());
        allUserIds.addAll(owedByUser.keySet());
        Map<Long, User> users = new HashMap<>();
        userRepository.findAllById(allUserIds).forEach(user -> users.put(user.getId(), user));

        TreeMap<Long, Long> sortedIds = new TreeMap<>();
        for (Long userId : allUserIds) {
            sortedIds.put(userId, 1L);
        }
        List<AnalyticsDtos.MemberSpendItem> memberSpending = new ArrayList<>();
        for (Long userId : sortedIds.keySet()) {
            long paid = paidByUser.getOrDefault(userId, 0L);
            long share = owedByUser.getOrDefault(userId, 0L);
            User user = users.get(userId);
            memberSpending.add(new AnalyticsDtos.MemberSpendItem(
                    userId,
                    user != null ? user.getName() : "Unknown user",
                    paid,
                    share,
                    Math.subtractExact(paid, share)));
        }

        List<SettlementDtos.SettlementSummaryResponse> settlements = settlementRepository
                .findByGroupIdOrderByCreatedAtDescIdDesc(groupId)
                .stream()
                .map(SettlementMapper::toSummary)
                .toList();

        long averageExpense = expenses.isEmpty() ? 0L : totalExpense / expenses.size();

        return new AnalyticsDtos.GroupAnalyticsResponse(
                groupId,
                group.getName(),
                group.getCurrency(),
                totalExpense,
                expenses.size(),
                memberIds.size(),
                averageExpense,
                largestExpense,
                categoryBreakdown,
                monthlySpending,
                memberSpending,
                settlements);
    }

    /**
     * Builds a continuous month series (including zero months) from
     * max(earliest expense month, current month - (months - 1)) up to the current month.
     */
    static List<AnalyticsDtos.MonthItem> buildMonthlyTrend(NavigableMap<YearMonth, Long> totals, int months) {
        YearMonth currentMonth = YearMonth.now();
        YearMonth earliestAllowed = currentMonth.minusMonths(months - 1L);
        YearMonth start = earliestAllowed;
        if (!totals.isEmpty() && totals.firstKey().isAfter(earliestAllowed)) {
            start = totals.firstKey();
        }
        List<AnalyticsDtos.MonthItem> items = new ArrayList<>();
        for (YearMonth month = start; !month.isAfter(currentMonth); month = month.plusMonths(1)) {
            items.add(new AnalyticsDtos.MonthItem(month.toString(), totals.getOrDefault(month, 0L)));
        }
        return items;
    }
}
