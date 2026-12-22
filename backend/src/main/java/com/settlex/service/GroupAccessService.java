package com.settlex.service;

import com.settlex.entity.Group;
import com.settlex.entity.GroupMember;
import com.settlex.entity.GroupMemberRole;
import com.settlex.exception.ForbiddenOperationException;
import com.settlex.exception.ResourceNotFoundException;
import com.settlex.repository.GroupMemberRepository;
import com.settlex.repository.GroupRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Central authorization checks for group-scoped resources.
 * Every service that reads or writes group data calls one of these methods first,
 * so users can only touch groups and financial records they belong to.
 */
@Service
public class GroupAccessService {

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;

    public GroupAccessService(GroupRepository groupRepository, GroupMemberRepository groupMemberRepository) {
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
    }

    @Transactional(readOnly = true)
    public Group requireGroup(Long groupId) {
        return groupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));
    }

    /** The user must be a member of the group. */
    @Transactional(readOnly = true)
    public GroupMember requireMember(Long groupId, Long userId) {
        requireGroup(groupId);
        return groupMemberRepository.findByGroupIdAndUserId(groupId, userId)
                .orElseThrow(() -> new ForbiddenOperationException("You are not a member of this group"));
    }

    /** The user must be a group admin (membership role ADMIN). */
    @Transactional(readOnly = true)
    public GroupMember requireAdmin(Long groupId, Long userId) {
        GroupMember member = requireMember(groupId, userId);
        if (member.getMemberRole() != GroupMemberRole.ADMIN) {
            throw new ForbiddenOperationException("Group admin permission is required for this action");
        }
        return member;
    }

    @Transactional(readOnly = true)
    public boolean isMember(Long groupId, Long userId) {
        return groupMemberRepository.existsByGroupIdAndUserId(groupId, userId);
    }
}
