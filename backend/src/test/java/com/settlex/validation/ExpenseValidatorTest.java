package com.settlex.validation;

import com.settlex.dto.ExpenseDtos;
import com.settlex.dto.ExpenseDtos.PayerInput;
import com.settlex.dto.ExpenseDtos.SplitInput;
import com.settlex.entity.ExpenseCategory;
import com.settlex.entity.SplitType;
import com.settlex.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpenseValidatorTest {

    private final ExpenseValidator validator = new ExpenseValidator();
    private final Set<Long> members = Set.of(1L, 2L, 3L, 4L);

    private record Payload(
            String description,
            Long amountMinor,
            String currency,
            ExpenseCategory category,
            LocalDate expenseDate,
            SplitType splitType,
            List<PayerInput> payers,
            List<SplitInput> participants) implements ExpenseDtos.ExpensePayload {
    }

    private Payload payload(long amount, SplitType splitType, List<PayerInput> payers, List<SplitInput> participants) {
        return new Payload("Dinner", amount, "INR", ExpenseCategory.FOOD, LocalDate.now(),
                splitType, payers, participants);
    }

    private Payload payload(String currency, LocalDate date) {
        return new Payload("Dinner", 1000L, currency, ExpenseCategory.FOOD, date, SplitType.EQUAL,
                List.of(new PayerInput(1L, 1000L)), List.of(new SplitInput(1L, null, null, null)));
    }

    private static SplitInput p(long userId) {
        return new SplitInput(userId, null, null, null);
    }

    private static SplitInput exact(long userId, long amount) {
        return new SplitInput(userId, amount, null, null);
    }

    private static SplitInput percent(long userId, int bp) {
        return new SplitInput(userId, null, bp, null);
    }

    private static SplitInput shares(long userId, int units) {
        return new SplitInput(userId, null, null, units);
    }

    @Test
    void validEqualSplitDistributesOddPaiseDeterministicallyByUserId() {
        // Input order is deliberately unsorted: shares are assigned after sorting by user id.
        Payload request = payload(10_001L, SplitType.EQUAL,
                List.of(new PayerInput(2L, 6_000L), new PayerInput(1L, 4_001L)),
                List.of(p(3L), p(1L), p(2L)));

        ValidatedExpense result = validator.validate(request, "INR", members);

        assertThat(result.payers()).extracting(ValidatedExpense.ValidatedPayer::userId).containsExactly(1L, 2L);
        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::userId).containsExactly(1L, 2L, 3L);
        // 10001 / 3 = 3333 remainder 2 -> users 1 and 2 get one extra paise
        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::shareMinor)
                .containsExactly(3334L, 3334L, 3333L);
        assertThat(sum(result)).isEqualTo(10_001L);
    }

    @Test
    void validExactSplitAllowsZeroShareAndChecksSum() {
        Payload request = payload(10_000L, SplitType.EXACT,
                List.of(new PayerInput(1L, 10_000L)),
                List.of(exact(1L, 2_000L), exact(2L, 3_000L), exact(3L, 5_000L), exact(4L, 0L)));

        ValidatedExpense result = validator.validate(request, "INR", members);

        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::shareMinor)
                .containsExactly(2000L, 3000L, 5000L, 0L);
        assertThat(sum(result)).isEqualTo(10_000L);
    }

    @Test
    void validPercentageSplitUsesBasisPoints() {
        Payload request = payload(1000L, SplitType.PERCENTAGE,
                List.of(new PayerInput(1L, 1000L)),
                List.of(percent(1L, 3333), percent(2L, 3333), percent(3L, 3334)));

        ValidatedExpense result = validator.validate(request, "INR", members);

        // 1000 * 3334 / 10000 has the largest remainder, so the last participant gets the extra paise.
        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::shareMinor)
                .containsExactly(333L, 333L, 334L);
        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::percentageBp)
                .containsExactly(3333, 3333, 3334);
        assertThat(sum(result)).isEqualTo(1000L);
    }

    @Test
    void validCustomSharesSplitIsProportionalToUnits() {
        Payload request = payload(6_000L, SplitType.SHARES,
                List.of(new PayerInput(1L, 6_000L)),
                List.of(shares(3L, 3), shares(1L, 1), shares(2L, 2)));

        ValidatedExpense result = validator.validate(request, "INR", members);

        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::userId).containsExactly(1L, 2L, 3L);
        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::shareMinor)
                .containsExactly(1000L, 2000L, 3000L);
        assertThat(result.splits()).extracting(ValidatedExpense.ValidatedSplit::sharesUnits).containsExactly(1, 2, 3);
    }

    @Test
    void rejectsPayerSumNotEqualToAmount() {
        Payload request = payload(10_000L, SplitType.EQUAL,
                List.of(new PayerInput(1L, 6_000L)),
                List.of(p(1L), p(2L)));

        assertThatThrownBy(() -> validator.validate(request, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payer contributions");
    }

    @Test
    void rejectsExactSharesNotEqualToAmount() {
        Payload request = payload(10_000L, SplitType.EXACT,
                List.of(new PayerInput(1L, 10_000L)),
                List.of(exact(1L, 4_000L), exact(2L, 5_000L)));

        assertThatThrownBy(() -> validator.validate(request, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("exact shares");
    }

    @Test
    void rejectsPercentagesThatDoNotSumToHundredPercent() {
        Payload request = payload(10_000L, SplitType.PERCENTAGE,
                List.of(new PayerInput(1L, 10_000L)),
                List.of(percent(1L, 6000), percent(2L, 3000)));

        assertThatThrownBy(() -> validator.validate(request, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("10000 basis points");
    }

    @Test
    void rejectsMissingSplitSpecificFields() {
        Payload missingBp = payload(10_000L, SplitType.PERCENTAGE,
                List.of(new PayerInput(1L, 10_000L)), List.of(percent(1L, 10_000), p(2L)));
        assertThatThrownBy(() -> validator.validate(missingBp, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("percentageBp");

        Payload missingUnits = payload(10_000L, SplitType.SHARES,
                List.of(new PayerInput(1L, 10_000L)), List.of(shares(1L, 1), p(2L)));
        assertThatThrownBy(() -> validator.validate(missingUnits, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("sharesUnits");

        Payload missingAmount = payload(10_000L, SplitType.EXACT,
                List.of(new PayerInput(1L, 10_000L)), List.of(exact(1L, 10_000L), p(2L)));
        assertThatThrownBy(() -> validator.validate(missingAmount, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("amountMinor");

        Payload zeroUnits = payload(10_000L, SplitType.SHARES,
                List.of(new PayerInput(1L, 10_000L)), List.of(shares(1L, 0), shares(2L, 1)));
        assertThatThrownBy(() -> validator.validate(zeroUnits, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Share units");
    }

    @Test
    void rejectsDuplicateParticipantsAndNonMembers() {
        Payload duplicate = payload(10_000L, SplitType.EQUAL,
                List.of(new PayerInput(1L, 10_000L)), List.of(p(1L), p(1L)));
        assertThatThrownBy(() -> validator.validate(duplicate, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("more than once");

        Payload outsider = payload(10_000L, SplitType.EQUAL,
                List.of(new PayerInput(1L, 10_000L)), List.of(p(1L), p(99L)));
        assertThatThrownBy(() -> validator.validate(outsider, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not a member");

        Payload outsiderPayer = payload(10_000L, SplitType.EQUAL,
                List.of(new PayerInput(99L, 10_000L)), List.of(p(1L)));
        assertThatThrownBy(() -> validator.validate(outsiderPayer, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not a member");

        Payload duplicatePayer = payload(10_000L, SplitType.EQUAL,
                List.of(new PayerInput(1L, 5_000L), new PayerInput(1L, 5_000L)), List.of(p(1L)));
        assertThatThrownBy(() -> validator.validate(duplicatePayer, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("more than once");
    }

    @Test
    void rejectsCurrencyMismatchFutureDateAndBlankDescription() {
        assertThatThrownBy(() -> validator.validate(payload("USD", LocalDate.now()), "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("currency");

        assertThatThrownBy(() -> validator.validate(payload("INR", LocalDate.now().plusDays(1)), "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("future");

        Payload blank = new Payload("   ", 1000L, "INR", ExpenseCategory.FOOD, LocalDate.now(), SplitType.EQUAL,
                List.of(new PayerInput(1L, 1000L)), List.of(p(1L)));
        assertThatThrownBy(() -> validator.validate(blank, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Description");
    }

    @Test
    void rejectsNonPositiveAmountAndEmptyLists() {
        Payload zero = payload(0L, SplitType.EQUAL, List.of(new PayerInput(1L, 1000L)), List.of(p(1L)));
        assertThatThrownBy(() -> validator.validate(zero, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");

        Payload emptyPayers = payload(1000L, SplitType.EQUAL, List.of(), List.of(p(1L)));
        assertThatThrownBy(() -> validator.validate(emptyPayers, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payer");

        Payload emptyParticipants = payload(1000L, SplitType.EQUAL, List.of(new PayerInput(1L, 1000L)), List.of());
        assertThatThrownBy(() -> validator.validate(emptyParticipants, "INR", members))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("participant");
    }

    private static long sum(ValidatedExpense validated) {
        return validated.splits().stream().mapToLong(ValidatedExpense.ValidatedSplit::shareMinor).sum();
    }
}
