package com.settlex.service;

import com.settlex.algorithm.BalanceCalculator;
import com.settlex.config.CacheConfig;
import com.settlex.dto.BalanceDtos;
import com.settlex.entity.ExpensePayer;
import com.settlex.entity.ExpenseSplit;
import com.settlex.entity.ExpenseStatus;
import com.settlex.entity.Group;
import com.settlex.entity.User;
import com.settlex.exception.ResourceNotFoundException;
import com.settlex.repository.ExpensePayerRepository;
import com.settlex.repository.ExpenseRepository;
import com.settlex.repository.ExpenseSplitRepository;
import com.settlex.repository.GroupMemberRepository;
import com.settlex.repository.GroupRepository;
import com.settlex.repository.UserRepository;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Computes group balances from active expenses.
 *
 * <p>Two entry points:</p>
 * <ul>
 *   <li>{@link #getGroupBalances(Long)} - cached read model for display. Callers must
 *       check membership first.</li>
 *   <li>{@link #computeFreshBalances(Long)} - always reads PostgreSQL. Used when money
 *       rules depend on the result (settlement preview and confirmation, member removal),
 *       so cached data is never the source of truth for financial decisions.</li>
 * </ul>
 */
@Service
public class BalanceService {

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final ExpenseRepository expenseRepository;
    private final ExpensePayerRepository expensePayerRepository;
    private final ExpenseSplitRepository expenseSplitRepository;
    private final UserRepository userRepository;

    public BalanceService(GroupRepository groupRepository,
                          GroupMemberRepository groupMemberRepository,
                          ExpenseRepository expenseRepository,
                          ExpensePayerRepository expensePayerRepository,
                          ExpenseSplitRepository expenseSplitRepository,
                          UserRepository userRepository) {
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.expenseRepository = expenseRepository;
        this.expensePayerRepository = expensePayerRepository;
        this.expenseSplitRepository = expenseSplitRepository;
        this.userRepository = userRepository;
    }

    /**
     * Cached balance view. The caller is responsible for authorization
     * ({@code GroupAccessService.requireMember(groupId, actorId)}).
     */
    @Cacheable(cacheNames = CacheConfig.GROUP_BALANCES, key = "#groupId")
    @Transactional(readOnly = true)
    public BalanceDtos.GroupBalancesResponse getGroupBalances(Long groupId) {
        return compute(groupId);
    }

    /** Uncached, transaction-consistent computation directly from the database. */
    @Transactional(readOnly = true)
    public BalanceDtos.GroupBalancesResponse computeFreshBalances(Long groupId) {
        return compute(groupId);
    }

    private BalanceDtos.GroupBalancesResponse compute(Long groupId) {
        Group group = groupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));

        List<Long> memberIds = groupMemberRepository.findUserIdsByGroupId(groupId);
        List<Long> expenseIds = expenseRepository.findIdsByGroupIdAndStatus(groupId, ExpenseStatus.ACTIVE);

        Map<Long, Long> paidByUser = new HashMap<>();
        Map<Long, Long> owedByUser = new HashMap<>();
        if (!expenseIds.isEmpty()) {
            for (ExpensePayer payer : expensePayerRepository.findByExpenseIdIn(expenseIds)) {
                paidByUser.merge(payer.getUserId(), payer.getAmountMinor(), Math::addExact);
            }
            for (ExpenseSplit split : expenseSplitRepository.findByExpenseIdIn(expenseIds)) {
                owedByUser.merge(split.getUserId(), split.getShareMinor(), Math::addExact);
            }
        }

        // Include every user that appears in the ledger so the zero-sum invariant is preserved.
        Set<Long> allUserIds = new LinkedHashSet<>(memberIds);
        allUserIds.addAll(paidByUser.keySet());
        allUserIds.addAll(owedByUser.keySet());

        TreeMap<Long, Long> netBalances = BalanceCalculator.netBalances(paidByUser, owedByUser, allUserIds);
        Map<Long, User> users = new HashMap<>();
        userRepository.findAllById(allUserIds).forEach(user -> users.put(user.getId(), user));

        long totalExpenseMinor = expenseRepository.sumAmountByGroupAndStatus(groupId, ExpenseStatus.ACTIVE);
        long expenseCount = expenseRepository.countByGroupIdAndStatus(groupId, ExpenseStatus.ACTIVE);

        long totalOutstandingMinor = 0L;
        List<BalanceDtos.MemberBalance> balances = new ArrayList<>();
        for (Map.Entry<Long, Long> entry : netBalances.entrySet()) {
            long userId = entry.getKey();
            long net = entry.getValue();
            User user = users.get(userId);
            String status = net > 0 ? "IS_OWED" : (net < 0 ? "OWES" : "SETTLED");
            if (net > 0) {
                totalOutstandingMinor = Math.addExact(totalOutstandingMinor, net);
            }
            balances.add(new BalanceDtos.MemberBalance(
                    userId,
                    user != null ? user.getName() : "Unknown user",
                    user != null ? user.getEmail() : "",
                    paidByUser.getOrDefault(userId, 0L),
                    owedByUser.getOrDefault(userId, 0L),
                    net,
                    status));
        }

        return new BalanceDtos.GroupBalancesResponse(
                groupId, group.getCurrency(), totalExpenseMinor, expenseCount, totalOutstandingMinor, balances);
    }
}
