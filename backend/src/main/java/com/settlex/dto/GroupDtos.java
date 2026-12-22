package com.settlex.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Request and response payloads for /api/groups. */
public final class GroupDtos {

    private GroupDtos() {
    }

    public record CreateGroupRequest(
            @NotBlank @Size(min = 2, max = 120) String name,
            @Size(max = 500) String description,
            @NotBlank
            @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be a 3-letter upper-case ISO code such as INR")
            String currency) {
    }

    public record UpdateGroupRequest(
            @NotBlank @Size(min = 2, max = 120) String name,
            @Size(max = 500) String description) {
    }

    public record AddMemberRequest(
            @NotBlank @Email @Size(max = 255) String email) {
    }

    public record MemberResponse(
            Long userId,
            String name,
            String email,
            String memberRole,
            Instant joinedAt) {
    }

    /** Compact group view used in the groups list. */
    public record GroupResponse(
            Long id,
            String name,
            String description,
            String currency,
            Long createdBy,
            String createdByName,
            String myRole,
            int memberCount,
            long totalExpenseMinor,
            long myNetBalanceMinor,
            Long pendingSettlementId,
            Instant createdAt,
            Instant updatedAt) {
    }

    /** Full group view with members and live balances. */
    public record GroupDetailResponse(
            Long id,
            String name,
            String description,
            String currency,
            Long createdBy,
            String createdByName,
            String myRole,
            int memberCount,
            Long pendingSettlementId,
            Instant createdAt,
            Instant updatedAt,
            List<MemberResponse> members,
            BalanceDtos.GroupBalancesResponse balances) {
    }
}
