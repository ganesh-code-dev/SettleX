package com.settlex.controller;

import com.settlex.dto.BalanceDtos;
import com.settlex.security.SecurityUser;
import com.settlex.service.BalanceService;
import com.settlex.service.GroupAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/groups")
@Tag(name = "Balances", description = "Net balances per group member")
public class BalanceController {

    private final BalanceService balanceService;
    private final GroupAccessService groupAccessService;

    public BalanceController(BalanceService balanceService, GroupAccessService groupAccessService) {
        this.balanceService = balanceService;
        this.groupAccessService = groupAccessService;
    }

    @GetMapping("/{groupId}/balances")
    @Operation(summary = "Get paid, share and net balance of every member (positive net = must receive money)")
    public BalanceDtos.GroupBalancesResponse getBalances(@AuthenticationPrincipal SecurityUser user,
                                                         @PathVariable Long groupId) {
        groupAccessService.requireMember(groupId, user.getId());
        return balanceService.getGroupBalances(groupId);
    }
}
