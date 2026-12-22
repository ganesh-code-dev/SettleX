package com.settlex.controller;

import com.settlex.common.IdempotentResponses;
import com.settlex.dto.SettlementDtos;
import com.settlex.security.SecurityUser;
import com.settlex.service.IdempotencyService;
import com.settlex.service.SettlementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
@Tag(name = "Settlements", description = "Settlement suggestions, history and member confirmations")
public class SettlementController {

    private final SettlementService settlementService;
    private final IdempotencyService idempotencyService;

    public SettlementController(SettlementService settlementService, IdempotencyService idempotencyService) {
        this.settlementService = settlementService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping("/groups/{groupId}/settlements/preview")
    @Operation(summary = "Compute a settlement plan (PENDING suggestion) from the current balances")
    public ResponseEntity<SettlementDtos.SettlementResponse> preview(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable Long groupId,
            @Valid @RequestBody(required = false) SettlementDtos.PreviewRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        SettlementDtos.PreviewRequest effectiveRequest =
                request == null ? new SettlementDtos.PreviewRequest(SettlementDtos.AlgorithmPreference.AUTO) : request;
        IdempotencyService.IdempotentResult<SettlementDtos.SettlementResponse> result = idempotencyService.execute(
                user.getId(), "POST /api/groups/" + groupId + "/settlements/preview", idempotencyKey, effectiveRequest, 201,
                SettlementDtos.SettlementResponse.class, () -> settlementService.preview(groupId, user.getId(), effectiveRequest));
        return IdempotentResponses.of(result, 201);
    }

    @GetMapping("/groups/{groupId}/settlements")
    @Operation(summary = "Settlement history of a group, newest first")
    public List<SettlementDtos.SettlementResponse> list(@AuthenticationPrincipal SecurityUser user,
                                                        @PathVariable Long groupId) {
        return settlementService.listSettlements(groupId, user.getId());
    }

    @PostMapping("/settlements/{settlementId}/confirm")
    @Operation(summary = "Confirm a pending settlement as paid and record one payment record per transfer")
    public ResponseEntity<SettlementDtos.SettlementResponse> confirm(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable Long settlementId,
            @Valid @RequestBody SettlementDtos.ConfirmRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IdempotencyService.IdempotentResult<SettlementDtos.SettlementResponse> result = idempotencyService.execute(
                user.getId(), "POST /api/settlements/" + settlementId + "/confirm", idempotencyKey, request, 200,
                SettlementDtos.SettlementResponse.class, () -> settlementService.confirm(settlementId, user.getId(), request));
        return IdempotentResponses.of(result, 200);
    }
}
