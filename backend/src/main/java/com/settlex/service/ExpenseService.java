package com.settlex.service;

import com.settlex.audit.AuditService;
import com.settlex.dto.ExpenseDtos;
import com.settlex.dto.PageResponse;
import com.settlex.entity.Expense;
import com.settlex.entity.ExpenseCategory;
import com.settlex.entity.ExpensePayer;
import com.settlex.entity.ExpenseSplit;
import com.settlex.entity.ExpenseStatus;
import com.settlex.entity.Group;
import com.settlex.entity.GroupMember;
import com.settlex.entity.GroupMemberRole;
import com.settlex.entity.User;
import com.settlex.exception.BusinessRuleException;
import com.settlex.exception.ConflictException;
import com.settlex.exception.ForbiddenOperationException;
import com.settlex.exception.ResourceNotFoundException;
import com.settlex.mapper.ExpenseMapper;
import com.settlex.repository.ExpensePayerRepository;
import com.settlex.repository.ExpenseRepository;
import com.settlex.repository.ExpenseSplitRepository;
import com.settlex.repository.GroupMemberRepository;
import com.settlex.repository.GroupRepository;
import com.settlex.repository.UserRepository;
import com.settlex.validation.ExpenseValidator;
import com.settlex.validation.ValidatedExpense;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Expense use cases: create, read, correct and reverse.
 *
 * <p>Integrity rules:</p>
 * <ul>
 *   <li>Every create/update request passes {@link ExpenseValidator} before anything is stored.</li>
 *   <li>Updates are "controlled corrections": they need a reason, bump the revision, keep a full
 *       before/after snapshot in audit_logs and use the {@code @Version} column for optimistic locking.</li>
 *   <li>Reversal never deletes rows; the expense becomes REVERSED and is excluded from balances.</li>
 *   <li>Any change invalidates PENDING settlement suggestions and evicts cached read models.</li>
 * </ul>
 */
@Service
public class ExpenseService {

    private final ExpenseRepository expenseRepository;
    private final ExpensePayerRepository expensePayerRepository;
    private final ExpenseSplitRepository expenseSplitRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final ExpenseValidator expenseValidator;
    private final GroupAccessService groupAccessService;
    private final SettlementService settlementService;
    private final AuditService auditService;
    private final CacheInvalidationService cacheInvalidationService;

    public ExpenseService(ExpenseRepository expenseRepository,
                          ExpensePayerRepository expensePayerRepository,
                          ExpenseSplitRepository expenseSplitRepository,
                          GroupRepository groupRepository,
                          GroupMemberRepository groupMemberRepository,
                          UserRepository userRepository,
                          ExpenseValidator expenseValidator,
                          GroupAccessService groupAccessService,
                          SettlementService settlementService,
                          AuditService auditService,
                          CacheInvalidationService cacheInvalidationService) {
        this.expenseRepository = expenseRepository;
        this.expensePayerRepository = expensePayerRepository;
        this.expenseSplitRepository = expenseSplitRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.expenseValidator = expenseValidator;
        this.groupAccessService = groupAccessService;
        this.settlementService = settlementService;
        this.auditService = auditService;
        this.cacheInvalidationService = cacheInvalidationService;
    }

    @Transactional
    public ExpenseDtos.ExpenseResponse createExpense(Long groupId, Long actorId, ExpenseDtos.CreateExpenseRequest request) {
        GroupContext context = requireMembership(groupId, actorId);
        ValidatedExpense validated = expenseValidator.validate(request, context.group().getCurrency(), context.memberIds());

        Expense expense = new Expense();
        expense.setGroupId(groupId);
        expense.setDescription(validated.description());
        expense.setAmountMinor(validated.amountMinor());
        expense.setCurrency(context.group().getCurrency());
        expense.setCategory(validated.category());
        expense.setExpenseDate(validated.expenseDate());
        expense.setSplitType(validated.splitType());
        expense.setStatus(ExpenseStatus.ACTIVE);
        expense.setRevision(1);
        expense.setCreatedBy(actorId);
        expenseRepository.saveAndFlush(expense);

        List<ExpensePayer> payers = savePayers(expense.getId(), validated.payers());
        List<ExpenseSplit> splits = saveSplits(expense.getId(), validated.splits());

        auditService.log(groupId, "EXPENSE", expense.getId(), "EXPENSE_CREATED", actorId,
                ExpenseMapper.snapshot(expense, payers, splits));

        settlementService.invalidatePendingSettlements(groupId, actorId, "Expense #" + expense.getId() + " was added");
        cacheInvalidationService.evictGroupAfterCommit(groupId);

        return ExpenseMapper.toResponse(expense, context.group().getName(), payers, splits,
                loadUsers(payers, splits, expense));
    }

    @Transactional(readOnly = true)
    public PageResponse<ExpenseDtos.ExpenseResponse> listExpenses(Long groupId, Long actorId,
                                                                  ExpenseStatus status, ExpenseCategory category,
                                                                  LocalDate from, LocalDate to, String query,
                                                                  Pageable pageable) {
        Group group = groupAccessService.requireGroup(groupId);
        groupAccessService.requireMember(groupId, actorId);

        Specification<Expense> specification = (root, criteriaQuery, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("groupId"), groupId));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (category != null) {
                predicates.add(cb.equal(root.get("category"), category));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("expenseDate"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("expenseDate"), to));
            }
            if (query != null && !query.isBlank()) {
                String pattern = "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.like(cb.lower(root.get("description")), pattern));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<Expense> page = expenseRepository.findAll(specification, pageable);
        List<Expense> content = page.getContent();
        if (content.isEmpty()) {
            return new PageResponse<>(List.of(), page.getNumber(), page.getSize(),
                    page.getTotalElements(), page.getTotalPages(), page.isLast());
        }

        List<Long> expenseIds = content.stream().map(Expense::getId).toList();
        Map<Long, List<ExpensePayer>> payersByExpense = new HashMap<>();
        for (ExpensePayer payer : expensePayerRepository.findByExpenseIdIn(expenseIds)) {
            payersByExpense.computeIfAbsent(payer.getExpenseId(), key -> new ArrayList<>()).add(payer);
        }
        Map<Long, List<ExpenseSplit>> splitsByExpense = new HashMap<>();
        for (ExpenseSplit split : expenseSplitRepository.findByExpenseIdIn(expenseIds)) {
            splitsByExpense.computeIfAbsent(split.getExpenseId(), key -> new ArrayList<>()).add(split);
        }
        Map<Long, User> users = loadUsersForExpenses(content, payersByExpense.values(), splitsByExpense.values());

        List<ExpenseDtos.ExpenseResponse> responses = new ArrayList<>();
        for (Expense expense : content) {
            responses.add(ExpenseMapper.toResponse(
                    expense,
                    group.getName(),
                    payersByExpense.getOrDefault(expense.getId(), List.of()),
                    splitsByExpense.getOrDefault(expense.getId(), List.of()),
                    users));
        }
        return new PageResponse<>(responses, page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages(), page.isLast());
    }

    @Transactional(readOnly = true)
    public ExpenseDtos.ExpenseResponse getExpense(Long expenseId, Long actorId) {
        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() -> new ResourceNotFoundException("Expense not found"));
        Group group = groupAccessService.requireGroup(expense.getGroupId());
        groupAccessService.requireMember(expense.getGroupId(), actorId);

        List<ExpensePayer> payers = expensePayerRepository.findByExpenseId(expenseId);
        List<ExpenseSplit> splits = expenseSplitRepository.findByExpenseId(expenseId);
        return ExpenseMapper.toResponse(expense, group.getName(), payers, splits, loadUsers(payers, splits, expense));
    }

    /**
     * Controlled correction of an ACTIVE expense. Only the expense creator or a group admin
     * may correct it, and a reason is mandatory. The previous state is kept in the audit log.
     */
    @Transactional
    public ExpenseDtos.ExpenseResponse updateExpense(Long expenseId, Long actorId, ExpenseDtos.UpdateExpenseRequest request) {
        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() -> new ResourceNotFoundException("Expense not found"));
        GroupContext context = requireMembership(expense.getGroupId(), actorId);
        authorizeMutation(context.membership(), expense, actorId);

        if (expense.getStatus() != ExpenseStatus.ACTIVE) {
            throw new BusinessRuleException("Reversed expenses cannot be corrected");
        }

        ValidatedExpense validated = expenseValidator.validate(request, context.group().getCurrency(), context.memberIds());

        List<ExpensePayer> oldPayers = expensePayerRepository.findByExpenseId(expenseId);
        List<ExpenseSplit> oldSplits = expenseSplitRepository.findByExpenseId(expenseId);
        Map<String, Object> before = ExpenseMapper.snapshot(expense, oldPayers, oldSplits);

        expense.setDescription(validated.description());
        expense.setAmountMinor(validated.amountMinor());
        expense.setCategory(validated.category());
        expense.setExpenseDate(validated.expenseDate());
        expense.setSplitType(validated.splitType());
        expense.setRevision(expense.getRevision() + 1);
        // Flush now: if another request changed this row since it was read, @Version fails here (409).
        expenseRepository.saveAndFlush(expense);

        expensePayerRepository.deleteByExpenseId(expenseId);
        expenseSplitRepository.deleteByExpenseId(expenseId);
        List<ExpensePayer> newPayers = savePayers(expenseId, validated.payers());
        List<ExpenseSplit> newSplits = saveSplits(expenseId, validated.splits());

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("correctionReason", request.correctionReason().trim());
        details.put("revision", expense.getRevision());
        details.put("before", before);
        details.put("after", ExpenseMapper.snapshot(expense, newPayers, newSplits));
        auditService.log(expense.getGroupId(), "EXPENSE", expenseId, "EXPENSE_CORRECTED", actorId, details);

        settlementService.invalidatePendingSettlements(expense.getGroupId(), actorId,
                "Expense #" + expenseId + " was corrected");
        cacheInvalidationService.evictGroupAfterCommit(expense.getGroupId());

        return ExpenseMapper.toResponse(expense, context.group().getName(), newPayers, newSplits,
                loadUsers(newPayers, newSplits, expense));
    }

    /**
     * Reverses an ACTIVE expense. The row is kept for history (status REVERSED) and excluded
     * from every balance and analytics calculation. Reversing twice is rejected with 409.
     */
    @Transactional
    public ExpenseDtos.ExpenseResponse reverseExpense(Long expenseId, Long actorId, ExpenseDtos.ReverseExpenseRequest request) {
        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() -> new ResourceNotFoundException("Expense not found"));
        GroupContext context = requireMembership(expense.getGroupId(), actorId);
        authorizeMutation(context.membership(), expense, actorId);

        if (expense.getStatus() == ExpenseStatus.REVERSED) {
            throw new ConflictException("This expense is already reversed");
        }

        List<ExpensePayer> payers = expensePayerRepository.findByExpenseId(expenseId);
        List<ExpenseSplit> splits = expenseSplitRepository.findByExpenseId(expenseId);

        expense.setStatus(ExpenseStatus.REVERSED);
        expense.setReversedAt(Instant.now());
        expense.setReversedBy(actorId);
        expense.setReversalReason(request.reason().trim());
        expense.setRevision(expense.getRevision() + 1);
        expenseRepository.saveAndFlush(expense);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", request.reason().trim());
        details.put("snapshot", ExpenseMapper.snapshot(expense, payers, splits));
        auditService.log(expense.getGroupId(), "EXPENSE", expenseId, "EXPENSE_REVERSED", actorId, details);

        settlementService.invalidatePendingSettlements(expense.getGroupId(), actorId,
                "Expense #" + expenseId + " was reversed");
        cacheInvalidationService.evictGroupAfterCommit(expense.getGroupId());

        return ExpenseMapper.toResponse(expense, context.group().getName(), payers, splits,
                loadUsers(payers, splits, expense));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private GroupContext requireMembership(Long groupId, Long actorId) {
        Group group = groupAccessService.requireGroup(groupId);
        List<Long> memberIds = groupMemberRepository.findUserIdsByGroupId(groupId);
        GroupMember membership = groupMemberRepository.findByGroupIdAndUserId(groupId, actorId)
                .orElseThrow(() -> new ForbiddenOperationException("You are not a member of this group"));
        return new GroupContext(group, membership, new HashSet<>(memberIds));
    }

    private void authorizeMutation(GroupMember membership, Expense expense, Long actorId) {
        boolean isCreator = expense.getCreatedBy().equals(actorId);
        boolean isAdmin = membership.getMemberRole() == GroupMemberRole.ADMIN;
        if (!isCreator && !isAdmin) {
            throw new ForbiddenOperationException("Only the expense creator or a group admin can change this expense");
        }
    }

    private List<ExpensePayer> savePayers(Long expenseId, List<ValidatedExpense.ValidatedPayer> payers) {
        List<ExpensePayer> entities = new ArrayList<>();
        for (ValidatedExpense.ValidatedPayer payer : payers) {
            entities.add(new ExpensePayer(expenseId, payer.userId(), payer.amountMinor()));
        }
        return expensePayerRepository.saveAllAndFlush(entities);
    }

    private List<ExpenseSplit> saveSplits(Long expenseId, List<ValidatedExpense.ValidatedSplit> splits) {
        List<ExpenseSplit> entities = new ArrayList<>();
        for (ValidatedExpense.ValidatedSplit split : splits) {
            entities.add(new ExpenseSplit(expenseId, split.userId(), split.shareMinor(),
                    split.percentageBp(), split.sharesUnits()));
        }
        return expenseSplitRepository.saveAllAndFlush(entities);
    }

    private Map<Long, User> loadUsers(List<ExpensePayer> payers, List<ExpenseSplit> splits, Expense expense) {
        Set<Long> userIds = new HashSet<>();
        payers.forEach(payer -> userIds.add(payer.getUserId()));
        splits.forEach(split -> userIds.add(split.getUserId()));
        userIds.add(expense.getCreatedBy());
        if (expense.getReversedBy() != null) {
            userIds.add(expense.getReversedBy());
        }
        Map<Long, User> users = new HashMap<>();
        userRepository.findAllById(userIds).forEach(user -> users.put(user.getId(), user));
        return users;
    }

    private Map<Long, User> loadUsersForExpenses(List<Expense> expenses,
                                                 Collection<List<ExpensePayer>> payerLists,
                                                 Collection<List<ExpenseSplit>> splitLists) {
        Set<Long> userIds = new HashSet<>();
        for (Expense expense : expenses) {
            userIds.add(expense.getCreatedBy());
            if (expense.getReversedBy() != null) {
                userIds.add(expense.getReversedBy());
            }
        }
        for (List<ExpensePayer> payers : payerLists) {
            payers.forEach(payer -> userIds.add(payer.getUserId()));
        }
        for (List<ExpenseSplit> splits : splitLists) {
            splits.forEach(split -> userIds.add(split.getUserId()));
        }
        Map<Long, User> users = new HashMap<>();
        userRepository.findAllById(userIds).forEach(user -> users.put(user.getId(), user));
        return users;
    }

    private record GroupContext(Group group, GroupMember membership, Set<Long> memberIds) {
    }
}
