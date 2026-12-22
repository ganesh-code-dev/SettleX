package com.settlex.service;

import com.settlex.algorithm.BalanceCalculator;
import com.settlex.config.CacheConfig;
import com.settlex.dto.AnalyticsDtos;
import com.settlex.entity.Expense;
import com.settlex.entity.ExpenseCategory;
import com.settlex.entity.ExpensePayer;
import com.settlex.entity.ExpenseSplit;
import com.settlex.entity.ExpenseStatus;
import com.settlex.entity.Group;
import com.settlex.entity.Settlement;
import com.settlex.entity.SettlementStatus;
import com.settlex.entity.User;
import com.settlex.exception.ResourceNotFoundException;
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

import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Dashboard read model for one user: totals per currency, group cards, recent expenses,
 * spending charts and pending settlement suggestions. Amounts of different currencies are
 * never added together.
 */
@Service
public class DashboardService {

    private static final int RECENT_EXPENSE_LIMIT = 8;
    private static final int DASHBOARD_MONTHS = 6;

    private final UserRepository userRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final ExpenseRepository expenseRepository;
    private final ExpensePayerRepository expensePayerRepository;
    private final ExpenseSplitRepository expenseSplitRepository;
    private final SettlementRepository settlementRepository;

    public DashboardService(UserRepository userRepository,
                            GroupRepository groupRepository,
                            GroupMemberRepository groupMemberRepository,
                            ExpenseRepository expenseRepository,
                            ExpensePayerRepository expensePayerRepository,
                            ExpenseSplitRepository expenseSplitRepository,
                            SettlementRepository settlementRepository) {
        this.userRepository = userRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.expenseRepository = expenseRepository;
        this.expensePayerRepository = expensePayerRepository;
        this.expenseSplitRepository = expenseSplitRepository;
        this.settlementRepository = settlementRepository;
    }

    @Cacheable(cacheNames = CacheConfig.DASHBOARD, key = "#userId")
    @Transactional(readOnly = true)
    public AnalyticsDtos.DashboardResponse getDashboard(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        String defaultCurrency = user.getCurrency();

        List<Group> groups = groupRepository.findAllForUser(userId);
        if (groups.isEmpty()) {
            return emptyDashboard(defaultCurrency);
        }
        List<Long> groupIds = groups.stream().map(Group::getId).toList();
        Map<Long, Group> groupById = new HashMap<>();
        groups.forEach(group -> groupById.put(group.getId(), group));

        List<Expense> activeExpenses = expenseRepository
                .findByGroupIdInAndStatusOrderByExpenseDateDescIdDesc(groupIds, ExpenseStatus.ACTIVE);
        List<Long> expenseIds = activeExpenses.stream().map(Expense::getId).toList();
        List<ExpensePayer> allPayers = expenseIds.isEmpty() ? List.of() : expensePayerRepository.findByExpenseIdIn(expenseIds);
        List<ExpenseSplit> allSplits = expenseIds.isEmpty() ? List.of() : expenseSplitRepository.findByExpenseIdIn(expenseIds);

        Map<Long, List<Expense>> expensesByGroup = new HashMap<>();
        for (Expense expense : activeExpenses) {
            expensesByGroup.computeIfAbsent(expense.getGroupId(), key -> new ArrayList<>()).add(expense);
        }
        Map<Long, List<ExpensePayer>> payersByExpense = new HashMap<>();
        for (ExpensePayer payer : allPayers) {
            payersByExpense.computeIfAbsent(payer.getExpenseId(), key -> new ArrayList<>()).add(payer);
        }
        Map<Long, List<ExpenseSplit>> splitsByExpense = new HashMap<>();
        for (ExpenseSplit split : allSplits) {
            splitsByExpense.computeIfAbsent(split.getExpenseId(), key -> new ArrayList<>()).add(split);
        }
        Map<Long, List<Long>> membersByGroup = new HashMap<>();
        for (Object[] row : groupMemberRepository.findGroupUserPairs(groupIds)) {
            membersByGroup.computeIfAbsent((Long) row[0], key -> new ArrayList<>()).add((Long) row[1]);
        }

        Map<String, CurrencyAccumulator> byCurrency = new TreeMap<>();
        List<AnalyticsDtos.GroupCard> groupCards = new ArrayList<>();
        List<AnalyticsDtos.PendingSettlementItem> pendingSettlements = new ArrayList<>();

        for (Group group : groups) {
            List<Expense> groupExpenses = expensesByGroup.getOrDefault(group.getId(), List.of());
            List<Long> memberIds = membersByGroup.getOrDefault(group.getId(), List.of());

            Map<Long, Long> paidByUser = new HashMap<>();
            Map<Long, Long> owedByUser = new HashMap<>();
            long totalExpense = 0L;
            Instant lastActivity = group.getUpdatedAt();
            for (Expense expense : groupExpenses) {
                totalExpense = Math.addExact(totalExpense, expense.getAmountMinor());
                if (expense.getCreatedAt().isAfter(lastActivity)) {
                    lastActivity = expense.getCreatedAt();
                }
                for (ExpensePayer payer : payersByExpense.getOrDefault(expense.getId(), List.of())) {
                    paidByUser.merge(payer.getUserId(), payer.getAmountMinor(), Math::addExact);
                }
                for (ExpenseSplit split : splitsByExpense.getOrDefault(expense.getId(), List.of())) {
                    owedByUser.merge(split.getUserId(), split.getShareMinor(), Math::addExact);
                }
            }
            Set<Long> ledgerUsers = new LinkedHashSet<>(memberIds);
            ledgerUsers.addAll(paidByUser.keySet());
            ledgerUsers.addAll(owedByUser.keySet());
            TreeMap<Long, Long> netBalances = BalanceCalculator.netBalances(paidByUser, owedByUser, ledgerUsers);
            long myNet = netBalances.getOrDefault(userId, 0L);

            List<Settlement> pending = settlementRepository
                    .findByGroupIdAndStatusOrderByCreatedAtDescIdDesc(group.getId(), SettlementStatus.PENDING);
            Settlement latestPending = pending.isEmpty() ? null : pending.get(0);
            if (latestPending != null) {
                pendingSettlements.add(new AnalyticsDtos.PendingSettlementItem(
                        latestPending.getId(),
                        group.getId(),
                        group.getName(),
                        group.getCurrency(),
                        latestPending.getTransferCount(),
                        latestPending.getTotalAmountMinor(),
                        latestPending.getCreatedAt()));
            }

            groupCards.add(new AnalyticsDtos.GroupCard(
                    group.getId(),
                    group.getName(),
                    group.getCurrency(),
                    memberIds.size(),
                    totalExpense,
                    myNet,
                    latestPending != null ? latestPending.getId() : null,
                    lastActivity));

            CurrencyAccumulator accumulator = byCurrency.computeIfAbsent(group.getCurrency(), CurrencyAccumulator::new);
            accumulator.addGroup(totalExpense, myNet);
        }

        groupCards.sort(Comparator.comparing(AnalyticsDtos.GroupCard::lastActivityAt).reversed()
                .thenComparing(AnalyticsDtos.GroupCard::id));
        pendingSettlements.sort(Comparator.comparing(AnalyticsDtos.PendingSettlementItem::createdAt).reversed());

        CurrencyAccumulator defaultAccumulator = byCurrency.getOrDefault(defaultCurrency, new CurrencyAccumulator(defaultCurrency));
        AnalyticsDtos.CurrencyOverview overview = defaultAccumulator.toOverview();
        List<AnalyticsDtos.CurrencyOverview> otherCurrencies = byCurrency.values().stream()
                .filter(accumulator -> !accumulator.currency.equals(defaultCurrency))
                .map(CurrencyAccumulator::toOverview)
                .toList();

        List<AnalyticsDtos.RecentExpenseItem> recentExpenses = buildRecentExpenses(
                activeExpenses, groupById, payersByExpense, splitsByExpense, userId);

        List<AnalyticsDtos.CategoryItem> categoryBreakdown = buildCategoryBreakdown(
                activeExpenses, groupById, splitsByExpense, userId, defaultCurrency);

        TreeMap<YearMonth, Long> monthlyTotals = new TreeMap<>();
        for (Expense expense : activeExpenses) {
            Group group = groupById.get(expense.getGroupId());
            if (group != null && group.getCurrency().equals(defaultCurrency)) {
                monthlyTotals.merge(YearMonth.from(expense.getExpenseDate()), expense.getAmountMinor(), Math::addExact);
            }
        }
        List<AnalyticsDtos.MonthItem> monthlySpending = AnalyticsService.buildMonthlyTrend(monthlyTotals, DASHBOARD_MONTHS);

        return new AnalyticsDtos.DashboardResponse(
                defaultCurrency,
                overview,
                otherCurrencies,
                groupCards,
                recentExpenses,
                categoryBreakdown,
                monthlySpending,
                pendingSettlements);
    }

    private List<AnalyticsDtos.RecentExpenseItem> buildRecentExpenses(List<Expense> activeExpenses,
                                                                      Map<Long, Group> groupById,
                                                                      Map<Long, List<ExpensePayer>> payersByExpense,
                                                                      Map<Long, List<ExpenseSplit>> splitsByExpense,
                                                                      Long userId) {
        List<Expense> recent = activeExpenses.stream().limit(RECENT_EXPENSE_LIMIT).toList();
        if (recent.isEmpty()) {
            return List.of();
        }
        Set<Long> payerIds = new LinkedHashSet<>();
        for (Expense expense : recent) {
            for (ExpensePayer payer : payersByExpense.getOrDefault(expense.getId(), List.of())) {
                payerIds.add(payer.getUserId());
            }
        }
        Map<Long, String> names = new HashMap<>();
        for (User payer : userRepository.findAllById(payerIds)) {
            names.put(payer.getId(), payer.getName());
        }

        List<AnalyticsDtos.RecentExpenseItem> items = new ArrayList<>();
        for (Expense expense : recent) {
            Group group = groupById.get(expense.getGroupId());
            List<ExpensePayer> payers = new ArrayList<>(payersByExpense.getOrDefault(expense.getId(), List.of()));
            payers.sort(Comparator.comparingLong(ExpensePayer::getUserId));
            List<String> paidByNames = new ArrayList<>();
            boolean paidByMe = false;
            for (ExpensePayer payer : payers) {
                paidByNames.add(names.getOrDefault(payer.getUserId(), "Unknown user"));
                if (payer.getUserId().equals(userId)) {
                    paidByMe = true;
                }
            }
            long myShare = 0L;
            for (ExpenseSplit split : splitsByExpense.getOrDefault(expense.getId(), List.of())) {
                if (split.getUserId().equals(userId)) {
                    myShare = Math.addExact(myShare, split.getShareMinor());
                }
            }
            items.add(new AnalyticsDtos.RecentExpenseItem(
                    expense.getId(),
                    expense.getGroupId(),
                    group != null ? group.getName() : "",
                    expense.getDescription(),
                    expense.getAmountMinor(),
                    expense.getCurrency(),
                    expense.getCategory().name(),
                    expense.getExpenseDate(),
                    paidByNames,
                    myShare,
                    paidByMe));
        }
        return items;
    }

    /** Your own share per category for groups in the default currency. */
    private List<AnalyticsDtos.CategoryItem> buildCategoryBreakdown(List<Expense> activeExpenses,
                                                                    Map<Long, Group> groupById,
                                                                    Map<Long, List<ExpenseSplit>> splitsByExpense,
                                                                    Long userId, String defaultCurrency) {
        Map<ExpenseCategory, long[]> myCategoryTotals = new EnumMap<>(ExpenseCategory.class);
        long totalMyShare = 0L;
        for (Expense expense : activeExpenses) {
            Group group = groupById.get(expense.getGroupId());
            if (group == null || !group.getCurrency().equals(defaultCurrency)) {
                continue;
            }
            long myShare = 0L;
            for (ExpenseSplit split : splitsByExpense.getOrDefault(expense.getId(), List.of())) {
                if (split.getUserId().equals(userId)) {
                    myShare = Math.addExact(myShare, split.getShareMinor());
                }
            }
            if (myShare == 0L) {
                continue;
            }
            long[] aggregate = myCategoryTotals.computeIfAbsent(expense.getCategory(), key -> new long[2]);
            aggregate[0] = Math.addExact(aggregate[0], myShare);
            aggregate[1]++;
            totalMyShare = Math.addExact(totalMyShare, myShare);
        }
        List<AnalyticsDtos.CategoryItem> items = new ArrayList<>();
        for (Map.Entry<ExpenseCategory, long[]> entry : myCategoryTotals.entrySet()) {
            long amount = entry.getValue()[0];
            int shareBps = totalMyShare == 0L ? 0 : (int) ((amount * 10_000L) / totalMyShare);
            items.add(new AnalyticsDtos.CategoryItem(entry.getKey().name(), amount, entry.getValue()[1], shareBps));
        }
        items.sort((a, b) -> {
            int byAmount = Long.compare(b.amountMinor(), a.amountMinor());
            return byAmount != 0 ? byAmount : a.category().compareTo(b.category());
        });
        return items;
    }

    private AnalyticsDtos.DashboardResponse emptyDashboard(String defaultCurrency) {
        return new AnalyticsDtos.DashboardResponse(
                defaultCurrency,
                new AnalyticsDtos.CurrencyOverview(defaultCurrency, 0, 0, 0, 0, 0),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private static final class CurrencyAccumulator {
        private final String currency;
        private int groupCount = 0;
        private long totalExpenses = 0L;
        private long youOwe = 0L;
        private long youAreOwed = 0L;
        private long netBalance = 0L;

        private CurrencyAccumulator(String currency) {
            this.currency = currency;
        }

        private void addGroup(long totalExpense, long myNet) {
            groupCount++;
            totalExpenses = Math.addExact(totalExpenses, totalExpense);
            if (myNet < 0) {
                youOwe = Math.addExact(youOwe, Math.negateExact(myNet));
            } else if (myNet > 0) {
                youAreOwed = Math.addExact(youAreOwed, myNet);
            }
            netBalance = Math.addExact(netBalance, myNet);
        }

        private AnalyticsDtos.CurrencyOverview toOverview() {
            return new AnalyticsDtos.CurrencyOverview(currency, groupCount, totalExpenses, youOwe, youAreOwed, netBalance);
        }
    }
}
