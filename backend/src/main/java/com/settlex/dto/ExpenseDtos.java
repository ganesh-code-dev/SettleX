package com.settlex.dto;

import com.settlex.entity.ExpenseCategory;
import com.settlex.entity.ExpenseStatus;
import com.settlex.entity.SplitType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Request and response payloads for expenses. */
public final class ExpenseDtos {

    /** Largest accepted single expense: 1,000,000,000,000 paise = 10 billion rupees. */
    public static final long MAX_AMOUNT_MINOR = 1_000_000_000_000L;

    private ExpenseDtos() {
    }

    /** One payer contribution. Multiple payers are allowed for one expense. */
    public record PayerInput(
            @NotNull Long userId,
            @NotNull @Positive @Max(MAX_AMOUNT_MINOR) Long amountMinor) {
    }

    /**
     * One participant. Only the field that matches the split type is used:
     * EQUAL (userId only), EXACT (amountMinor), PERCENTAGE (percentageBp), SHARES (sharesUnits).
     */
    public record SplitInput(
            @NotNull Long userId,
            @PositiveOrZero @Max(MAX_AMOUNT_MINOR) Long amountMinor,
            @Min(0) @Max(10000) Integer percentageBp,
            @Min(1) @Max(1000000) Integer sharesUnits) {
    }

    /** Common shape of create and update requests, validated by {@code ExpenseValidator}. */
    public interface ExpensePayload {
        String description();

        Long amountMinor();

        String currency();

        ExpenseCategory category();

        LocalDate expenseDate();

        SplitType splitType();

        List<PayerInput> payers();

        List<SplitInput> participants();
    }

    public record CreateExpenseRequest(
            @NotBlank @Size(max = 255) String description,
            @NotNull @Positive @Max(MAX_AMOUNT_MINOR) Long amountMinor,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be a 3-letter upper-case ISO code such as INR")
            String currency,
            @NotNull ExpenseCategory category,
            @NotNull LocalDate expenseDate,
            @NotNull SplitType splitType,
            @NotEmpty @Size(max = 50) @Valid List<PayerInput> payers,
            @NotEmpty @Size(max = 50) @Valid List<SplitInput> participants) implements ExpensePayload {
    }

    public record UpdateExpenseRequest(
            @NotBlank @Size(max = 255) String description,
            @NotNull @Positive @Max(MAX_AMOUNT_MINOR) Long amountMinor,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be a 3-letter upper-case ISO code such as INR")
            String currency,
            @NotNull ExpenseCategory category,
            @NotNull LocalDate expenseDate,
            @NotNull SplitType splitType,
            @NotEmpty @Size(max = 50) @Valid List<PayerInput> payers,
            @NotEmpty @Size(max = 50) @Valid List<SplitInput> participants,
            @NotBlank @Size(max = 300) String correctionReason) implements ExpensePayload {
    }

    public record ReverseExpenseRequest(
            @NotBlank @Size(max = 300) String reason) {
    }

    public record PayerView(
            Long userId,
            String name,
            long amountMinor) {
    }

    public record SplitView(
            Long userId,
            String name,
            long shareMinor,
            Integer percentageBp,
            Integer sharesUnits) {
    }

    public record ExpenseResponse(
            Long id,
            Long groupId,
            String groupName,
            String description,
            long amountMinor,
            String currency,
            ExpenseCategory category,
            LocalDate expenseDate,
            SplitType splitType,
            ExpenseStatus status,
            int revision,
            Long createdBy,
            String createdByName,
            Instant createdAt,
            Instant updatedAt,
            Instant reversedAt,
            Long reversedBy,
            String reversalReason,
            List<PayerView> payers,
            List<SplitView> splits) {
    }
}
