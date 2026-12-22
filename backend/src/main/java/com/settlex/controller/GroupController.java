package com.settlex.controller;

import com.settlex.common.IdempotentResponses;
import com.settlex.dto.AuditDtos;
import com.settlex.dto.GroupDtos;
import com.settlex.dto.PageResponse;
import com.settlex.security.SecurityUser;
import com.settlex.service.GroupAccessService;
import com.settlex.service.GroupService;
import com.settlex.service.IdempotencyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/groups")
@Validated
@Tag(name = "Groups", description = "Groups, members and audit history")
public class GroupController {

    private final GroupService groupService;
    private final GroupAccessService groupAccessService;
    private final IdempotencyService idempotencyService;

    public GroupController(GroupService groupService,
                           GroupAccessService groupAccessService,
                           IdempotencyService idempotencyService) {
        this.groupService = groupService;
        this.groupAccessService = groupAccessService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping
    @Operation(summary = "Create a group; the caller becomes its group admin")
    public ResponseEntity<GroupDtos.GroupDetailResponse> createGroup(
            @AuthenticationPrincipal SecurityUser user,
            @Valid @RequestBody GroupDtos.CreateGroupRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IdempotencyService.IdempotentResult<GroupDtos.GroupDetailResponse> result = idempotencyService.execute(
                user.getId(), "POST /api/groups", idempotencyKey, request, 201,
                GroupDtos.GroupDetailResponse.class, () -> groupService.createGroup(user.getId(), request));
        return IdempotentResponses.of(result, 201);
    }

    @GetMapping
    @Operation(summary = "List groups the authenticated user belongs to")
    public List<GroupDtos.GroupResponse> listGroups(@AuthenticationPrincipal SecurityUser user) {
        return groupService.listGroups(user.getId());
    }

    @GetMapping("/{groupId}")
    @Operation(summary = "Get group details, members and live balances")
    public GroupDtos.GroupDetailResponse getGroup(@AuthenticationPrincipal SecurityUser user,
                                                  @PathVariable Long groupId) {
        return groupService.getGroup(groupId, user.getId());
    }

    @PutMapping("/{groupId}")
    @PreAuthorize("hasRole('GROUP_ADMIN')")
    @Operation(summary = "Update group name and description (group admin only)")
    public GroupDtos.GroupDetailResponse updateGroup(@AuthenticationPrincipal SecurityUser user,
                                                     @PathVariable Long groupId,
                                                     @Valid @RequestBody GroupDtos.UpdateGroupRequest request) {
        return groupService.updateGroup(groupId, user.getId(), request);
    }

    @PostMapping("/{groupId}/members")
    @PreAuthorize("hasRole('GROUP_ADMIN')")
    @Operation(summary = "Add a registered user to the group by email (group admin only)")
    public ResponseEntity<GroupDtos.GroupDetailResponse> addMember(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable Long groupId,
            @Valid @RequestBody GroupDtos.AddMemberRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IdempotencyService.IdempotentResult<GroupDtos.GroupDetailResponse> result = idempotencyService.execute(
                user.getId(), "POST /api/groups/" + groupId + "/members", idempotencyKey, request, 201,
                GroupDtos.GroupDetailResponse.class, () -> groupService.addMember(groupId, user.getId(), request));
        return IdempotentResponses.of(result, 201);
    }

    @DeleteMapping("/{groupId}/members/{userId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('GROUP_ADMIN')")
    @Operation(summary = "Remove a member with a zero balance (group admin only)")
    public void removeMember(@AuthenticationPrincipal SecurityUser user,
                             @PathVariable Long groupId,
                             @PathVariable Long userId) {
        groupService.removeMember(groupId, user.getId(), userId);
    }

    @GetMapping("/{groupId}/audit-logs")
    @PreAuthorize("hasRole('GROUP_ADMIN')")
    @Operation(summary = "Audit history of the group (group admin only)")
    public PageResponse<AuditDtos.AuditLogResponse> getAuditLogs(@AuthenticationPrincipal SecurityUser user,
                                                                 @PathVariable Long groupId,
                                                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        groupAccessService.requireAdmin(groupId, user.getId());
        Pageable pageable = PageRequest.of(page, size);
        return groupService.getAuditLogs(groupId, user.getId(), pageable);
    }
}
