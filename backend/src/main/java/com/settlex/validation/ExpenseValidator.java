package com.settlex.validation;

import com.settlex.algorithm.SplitCalculator;
import com.settlex.dto.ExpenseDtos;
import com.settlex.dto.ExpenseDtos.PayerInput;
import com.settlex.dto.ExpenseDtos.SplitInput;
import com.settlex.entity.SplitType;
import com.settlex.exception.BusinessRuleException;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates an expense request and computes the participant shares.
 *
 * <p>Financial invariants enforced here (in minor units, integer arithmetic only):</p>
 * <ol>
 *   <li>sum of all payer contributions == total expense amount</li>
 *   <li>sum of all participant shares == total expense amount</li>
 *   <li>every payer and participant is a current member of the group</li>
 *   <li>expense currency == group currency</li>
 *   <li>percentages sum to 10000 basis points; share units are positive</li>
 * </ol>
 *
 * Any violation aborts the operation: an invalid expense is never stored.
 */
@Component
public class ExpenseValidator {

    private static final int PERCENT_BASIS_POINTS_TOTAL = 10_000;
    private static final int MAX_TOTAL_SHARE_UNITS = 1_000_000;

    public ValidatedExpense validate(ExpenseDtos.ExpensePayload payload, String groupCurrency, Set<Long> memberIds) {
        List<String> errors = new ArrayList<>();

        String description = payload.description() == null ? "" : payload.description().trim();
        if (description.isEmpty()) {
            errors.add("Description must not be blank");
        }

        Long amountBoxed = payload.amountMinor();
        if (amountBoxed == null || amountBoxed <= 0) {
            errors.add("Expense amount must be greater than zero");
        } else if (amountBoxed > ExpenseDtos.MAX_AMOUNT_MINOR) {
            errors.add("Expense amount exceeds the maximum allowed value");
        }
        long amount = amountBoxed == null ? 0L : amountBoxed;

        if (payload.currency() == null || !payload.currency().equalsIgnoreCase(groupCurrency)) {
            errors.add("Expense currency must match the group currency (" + groupCurrency + ")");
        }
        if (payload.category() == null) {
            errors.add("Category is required");
        }
        if (payload.splitType() == null) {
            errors.add("Split type is required");
        }
        LocalDate expenseDate = payload.expenseDate();
        if (expenseDate == null) {
            errors.add("Expense date is required");
        } else if (expenseDate.isAfter(LocalDate.now())) {
            errors.add("Expense date must not be in the future");
        }

        List<ValidatedExpense.ValidatedPayer> payers = validatePayers(payload.payers(), amount, memberIds, errors);

        if (!errors.isEmpty()) {
            throw new BusinessRuleException(String.join("; ", errors));
        }

        List<ValidatedExpense.ValidatedSplit> splits =
                validateAndComputeSplits(payload.splitType(), payload.participants(), amount, memberIds, errors);

        if (!errors.isEmpty()) {
            throw new BusinessRuleException(String.join("; ", errors));
        }

        // Final defence of the two core invariants.
        long payerSum = 0L;
        for (ValidatedExpense.ValidatedPayer payer : payers) {
            payerSum = Math.addExact(payerSum, payer.amountMinor());
        }
        long splitSum = 0L;
        for (ValidatedExpense.ValidatedSplit split : splits) {
            splitSum = Math.addExact(splitSum, split.shareMinor());
        }
        if (payerSum != amount || splitSum != amount) {
            throw new BusinessRuleException("Expense invariants violated: payers and shares must each sum to the amount");
        }

        return new ValidatedExpense(description, amount, payload.category(), expenseDate,
                payload.splitType(), List.copyOf(payers), List.copyOf(splits));
    }

    private List<ValidatedExpense.ValidatedPayer> validatePayers(List<PayerInput> inputPayers, long amount,
                                                                 Set<Long> memberIds, List<String> errors) {
        List<ValidatedExpense.ValidatedPayer> payers = new ArrayList<>();
        if (inputPayers == null || inputPayers.isEmpty()) {
            errors.add("At least one payer is required");
            return payers;
        }
        Set<Long> seen = new HashSet<>();
        long sum = 0L;
        for (PayerInput input : inputPayers) {
            if (input == null || input.userId() == null) {
                errors.add("Every payer needs a userId");
                continue;
            }
            Long userId = input.userId();
            if (!seen.add(userId)) {
                errors.add("Payer " + userId + " appears more than once");
                continue;
            }
            if (!memberIds.contains(userId)) {
                errors.add("Payer " + userId + " is not a member of this group");
                continue;
            }
            Long paid = input.amountMinor();
            if (paid == null || paid <= 0) {
                errors.add("Payer amount must be greater than zero");
                continue;
            }
            try {
                sum = Math.addExact(sum, paid);
            } catch (ArithmeticException ex) {
                errors.add("Payer amounts are too large");
                return payers;
            }
            payers.add(new ValidatedExpense.ValidatedPayer(userId, paid));
        }
        if (errors.isEmpty() && sum != amount) {
            errors.add("Sum of payer contributions (" + sum + ") must equal the expense amount (" + amount + ")");
        }
        payers.sort(Comparator.comparingLong(ValidatedExpense.ValidatedPayer::userId));
        return payers;
    }

    private List<ValidatedExpense.ValidatedSplit> validateAndComputeSplits(SplitType splitType, List<SplitInput> inputParticipants,
                                                                           long amount, Set<Long> memberIds, List<String> errors) {
        List<ValidatedExpense.ValidatedSplit> splits = new ArrayList<>();
        if (inputParticipants == null || inputParticipants.isEmpty()) {
            errors.add("At least one participant is required");
            return splits;
        }

        // Sorting by user id makes remainder allocation deterministic.
        List<SplitInput> participants = new ArrayList<>(inputParticipants);
        participants.sort(Comparator.comparingLong(s -> s == null || s.userId() == null ? Long.MAX_VALUE : s.userId()));

        Set<Long> seen = new HashSet<>();
        for (SplitInput participant : participants) {
            if (participant == null || participant.userId() == null) {
                errors.add("Every participant needs a userId");
                continue;
            }
            if (!seen.add(participant.userId())) {
                errors.add("Participant " + participant.userId() + " appears more than once");
            } else if (!memberIds.contains(participant.userId())) {
                errors.add("Participant " + participant.userId() + " is not a member of this group");
            }
        }
        if (!errors.isEmpty()) {
            return splits;
        }

        int n = participants.size();
        switch (splitType) {
            case EQUAL -> {
                long[] shares = SplitCalculator.equalSplit(amount, n);
                for (int i = 0; i < n; i++) {
                    splits.add(new ValidatedExpense.ValidatedSplit(participants.get(i).userId(), shares[i], null, null));
                }
            }
            case EXACT -> {
                long sum = 0L;
                for (SplitInput participant : participants) {
                    Long share = participant.amountMinor();
                    if (share == null) {
                        errors.add("EXACT split requires amountMinor for every participant");
                        continue;
                    }
                    if (share < 0) {
                        errors.add("EXACT split amounts must not be negative");
                        continue;
                    }
                    try {
                        sum = Math.addExact(sum, share);
                    } catch (ArithmeticException ex) {
                        errors.add("Participant amounts are too large");
                        return splits;
                    }
                    splits.add(new ValidatedExpense.ValidatedSplit(participant.userId(), share, null, null));
                }
                if (errors.isEmpty() && sum != amount) {
                    errors.add("Sum of exact shares (" + sum + ") must equal the expense amount (" + amount + ")");
                }
            }
            case PERCENTAGE -> {
                int[] weights = new int[n];
                int sumBp = 0;
                for (int i = 0; i < n; i++) {
                    Integer bp = participants.get(i).percentageBp();
                    if (bp == null) {
                        errors.add("PERCENTAGE split requires percentageBp for every participant");
                        continue;
                    }
                    if (bp < 0 || bp > PERCENT_BASIS_POINTS_TOTAL) {
                        errors.add("Percentage must be between 0 and 10000 basis points");
                        continue;
                    }
                    weights[i] = bp;
                    sumBp += bp;
                }
                if (!errors.isEmpty()) {
                    return splits;
                }
                if (sumBp != PERCENT_BASIS_POINTS_TOTAL) {
                    errors.add("Sum of percentages must equal 10000 basis points (100%), got " + sumBp);
                    return splits;
                }
                long[] shares = SplitCalculator.proportionalSplit(amount, weights);
                for (int i = 0; i < n; i++) {
                    splits.add(new ValidatedExpense.ValidatedSplit(
                            participants.get(i).userId(), shares[i], weights[i], null));
                }
            }
            case SHARES -> {
                int[] units = new int[n];
                long totalUnits = 0L;
                for (int i = 0; i < n; i++) {
                    Integer unit = participants.get(i).sharesUnits();
                    if (unit == null) {
                        errors.add("SHARES split requires sharesUnits for every participant");
                        continue;
                    }
                    if (unit <= 0) {
                        errors.add("Share units must be greater than zero");
                        continue;
                    }
                    units[i] = unit;
                    totalUnits += unit;
                }
                if (!errors.isEmpty()) {
                    return splits;
                }
                if (totalUnits > MAX_TOTAL_SHARE_UNITS) {
                    errors.add("Total share units must not exceed " + MAX_TOTAL_SHARE_UNITS);
                    return splits;
                }
                long[] shares = SplitCalculator.proportionalSplit(amount, units);
                for (int i = 0; i < n; i++) {
                    splits.add(new ValidatedExpense.ValidatedSplit(
                            participants.get(i).userId(), shares[i], null, units[i]));
                }
            }
            default -> errors.add("Unsupported split type: " + splitType);
        }
        return splits;
    }
}
