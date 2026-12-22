package com.settlex.service;

import com.settlex.algorithm.SettlementOptimizer;
import com.settlex.algorithm.SettlementPlan;
import com.settlex.algorithm.SettlementTransferSuggestion;
import com.settlex.audit.AuditService;
import com.settlex.dto.BalanceDtos;
import com.settlex.dto.SettlementDtos;
import com.settlex.entity.Group;
import com.settlex.entity.PaymentRecord;
import com.settlex.entity.Settlement;
import com.settlex.entity.SettlementAlgorithm;
import com.settlex.entity.SettlementStatus;
import com.settlex.entity.SettlementTransfer;
import com.settlex.entity.TransferStatus;
import com.settlex.entity.User;
import com.settlex.exception.BusinessRuleException;
import com.settlex.exception.ConflictException;
import com.settlex.exception.ResourceNotFoundException;
import com.settlex.mapper.SettlementMapper;
import com.settlex.repository.GroupRepository;
import com.settlex.repository.PaymentRecordRepository;
import com.settlex.repository.SettlementRepository;
import com.settlex.repository.SettlementTransferRepository;
import com.settlex.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Settlement use cases: preview, history and confirmation.
 *
 * <h2>Three separate concepts</h2>
 * <ol>
 *   <li><b>Suggestion</b>: a PENDING settlement plan with suggested transfers. No money moved.</li>
 *   <li><b>User-confirmed payment record</b>: created when a group member confirms a plan.
 *       It records what a member says was paid outside SettleX (externallyVerified = false).</li>
 *   <li><b>External payment processing</b>: NOT implemented. SettleX never moves money and never
 *       marks a payment as externally verified.</li>
 * </ol>
 *
 * <p>Every pending plan is invalidated when an expense in the group changes and when a new
 * preview is created, so a confirmed plan always matches the current ledger.</p>
 */
@Service
public class SettlementService {

    private final SettlementRepository settlementRepository;
    private final SettlementTransferRepository transferRepository;
    private final PaymentRecordRepository paymentRecordRepository;
    private final GroupRepository groupRepository;
    private final GroupAccessService groupAccessService;
    private final BalanceService balanceService;
    private final SettlementOptimizer settlementOptimizer;
    private final AuditService auditService;
    private final CacheInvalidationService cacheInvalidationService;
    private final UserRepository userRepository;

    public SettlementService(SettlementRepository settlementRepository,
                             SettlementTransferRepository transferRepository,
                             PaymentRecordRepository paymentRecordRepository,
                             GroupRepository groupRepository,
                             GroupAccessService groupAccessService,
                             BalanceService balanceService,
                             SettlementOptimizer settlementOptimizer,
                             AuditService auditService,
                             CacheInvalidationService cacheInvalidationService,
                             UserRepository userRepository) {
        this.settlementRepository = settlementRepository;
        this.transferRepository = transferRepository;
        this.paymentRecordRepository = paymentRecordRepository;
        this.groupRepository = groupRepository;
        this.groupAccessService = groupAccessService;
        this.balanceService = balanceService;
        this.settlementOptimizer = settlementOptimizer;
        this.auditService = auditService;
        this.cacheInvalidationService = cacheInvalidationService;
        this.userRepository = userRepository;
    }

    /**
     * Computes a settlement plan from fresh balances and stores it as a PENDING suggestion.
     * The group row is locked so two concurrent previews cannot both stay pending.
     */
    @Transactional
    public SettlementDtos.SettlementResponse preview(Long groupId, Long actorId, SettlementDtos.PreviewRequest request) {
        groupAccessService.requireMember(groupId, actorId);
        Group group = groupRepository.findByIdForUpdate(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));

        BalanceDtos.GroupBalancesResponse balances = balanceService.computeFreshBalances(groupId);
        Map<Long, Long> netBalances = new LinkedHashMap<>();
        for (BalanceDtos.MemberBalance balance : balances.balances()) {
            netBalances.put(balance.userId(), balance.netBalanceMinor());
        }
        boolean hasOutstanding = netBalances.values().stream().anyMatch(value -> value != 0L);
        if (!hasOutstanding) {
            throw new BusinessRuleException("All balances are settled. There is nothing to settle.");
        }

        SettlementAlgorithm preference = switch (request.algorithmOrDefault()) {
            case AUTO -> null; // optimizer picks EXACT within the limit, otherwise GREEDY
            case GREEDY -> SettlementAlgorithm.GREEDY;
            case EXACT -> SettlementAlgorithm.EXACT;
        };
        SettlementPlan plan = settlementOptimizer.plan(netBalances, preference);
        if (plan.transfers().isEmpty()) {
            throw new BusinessRuleException("All balances are settled. There is nothing to settle.");
        }

        Settlement settlement = new Settlement();
        settlement.setGroupId(groupId);
        settlement.setStatus(SettlementStatus.PENDING);
        settlement.setAlgorithm(plan.algorithm());
        settlement.setCurrency(group.getCurrency());
        settlement.setTotalAmountMinor(plan.totalAmountMinor());
        settlement.setTransferCount(plan.transfers().size());
        settlement.setCreatedBy(actorId);
        settlementRepository.saveAndFlush(settlement);

        List<SettlementTransfer> transfers = new ArrayList<>();
        for (SettlementTransferSuggestion suggestion : plan.transfers()) {
            SettlementTransfer transfer = new SettlementTransfer();
            transfer.setSettlementId(settlement.getId());
            transfer.setFromUserId(suggestion.fromUserId());
            transfer.setToUserId(suggestion.toUserId());
            transfer.setAmountMinor(suggestion.amountMinor());
            transfer.setStatus(TransferStatus.PENDING);
            transfers.add(transfer);
        }
        transferRepository.saveAll(transfers);

        // Any older pending plan is now outdated: cancel it (state PENDING -> CANCELLED).
        List<Settlement> pendingPlans = settlementRepository
                .findByGroupIdAndStatusOrderByCreatedAtDescIdDesc(groupId, SettlementStatus.PENDING);
        for (Settlement pending : pendingPlans) {
            if (pending.getId().equals(settlement.getId())) {
                continue;
            }
            Settlement locked = settlementRepository.findByIdForUpdate(pending.getId()).orElse(null);
            if (locked != null && locked.getStatus() == SettlementStatus.PENDING) {
                locked.setStatus(SettlementStatus.CANCELLED);
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("supersededBy", settlement.getId());
                auditService.log(groupId, "SETTLEMENT", locked.getId(), "SETTLEMENT_SUPERSEDED", actorId, details);
            }
        }

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("algorithm", plan.algorithm().name());
        auditDetails.put("transferCount", plan.transfers().size());
        auditDetails.put("totalAmountMinor", plan.totalAmountMinor());
        auditDetails.put("currency", group.getCurrency());
        auditDetails.put("transfers", describeTransfers(plan.transfers()));
        auditService.log(groupId, "SETTLEMENT", settlement.getId(), "SETTLEMENT_CREATED", actorId, auditDetails);

        cacheInvalidationService.evictGroupAfterCommit(groupId);
        return SettlementMapper.toResponse(settlement, transfers, List.of(),
                loadUsers(transferUserIds(transfers), settlement.getCreatedBy()));
    }

    /** Full settlement history of a group, newest first. */
    @Transactional(readOnly = true)
    public List<SettlementDtos.SettlementResponse> listSettlements(Long groupId, Long actorId) {
        groupAccessService.requireMember(groupId, actorId);
        List<Settlement> settlements = settlementRepository.findByGroupIdOrderByCreatedAtDescIdDesc(groupId);
        if (settlements.isEmpty()) {
            return List.of();
        }
        List<Long> settlementIds = settlements.stream().map(Settlement::getId).toList();
        List<SettlementTransfer> allTransfers = transferRepository.findBySettlementIdInOrderByIdAsc(settlementIds);
        List<PaymentRecord> allPayments = paymentRecordRepository.findBySettlementIdInOrderByIdAsc(settlementIds);

        Map<Long, List<SettlementTransfer>> transfersBySettlement = new HashMap<>();
        for (SettlementTransfer transfer : allTransfers) {
            transfersBySettlement.computeIfAbsent(transfer.getSettlementId(), key -> new ArrayList<>()).add(transfer);
        }
        Map<Long, List<PaymentRecord>> paymentsBySettlement = new HashMap<>();
        for (PaymentRecord payment : allPayments) {
            paymentsBySettlement.computeIfAbsent(payment.getSettlementId(), key -> new ArrayList<>()).add(payment);
        }

        Set<Long> userIds = new HashSet<>();
        for (Settlement settlement : settlements) {
            userIds.add(settlement.getCreatedBy());
            if (settlement.getConfirmedBy() != null) {
                userIds.add(settlement.getConfirmedBy());
            }
        }
        userIds.addAll(transferUserIds(allTransfers));
        for (PaymentRecord payment : allPayments) {
            userIds.add(payment.getPayerId());
            userIds.add(payment.getPayeeId());
            userIds.add(payment.getRecordedBy());
        }
        Map<Long, User> users = loadUsers(userIds, null);

        List<SettlementDtos.SettlementResponse> responses = new ArrayList<>();
        for (Settlement settlement : settlements) {
            responses.add(SettlementMapper.toResponse(
                    settlement,
                    transfersBySettlement.getOrDefault(settlement.getId(), List.of()),
                    paymentsBySettlement.getOrDefault(settlement.getId(), List.of()),
                    users));
        }
        return responses;
    }

    /**
     * Confirms a PENDING plan: all transfers become CONFIRMED and one payment record is stored per
     * transfer. Confirmation is a member statement that the transfers were paid; it is not an
     * external payment. Re-confirming is rejected (409) and the unique key on transfer_id makes a
     * duplicate payment record impossible at database level.
     */
    @Transactional
    public SettlementDtos.SettlementResponse confirm(Long settlementId, Long actorId, SettlementDtos.ConfirmRequest request) {
        Settlement settlement = settlementRepository.findByIdForUpdate(settlementId)
                .orElseThrow(() -> new ResourceNotFoundException("Settlement not found"));
        groupAccessService.requireMember(settlement.getGroupId(), actorId);

        if (settlement.getStatus() == SettlementStatus.CONFIRMED) {
            throw new ConflictException("This settlement is already confirmed");
        }
        if (settlement.getStatus() == SettlementStatus.CANCELLED) {
            throw new ConflictException("This settlement was cancelled and cannot be confirmed. Create a new preview.");
        }

        List<SettlementTransfer> transfers = transferRepository.findBySettlementIdOrderByIdAsc(settlementId);
        if (transfers.isEmpty()) {
            throw new BusinessRuleException("This settlement has no transfers to confirm");
        }

        // Defence in depth: the plan must still match the current ledger exactly.
        BalanceDtos.GroupBalancesResponse current = balanceService.computeFreshBalances(settlement.getGroupId());
        if (!planMatchesBalances(transfers, current)) {
            throw new ConflictException("Balances changed after this preview was created. Create a new preview.");
        }

        Instant now = Instant.now();
        settlement.setStatus(SettlementStatus.CONFIRMED);
        settlement.setConfirmedBy(actorId);
        settlement.setConfirmedAt(now);
        for (SettlementTransfer transfer : transfers) {
            transfer.setStatus(TransferStatus.CONFIRMED);
        }
        transferRepository.saveAll(transfers);

        String reference = request.reference() == null || request.reference().isBlank()
                ? null : request.reference().trim();
        List<PaymentRecord> paymentRecords = new ArrayList<>();
        for (SettlementTransfer transfer : transfers) {
            PaymentRecord record = new PaymentRecord();
            record.setSettlementId(settlement.getId());
            record.setTransferId(transfer.getId());
            record.setPayerId(transfer.getFromUserId());
            record.setPayeeId(transfer.getToUserId());
            record.setAmountMinor(transfer.getAmountMinor());
            record.setCurrency(settlement.getCurrency());
            record.setPaymentMethod(request.paymentMethod());
            record.setReference(reference);
            // No payment provider confirmed this payment; only a group member did.
            record.setExternallyVerified(false);
            record.setRecordedBy(actorId);
            paymentRecords.add(record);
        }
        paymentRecordRepository.saveAllAndFlush(paymentRecords);

        Map<String, Object> confirmDetails = new LinkedHashMap<>();
        confirmDetails.put("paymentMethod", request.paymentMethod().name());
        confirmDetails.put("reference", reference);
        confirmDetails.put("transferCount", transfers.size());
        confirmDetails.put("totalAmountMinor", settlement.getTotalAmountMinor());
        confirmDetails.put("externallyVerified", false);
        auditService.log(settlement.getGroupId(), "SETTLEMENT", settlement.getId(), "SETTLEMENT_CONFIRMED", actorId, confirmDetails);

        for (PaymentRecord record : paymentRecords) {
            Map<String, Object> paymentDetails = new LinkedHashMap<>();
            paymentDetails.put("transferId", record.getTransferId());
            paymentDetails.put("payerId", record.getPayerId());
            paymentDetails.put("payeeId", record.getPayeeId());
            paymentDetails.put("amountMinor", record.getAmountMinor());
            paymentDetails.put("paymentMethod", record.getPaymentMethod().name());
            paymentDetails.put("externallyVerified", false);
            auditService.log(settlement.getGroupId(), "PAYMENT_RECORD", record.getId(), "PAYMENT_RECORDED", actorId, paymentDetails);
        }

        cacheInvalidationService.evictGroupAfterCommit(settlement.getGroupId());

        Set<Long> userIds = transferUserIds(transfers);
        userIds.add(settlement.getCreatedBy());
        userIds.add(actorId);
        return SettlementMapper.toResponse(settlement, transfers, paymentRecords, loadUsers(userIds, null));
    }

    /**
     * Cancels all PENDING plans of a group. Called inside the transaction of an expense
     * change: an expense change invalidates any suggestion computed before it.
     */
    @Transactional
    public void invalidatePendingSettlements(Long groupId, Long actorId, String reason) {
        List<Settlement> pendingPlans = settlementRepository
                .findByGroupIdAndStatusOrderByCreatedAtDescIdDesc(groupId, SettlementStatus.PENDING);
        for (Settlement pending : pendingPlans) {
            Settlement locked = settlementRepository.findByIdForUpdate(pending.getId()).orElse(null);
            if (locked != null && locked.getStatus() == SettlementStatus.PENDING) {
                locked.setStatus(SettlementStatus.CANCELLED);
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("reason", reason);
                auditService.log(groupId, "SETTLEMENT", locked.getId(), "SETTLEMENT_INVALIDATED", actorId, details);
            }
        }
    }

    /**
     * Checks that applying the transfers to the current balances zeroes every balance.
     * planned(user) = sum(received) - sum(paid) must equal the user's current net balance.
     */
    private boolean planMatchesBalances(List<SettlementTransfer> transfers, BalanceDtos.GroupBalancesResponse current) {
        Map<Long, Long> planned = new HashMap<>();
        for (SettlementTransfer transfer : transfers) {
            planned.merge(transfer.getFromUserId(), -transfer.getAmountMinor(), Math::addExact);
            planned.merge(transfer.getToUserId(), transfer.getAmountMinor(), Math::addExact);
        }
        Map<Long, Long> actual = new HashMap<>();
        for (BalanceDtos.MemberBalance balance : current.balances()) {
            actual.put(balance.userId(), balance.netBalanceMinor());
        }
        Set<Long> allUsers = new HashSet<>(planned.keySet());
        allUsers.addAll(actual.keySet());
        for (Long userId : allUsers) {
            long plannedNet = planned.getOrDefault(userId, 0L);
            long actualNet = actual.getOrDefault(userId, 0L);
            if (plannedNet != actualNet) {
                return false;
            }
        }
        return true;
    }

    private List<Map<String, Object>> describeTransfers(List<SettlementTransferSuggestion> suggestions) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (SettlementTransferSuggestion suggestion : suggestions) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("fromUserId", suggestion.fromUserId());
            item.put("toUserId", suggestion.toUserId());
            item.put("amountMinor", suggestion.amountMinor());
            list.add(item);
        }
        return list;
    }

    private Set<Long> transferUserIds(Collection<SettlementTransfer> transfers) {
        Set<Long> ids = new HashSet<>();
        for (SettlementTransfer transfer : transfers) {
            ids.add(transfer.getFromUserId());
            ids.add(transfer.getToUserId());
        }
        return ids;
    }

    private Map<Long, User> loadUsers(Collection<Long> userIds, Long extraUserId) {
        Set<Long> ids = new HashSet<>(userIds);
        if (extraUserId != null) {
            ids.add(extraUserId);
        }
        Map<Long, User> users = new HashMap<>();
        userRepository.findAllById(ids).forEach(user -> users.put(user.getId(), user));
        return users;
    }
}
