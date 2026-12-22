package com.settlex.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Analytics and dashboard payloads. Every value is computed from the database. */
public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    /** Category total. shareBps is the share of the group total in basis points (10000 = 100%). */
    public record CategoryItem(
            String category,
            long amountMinor,
            long expenseCount,
            int shareBps) {
    }

    /** Month total, month formatted as yyyy-MM. */
    public record MonthItem(
            String month,
            long amountMinor) {
    }

    public record MemberSpendItem(
            Long userId,
            String name,
            long paidMinor,
            long shareMinor,
            long netBalanceMinor) {
    }

    public record GroupAnalyticsResponse(
            Long groupId,
            String groupName,
            String currency,
            long totalExpenseMinor,
            long activeExpenseCount,
            int memberCount,
            long averageExpenseMinor,
            long largestExpenseMinor,
            List<CategoryItem> categoryBreakdown,
            List<MonthItem> monthlySpending,
            List<MemberSpendItem> memberSpending,
            List<SettlementDtos.SettlementSummaryResponse> settlements) {
    }

    /** A group the user belongs to, with the user's live balance in that group. */
    public record GroupCard(
            Long id,
            String name,
            String currency,
            int memberCount,
            long totalExpenseMinor,
            long myNetBalanceMinor,
            Long pendingSettlementId,
            Instant lastActivityAt) {
    }

    public record RecentExpenseItem(
            Long id,
            Long groupId,
            String groupName,
            String description,
            long amountMinor,
            String currency,
            String category,
            LocalDate expenseDate,
            List<String> paidByNames,
            long myShareMinor,
            boolean paidByMe) {
    }

    public record PendingSettlementItem(
            Long id,
            Long groupId,
            String groupName,
            String currency,
            int transferCount,
            long totalAmountMinor,
            Instant createdAt) {
    }

    /** Totals for one currency. Amounts of different currencies are never added together. */
    public record CurrencyOverview(
            String currency,
            int groupCount,
            long totalExpenseMinor,
            long youOweMinor,
            long youAreOwedMinor,
            long netBalanceMinor) {
    }

    public record DashboardResponse(
            String defaultCurrency,
            CurrencyOverview overview,
            List<CurrencyOverview> otherCurrencies,
            List<GroupCard> groups,
            List<RecentExpenseItem> recentExpenses,
            List<CategoryItem> categoryBreakdown,
            List<MonthItem> monthlySpending,
            List<PendingSettlementItem> pendingSettlements) {
    }
}
