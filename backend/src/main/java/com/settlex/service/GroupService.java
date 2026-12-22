package com.settlex.service;

import com.settlex.audit.AuditService;
import com.settlex.dto.AuditDtos;
import com.settlex.dto.BalanceDtos;
import com.settlex.dto.GroupDtos;
import com.settlex.dto.PageResponse;
import com.settlex.entity.Group;
import com.settlex.entity.GroupMember;
import com.settlex.entity.GroupMemberRole;
import com.settlex.entity.Role;
import com.settlex.entity.Settlement;
import com.settlex.entity.SettlementStatus;
import com.settlex.entity.User;
import com.settlex.exception.BusinessRuleException;
import com.settlex.exception.ConflictException;
import com.settlex.exception.ForbiddenOperationException;
import com.settlex.exception.ResourceNotFoundException;
import com.settlex.repository.AuditLogRepository;
import com.settlex.repository.ExpenseRepository;
import com.settlex.repository.GroupMemberRepository;
import com.settlex.repository.GroupRepository;
import com.settlex.repository.SettlementRepository;
import com.settlex.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Group and membership use cases.
 *
 * <p>Rules:</p>
 * <ul>
 *   <li>A user can belong to many groups. Duplicate membership is blocked by a unique constraint.</li>
 *   <li>The creator of a group is its group admin and is promoted to the GROUP_ADMIN role.</li>
 *   <li>Only group admins can update the group or add/remove members.</li>
 *   <li>A member can be removed only when their net balance is zero, and the last admin can never be removed.</li>
 * </ul>
 */
@Service
public class GroupService {

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final ExpenseRepository expenseRepository;
    private final SettlementRepository settlementRepository;
    private final AuditLogRepository auditLogRepository;
    private final BalanceService balanceService;
    private final GroupAccessService groupAccessService;
    private final AuditService auditService;
    private final CacheInvalidationService cacheInvalidationService;

    public GroupService(GroupRepository groupRepository,
                        GroupMemberRepository groupMemberRepository,
                        UserRepository userRepository,
                        ExpenseRepository expenseRepository,
                        SettlementRepository settlementRepository,
                        AuditLogRepository auditLogRepository,
                        BalanceService balanceService,
                        GroupAccessService groupAccessService,
                        AuditService auditService,
                        CacheInvalidationService cacheInvalidationService) {
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.expenseRepository = expenseRepository;
        this.settlementRepository = settlementRepository;
        this.auditLogRepository = auditLogRepository;
        this.balanceService = balanceService;
        this.groupAccessService = groupAccessService;
        this.auditService = auditService;
        this.cacheInvalidationService = cacheInvalidationService;
    }

    @Transactional
    public GroupDtos.GroupDetailResponse createGroup(Long userId, GroupDtos.CreateGroupRequest request) {
        User creator = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        Group group = new Group();
        group.setName(request.name().trim());
        group.setDescription(trimToNull(request.description()));
        group.setCurrency(request.currency().toUpperCase(Locale.ROOT));
        group.setCreatedBy(userId);
        groupRepository.saveAndFlush(group);

        GroupMember admin = new GroupMember();
        admin.setGroupId(group.getId());
        admin.setUserId(userId);
        admin.setMemberRole(GroupMemberRole.ADMIN);
        groupMemberRepository.saveAndFlush(admin);

        // Creating a group is what grants the GROUP_ADMIN platform role.
        if (creator.getRole() == Role.USER) {
            creator.setRole(Role.GROUP_ADMIN);
            userRepository.save(creator);
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", group.getName());
        details.put("currency", group.getCurrency());
        auditService.log(group.getId(), "GROUP", group.getId(), "GROUP_CREATED", userId, details);

        cacheInvalidationService.evictDashboardAfterCommit(userId);
        return buildDetail(group, admin, List.of(admin), balanceService.computeFreshBalances(group.getId()));
    }

    @Transactional(readOnly = true)
    public List<GroupDtos.GroupResponse> listGroups(Long userId) {
        List<Group> groups = groupRepository.findAllForUser(userId);
        if (groups.isEmpty()) {
            return List.of();
        }
        List<Long> groupIds = groups.stream().map(Group::getId).toList();
        Map<Long, Long> memberCounts = new HashMap<>();
        for (Object[] row : groupMemberRepository.countMembersByGroupIds(groupIds)) {
            memberCounts.put((Long) row[0], ((Number) row[1]).longValue());
        }
        Map<Long, GroupMember> memberships = new HashMap<>();
        for (GroupMember membership : groupMemberRepository.findByUserId(userId)) {
            memberships.put(membership.getGroupId(), membership);
        }
        Map<Long, String> creatorNames = loadNames(groups.stream().map(Group::getCreatedBy).toList());
        Map<Long, Long> pendingSettlementIds = findPendingSettlementIds(groupIds);

        List<GroupDtos.GroupResponse> responses = new ArrayList<>();
        for (Group group : groups) {
            BalanceDtos.GroupBalancesResponse balances = balanceService.getGroupBalances(group.getId());
            GroupMember membership = memberships.get(group.getId());
            long myNet = myNetBalance(balances, userId);
            responses.add(new GroupDtos.GroupResponse(
                    group.getId(),
                    group.getName(),
                    group.getDescription(),
                    group.getCurrency(),
                    group.getCreatedBy(),
                    creatorNames.getOrDefault(group.getCreatedBy(), "Unknown user"),
                    membership != null ? membership.getMemberRole().name() : null,
                    (int) memberCounts.getOrDefault(group.getId(), 0L).longValue(),
                    balances.totalExpenseMinor(),
                    myNet,
                    pendingSettlementIds.get(group.getId()),
                    group.getCreatedAt(),
                    group.getUpdatedAt()));
        }
        return responses;
    }

    @Transactional(readOnly = true)
    public GroupDtos.GroupDetailResponse getGroup(Long groupId, Long actorId) {
        GroupMember membership = groupAccessService.requireMember(groupId, actorId);
        Group group = groupAccessService.requireGroup(groupId);
        return buildDetail(group, membership, groupMemberRepository.findByGroupIdOrderByIdAsc(groupId),
                balanceService.getGroupBalances(groupId));
    }

    @Transactional
    public GroupDtos.GroupDetailResponse updateGroup(Long groupId, Long actorId, GroupDtos.UpdateGroupRequest request) {
        Group group = groupRepository.findByIdForUpdate(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));
        GroupMember membership = groupAccessService.requireAdmin(groupId, actorId);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("oldName", group.getName());
        details.put("oldDescription", group.getDescription());

        group.setName(request.name().trim());
        group.setDescription(trimToNull(request.description()));
        groupRepository.saveAndFlush(group);

        details.put("newName", group.getName());
        details.put("newDescription", group.getDescription());
        auditService.log(groupId, "GROUP", groupId, "GROUP_UPDATED", actorId, details);
        cacheInvalidationService.evictGroupAfterCommit(groupId);

        return buildDetail(group, membership, groupMemberRepository.findByGroupIdOrderByIdAsc(groupId),
                balanceService.computeFreshBalances(groupId));
    }

    @Transactional
    public GroupDtos.GroupDetailResponse addMember(Long groupId, Long actorId, GroupDtos.AddMemberRequest request) {
        // Lock the group row: serialises concurrent membership changes for this group.
        Group group = groupRepository.findByIdForUpdate(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));
        GroupMember actorMembership = groupAccessService.requireAdmin(groupId, actorId);

        String email = request.email().trim().toLowerCase(Locale.ROOT);
        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResourceNotFoundException("No SettleX user with this email: " + email));
        if (groupMemberRepository.existsByGroupIdAndUserId(groupId, user.getId())) {
            throw new ConflictException("This user is already a member of the group");
        }

        GroupMember member = new GroupMember();
        member.setGroupId(groupId);
        member.setUserId(user.getId());
        member.setMemberRole(GroupMemberRole.MEMBER);
        groupMemberRepository.saveAndFlush(member);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("userId", user.getId());
        details.put("email", user.getEmail());
        auditService.log(groupId, "GROUP_MEMBER", member.getId(), "MEMBER_ADDED", actorId, details);

        // The new member's dashboard cache must be evicted as well.
        cacheInvalidationService.evictGroupAfterCommit(groupId, List.of(user.getId()));

        return buildDetail(group, actorMembership, groupMemberRepository.findByGroupIdOrderByIdAsc(groupId),
                balanceService.computeFreshBalances(groupId));
    }

    /**
     * Removes a member safely. A member with a non-zero net balance is refused because removing
     * them would change what other members owe. The last admin can never be removed.
     */
    @Transactional
    public void removeMember(Long groupId, Long actorId, Long targetUserId) {
        groupRepository.findByIdForUpdate(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));
        groupAccessService.requireAdmin(groupId, actorId);

        GroupMember membership = groupMemberRepository.findByGroupIdAndUserId(groupId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Group member not found"));

        if (membership.getMemberRole() == GroupMemberRole.ADMIN
                && groupMemberRepository.countByGroupIdAndMemberRole(groupId, GroupMemberRole.ADMIN) <= 1) {
            throw new BusinessRuleException("The last group admin cannot be removed");
        }

        BalanceDtos.GroupBalancesResponse balances = balanceService.computeFreshBalances(groupId);
        for (BalanceDtos.MemberBalance balance : balances.balances()) {
            if (balance.userId().equals(targetUserId) && balance.netBalanceMinor() != 0L) {
                throw new BusinessRuleException(
                        "Cannot remove a member with an outstanding balance. Settle the balance first.");
            }
        }

        User user = userRepository.findById(targetUserId).orElse(null);
        groupMemberRepository.delete(membership);
        groupMemberRepository.flush();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("userId", targetUserId);
        details.put("email", user != null ? user.getEmail() : null);
        auditService.log(groupId, "GROUP_MEMBER", membership.getId(), "MEMBER_REMOVED", actorId, details);

        cacheInvalidationService.evictGroupAfterCommit(groupId, List.of(targetUserId));
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditDtos.AuditLogResponse> getAuditLogs(Long groupId, Long actorId, Pageable pageable) {
        groupAccessService.requireAdmin(groupId, actorId);
        Page<com.settlex.entity.AuditLog> page = auditLogRepository.findByGroupIdOrderByCreatedAtDescIdDesc(groupId, pageable);
        Set<Long> actorIds = new HashSet<>();
        page.getContent().forEach(log -> {
            if (log.getActorId() != null) {
                actorIds.add(log.getActorId());
            }
        });
        Map<Long, String> names = loadNames(actorIds);
        return PageResponse.from(page, log -> new AuditDtos.AuditLogResponse(
                log.getId(),
                log.getGroupId(),
                log.getEntityType(),
                log.getEntityId(),
                log.getAction(),
                log.getActorId(),
                log.getActorId() == null ? null : names.getOrDefault(log.getActorId(), "Unknown user"),
                log.getDetails(),
                log.getCreatedAt()));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private GroupDtos.GroupDetailResponse buildDetail(Group group, GroupMember membership,
                                                      List<GroupMember> members,
                                                      BalanceDtos.GroupBalancesResponse balances) {
        Map<Long, User> users = new HashMap<>();
        List<Long> userIds = members.stream().map(GroupMember::getUserId).toList();
        userRepository.findAllById(userIds).forEach(user -> users.put(user.getId(), user));

        List<GroupDtos.MemberResponse> memberResponses = new ArrayList<>();
        for (GroupMember member : members) {
            User user = users.get(member.getUserId());
            memberResponses.add(new GroupDtos.MemberResponse(
                    member.getUserId(),
                    user != null ? user.getName() : "Unknown user",
                    user != null ? user.getEmail() : "",
                    member.getMemberRole().name(),
                    member.getJoinedAt()));
        }
        User creator = userRepository.findById(group.getCreatedBy()).orElse(null);

        return new GroupDtos.GroupDetailResponse(
                group.getId(),
                group.getName(),
                group.getDescription(),
                group.getCurrency(),
                group.getCreatedBy(),
                creator != null ? creator.getName() : "Unknown user",
                membership.getMemberRole().name(),
                members.size(),
                findPendingSettlementId(group.getId()),
                group.getCreatedAt(),
                group.getUpdatedAt(),
                memberResponses,
                balances);
    }

    private Long findPendingSettlementId(Long groupId) {
        return settlementRepository
                .findByGroupIdAndStatusOrderByCreatedAtDescIdDesc(groupId, SettlementStatus.PENDING)
                .stream()
                .findFirst()
                .map(Settlement::getId)
                .orElse(null);
    }

    private Map<Long, Long> findPendingSettlementIds(List<Long> groupIds) {
        Map<Long, Long> result = new HashMap<>();
        for (Long groupId : groupIds) {
            List<Settlement> pending = settlementRepository
                    .findByGroupIdAndStatusOrderByCreatedAtDescIdDesc(groupId, SettlementStatus.PENDING);
            if (!pending.isEmpty()) {
                result.put(groupId, pending.get(0).getId());
            }
        }
        return result;
    }

    private long myNetBalance(BalanceDtos.GroupBalancesResponse balances, Long userId) {
        for (BalanceDtos.MemberBalance balance : balances.balances()) {
            if (balance.userId().equals(userId)) {
                return balance.netBalanceMinor();
            }
        }
        return 0L;
    }

    private Map<Long, String> loadNames(java.util.Collection<Long> userIds) {
        Map<Long, String> names = new HashMap<>();
        for (User user : userRepository.findAllById(new HashSet<>(userIds))) {
            names.put(user.getId(), user.getName());
        }
        return names;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
