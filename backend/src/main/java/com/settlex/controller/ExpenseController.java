package com.settlex.controller;

import com.settlex.common.IdempotentResponses;
import com.settlex.dto.ExpenseDtos;
import com.settlex.dto.PageResponse;
import com.settlex.entity.ExpenseCategory;
import com.settlex.entity.ExpenseStatus;
import com.settlex.exception.BusinessRuleException;
import com.settlex.security.SecurityUser;
import com.settlex.service.ExpenseService;
import com.settlex.service.IdempotencyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;

@RestController
@RequestMapping("/api")
@Validated
@Tag(name = "Expenses", description = "Create, list, correct and reverse shared expenses")
public class ExpenseController {

    private static final Set<String> ALLOWED_SORT_PROPERTIES =
            Set.of("expenseDate", "createdAt", "updatedAt", "amountMinor", "description", "revision");

    private final ExpenseService expenseService;
    private final IdempotencyService idempotencyService;

    public ExpenseController(ExpenseService expenseService, IdempotencyService idempotencyService) {
        this.expenseService = expenseService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping("/groups/{groupId}/expenses")
    @Operation(summary = "Create an expense with equal, exact, percentage or custom shares")
    public ResponseEntity<ExpenseDtos.ExpenseResponse> createExpense(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable Long groupId,
            @Valid @RequestBody ExpenseDtos.CreateExpenseRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IdempotencyService.IdempotentResult<ExpenseDtos.ExpenseResponse> result = idempotencyService.execute(
                user.getId(), "POST /api/groups/" + groupId + "/expenses", idempotencyKey, request, 201,
                ExpenseDtos.ExpenseResponse.class, () -> expenseService.createExpense(groupId, user.getId(), request));
        return IdempotentResponses.of(result, 201);
    }

    @GetMapping("/groups/{groupId}/expenses")
    @Operation(summary = "List expenses of a group with pagination and filters")
    public PageResponse<ExpenseDtos.ExpenseResponse> listExpenses(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable Long groupId,
            @RequestParam(required = false) ExpenseStatus status,
            @RequestParam(required = false) ExpenseCategory category,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "expenseDate") String sort,
            @RequestParam(defaultValue = "desc") String direction) {
        if (!ALLOWED_SORT_PROPERTIES.contains(sort)) {
            throw new BusinessRuleException("Unsupported sort property. Allowed: " + ALLOWED_SORT_PROPERTIES);
        }
        Sort.Direction sortDirection;
        if ("asc".equalsIgnoreCase(direction)) {
            sortDirection = Sort.Direction.ASC;
        } else if ("desc".equalsIgnoreCase(direction)) {
            sortDirection = Sort.Direction.DESC;
        } else {
            throw new BusinessRuleException("Direction must be asc or desc");
        }
        Pageable pageable = PageRequest.of(page, size,
                Sort.by(sortDirection, sort).and(Sort.by(Sort.Direction.DESC, "id")));
        return expenseService.listExpenses(groupId, user.getId(), status, category, from, to, q, pageable);
    }

    @GetMapping("/expenses/{expenseId}")
    @Operation(summary = "Get one expense with payers and shares")
    public ExpenseDtos.ExpenseResponse getExpense(@AuthenticationPrincipal SecurityUser user,
                                                  @PathVariable Long expenseId) {
        return expenseService.getExpense(expenseId, user.getId());
    }

    @PutMapping("/expenses/{expenseId}")
    @Operation(summary = "Correct an active expense; requires a reason and keeps an audit snapshot")
    public ResponseEntity<ExpenseDtos.ExpenseResponse> updateExpense(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable Long expenseId,
            @Valid @RequestBody ExpenseDtos.UpdateExpenseRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IdempotencyService.IdempotentResult<ExpenseDtos.ExpenseResponse> result = idempotencyService.execute(
                user.getId(), "PUT /api/expenses/" + expenseId, idempotencyKey, request, 200,
                ExpenseDtos.ExpenseResponse.class, () -> expenseService.updateExpense(expenseId, user.getId(), request));
        return IdempotentResponses.of(result, 200);
    }

    @PostMapping("/expenses/{expenseId}/reverse")
    @Operation(summary = "Reverse an active expense; the row is kept and excluded from balances")
    public ResponseEntity<ExpenseDtos.ExpenseResponse> reverseExpense(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable Long expenseId,
            @Valid @RequestBody ExpenseDtos.ReverseExpenseRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IdempotencyService.IdempotentResult<ExpenseDtos.ExpenseResponse> result = idempotencyService.execute(
                user.getId(), "POST /api/expenses/" + expenseId + "/reverse", idempotencyKey, request, 200,
                ExpenseDtos.ExpenseResponse.class, () -> expenseService.reverseExpense(expenseId, user.getId(), request));
        return IdempotentResponses.of(result, 200);
    }
}
