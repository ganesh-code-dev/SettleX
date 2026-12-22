package com.settlex.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.settlex.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SettlementIntegrationTest extends IntegrationTestSupport {

    /** Creates the four-person trip group and returns its id. */
    private long tripGroup(Account bala, Account rahul, Account kiran, Account arjun) throws Exception {
        long groupId = createGroup(bala, "Settlement Trip", "INR");
        addMember(bala, groupId, rahul);
        addMember(bala, groupId, kiran);
        addMember(bala, groupId, arjun);
        List<Map<String, Object>> everyone = List.of(
                participant(bala.id), participant(rahul.id), participant(kiran.id), participant(arjun.id));
        createExpense(bala, groupId, "Accommodation", 300_000L, "EQUAL", List.of(payer(bala.id, 300_000L)), everyone);
        createExpense(rahul, groupId, "Food", 150_000L, "EQUAL", List.of(payer(rahul.id, 150_000L)), everyone);
        createExpense(kiran, groupId, "Transport", 100_000L, "EQUAL", List.of(payer(kiran.id, 100_000L)), everyone);
        return groupId;
    }

    @Test
    void previewIsAPendingSuggestionAndConfirmRecordsPayments() throws Exception {
        Account bala = register("Settle Bala");
        Account rahul = register("Settle Rahul");
        Account kiran = register("Settle Kiran");
        Account arjun = register("Settle Arjun");
        long groupId = tripGroup(bala, rahul, kiran, arjun);

        MvcResult previewResult = preview(arjun, groupId, "AUTO");
        assertThat(status(previewResult)).as(body(previewResult)).isEqualTo(201);
        JsonNode preview = json(previewResult);
        long settlementId = preview.get("id").asLong();
        assertThat(preview.get("status").asText()).isEqualTo("PENDING");
        assertThat(preview.get("algorithm").asText()).isEqualTo("EXACT");
        assertThat(preview.get("currency").asText()).isEqualTo("INR");
        assertThat(preview.get("transferCount").asInt()).isEqualTo(3);
        assertThat(preview.get("totalAmountMinor").asLong()).isEqualTo(175_000L);
        assertThat(preview.get("paymentRecords").size()).isZero();

        JsonNode balances = groupBalances(bala, groupId);
        JsonNode transfers = preview.get("transfers");
        assertThat(transfers.size()).isEqualTo(3);
        assertTransfersSettle(balances, transfers);
        for (JsonNode transfer : transfers) {
            assertThat(transfer.get("status").asText()).isEqualTo("PENDING");
        }

        // The pending suggestion is visible in the group detail and settlement history
        assertThat(json(get("/api/groups/" + groupId, bala.token)).get("pendingSettlementId").asLong())
                .isEqualTo(settlementId);
        JsonNode history = json(get("/api/groups/" + groupId + "/settlements", kiran.token));
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.get(0).get("status").asText()).isEqualTo("PENDING");

        // No balance changes just because a suggestion exists
        JsonNode afterPreview = groupBalances(bala, groupId);
        assertThat(balanceOf(afterPreview, arjun.id).get("netBalanceMinor").asLong()).isEqualTo(-137_500L);

        // Confirm the settlement (a member says the payments were made outside SettleX)
        MvcResult confirmResult = post("/api/settlements/" + settlementId + "/confirm", bala.token,
                Map.of("paymentMethod", "UPI", "reference", "UPI-123456"), null);
        assertThat(status(confirmResult)).as(body(confirmResult)).isEqualTo(200);
        JsonNode confirmed = json(confirmResult);
        assertThat(confirmed.get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.get("confirmedBy").asLong()).isEqualTo(bala.id);
        assertThat(confirmed.get("confirmedAt").isNull()).isFalse();

        JsonNode paymentRecords = confirmed.get("paymentRecords");
        assertThat(paymentRecords.size()).isEqualTo(3);
        long recordedTotal = 0L;
        for (JsonNode payment : paymentRecords) {
            assertThat(payment.get("paymentMethod").asText()).isEqualTo("UPI");
            assertThat(payment.get("reference").asText()).isEqualTo("UPI-123456");
            // SettleX does not call a payment provider: the record is a member statement only.
            assertThat(payment.get("externallyVerified").asBoolean()).isFalse();
            assertThat(payment.get("recordedBy").asLong()).isEqualTo(bala.id);
            recordedTotal += payment.get("amountMinor").asLong();
        }
        assertThat(recordedTotal).isEqualTo(175_000L);

        // History now shows one CONFIRMED settlement with its payment records
        JsonNode afterConfirm = json(get("/api/groups/" + groupId + "/settlements", arjun.token));
        assertThat(afterConfirm.size()).isEqualTo(1);
        assertThat(afterConfirm.get(0).get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(afterConfirm.get(0).get("paymentRecords").size()).isEqualTo(3);
        assertThat(json(get("/api/groups/" + groupId, bala.token)).get("pendingSettlementId").isNull()).isTrue();

        // Duplicate confirmation is rejected: no double payment records
        MvcResult again = post("/api/settlements/" + settlementId + "/confirm", rahul.token,
                Map.of("paymentMethod", "CASH"), null);
        assertThat(status(again)).isEqualTo(409);
        assertThat(json(again).get("message").asText()).contains("already confirmed");

        // Balances are a ledger of expenses; confirmation is a separate payment record
        JsonNode ledgerAfter = groupBalances(bala, groupId);
        assertThat(balanceOf(ledgerAfter, bala.id).get("netBalanceMinor").asLong()).isEqualTo(162_500L);
    }

    @Test
    void exactAndGreedyProduceDifferentCountsAndNewPreviewSupersedesOld() throws Exception {
        // Balances: A +1000, B +800, C -800, D -600, E -400.
        // Greedy gives 4 transfers; exact partitions {10, -6, -4} and {8, -8} -> 3 transfers.
        Account a = register("Opt A");
        Account b = register("Opt B");
        Account c = register("Opt C");
        Account d = register("Opt D");
        Account e = register("Opt E");
        long groupId = createGroup(a, "Optimizer Group", "INR");
        addMember(a, groupId, b);
        addMember(a, groupId, c);
        addMember(a, groupId, d);
        addMember(a, groupId, e);

        createExpense(a, groupId, "Shared bill", 1_800L, "EXACT",
                List.of(payer(a.id, 1_000L), payer(b.id, 800L)),
                List.of(exactParticipant(a.id, 0L), exactParticipant(b.id, 0L),
                        exactParticipant(c.id, 800L), exactParticipant(d.id, 600L), exactParticipant(e.id, 400L)));

        JsonNode balances = groupBalances(a, groupId);
        assertThat(balanceOf(balances, a.id).get("netBalanceMinor").asLong()).isEqualTo(1_000L);
        assertThat(balanceOf(balances, b.id).get("netBalanceMinor").asLong()).isEqualTo(800L);
        assertThat(balanceOf(balances, c.id).get("netBalanceMinor").asLong()).isEqualTo(-800L);
        assertThat(balanceOf(balances, d.id).get("netBalanceMinor").asLong()).isEqualTo(-600L);
        assertThat(balanceOf(balances, e.id).get("netBalanceMinor").asLong()).isEqualTo(-400L);

        MvcResult greedyResult = preview(a, groupId, "GREEDY");
        assertThat(status(greedyResult)).as(body(greedyResult)).isEqualTo(201);
        JsonNode greedy = json(greedyResult);
        long greedyId = greedy.get("id").asLong();
        assertThat(greedy.get("algorithm").asText()).isEqualTo("GREEDY");
        assertThat(greedy.get("transfers").size()).isEqualTo(4);
        assertTransfersSettle(balances, greedy.get("transfers"));

        MvcResult exactResult = preview(a, groupId, "EXACT");
        assertThat(status(exactResult)).as(body(exactResult)).isEqualTo(201);
        JsonNode exact = json(exactResult);
        long exactId = exact.get("id").asLong();
        assertThat(exact.get("algorithm").asText()).isEqualTo("EXACT");
        assertThat(exact.get("transfers").size()).isEqualTo(3);
        assertThat(exact.get("totalAmountMinor").asLong()).isEqualTo(1_800L);
        assertTransfersSettle(balances, exact.get("transfers"));

        // AUTO picks EXACT for a small group
        MvcResult autoResult = preview(a, groupId, "AUTO");
        assertThat(status(autoResult)).isEqualTo(201);
        assertThat(json(autoResult).get("algorithm").asText()).isEqualTo("EXACT");
        assertThat(json(autoResult).get("transfers").size()).isEqualTo(3);

        // Only the newest preview stays PENDING; the older plans are CANCELLED
        JsonNode history = json(get("/api/groups/" + groupId + "/settlements", a.token));
        int pending = 0;
        int cancelled = 0;
        for (JsonNode settlement : history) {
            if (settlement.get("status").asText().equals("PENDING")) {
                pending++;
            } else if (settlement.get("status").asText().equals("CANCELLED")) {
                cancelled++;
            }
        }
        assertThat(pending).isEqualTo(1);
        assertThat(cancelled).isEqualTo(2);

        // Old superseded plans cannot be confirmed
        MvcResult confirmOld = post("/api/settlements/" + greedyId + "/confirm", a.token,
                Map.of("paymentMethod", "CASH"), null);
        assertThat(status(confirmOld)).isEqualTo(409);
        assertThat(json(confirmOld).get("message").asText()).contains("cancelled");

        // The latest plan can be confirmed
        long latestId = json(autoResult).get("id").asLong();
        assertThat(latestId).isNotEqualTo(exactId);
        MvcResult confirmLatest = post("/api/settlements/" + latestId + "/confirm", a.token,
                Map.of("paymentMethod", "BANK_TRANSFER"), null);
        assertThat(status(confirmLatest)).isEqualTo(200);
    }

    @Test
    void previewWithoutOutstandingBalanceIsRejected() throws Exception {
        Account a = register("Flat A");
        Account b = register("Flat B");
        long groupId = createGroup(a, "Flat Group", "INR");
        addMember(a, groupId, b);

        // No expenses at all
        MvcResult empty = preview(a, groupId, "AUTO");
        assertThat(status(empty)).isEqualTo(422);
        assertThat(json(empty).get("code").asText()).isEqualTo("BUSINESS_RULE_VIOLATION");

        // Expense fully paid and owed by the same person -> all zero balances
        long expenseId = createExpense(a, groupId, "Solo", 5_000L, "EXACT",
                List.of(payer(a.id, 5_000L)), List.of(exactParticipant(a.id, 5_000L)));
        MvcResult zero = preview(a, groupId, "AUTO");
        assertThat(status(zero)).isEqualTo(422);
        assertThat(json(zero).get("message").asText()).contains("nothing to settle");

        // Reversing the expense keeps everything at zero
        assertThat(status(post("/api/expenses/" + expenseId + "/reverse", a.token,
                Map.of("reason", "Test reversal"), null))).isEqualTo(200);
        assertThat(status(preview(a, groupId, "AUTO"))).isEqualTo(422);
    }

    @Test
    void expenseChangeInvalidatesPendingSettlements() throws Exception {
        Account bala = register("Inv Bala");
        Account rahul = register("Inv Rahul");
        long groupId = createGroup(bala, "Invalidation Group", "INR");
        addMember(bala, groupId, rahul);
        createExpense(bala, groupId, "Dinner", 10_000L, "EQUAL",
                List.of(payer(bala.id, 10_000L)), List.of(participant(bala.id), participant(rahul.id)));

        MvcResult previewResult = preview(bala, groupId, "AUTO");
        assertThat(status(previewResult)).isEqualTo(201);
        long settlementId = json(previewResult).get("id").asLong();

        // Adding an expense invalidates the pending suggestion
        createExpense(rahul, groupId, "Taxi", 2_000L, "EQUAL",
                List.of(payer(rahul.id, 2_000L)), List.of(participant(bala.id), participant(rahul.id)));

        JsonNode history = json(get("/api/groups/" + groupId + "/settlements", bala.token));
        assertThat(history.get(0).get("id").asLong()).isEqualTo(settlementId);
        assertThat(history.get(0).get("status").asText()).isEqualTo("CANCELLED");

        // Confirming the invalidated plan is refused
        MvcResult confirmStale = post("/api/settlements/" + settlementId + "/confirm", bala.token,
                Map.of("paymentMethod", "CASH"), null);
        assertThat(status(confirmStale)).isEqualTo(409);

        // A fresh preview reflects the new balances: 10000+2000=12000 -> 6000 each; bala +4000, rahul -4000
        MvcResult fresh = preview(bala, groupId, "AUTO");
        assertThat(status(fresh)).as(body(fresh)).isEqualTo(201);
        JsonNode freshJson = json(fresh);
        assertThat(freshJson.get("transfers").size()).isEqualTo(1);
        assertThat(freshJson.get("transfers").get(0).get("amountMinor").asLong()).isEqualTo(4_000L);
        assertTransfersSettle(groupBalances(bala, groupId), freshJson.get("transfers"));

        // Reversing an expense also invalidates the pending suggestion
        long taxiId = json(get("/api/groups/" + groupId + "/expenses?size=1", bala.token))
                .get("content").get(0).get("id").asLong();
        assertThat(status(post("/api/expenses/" + taxiId + "/reverse", rahul.token,
                Map.of("reason", "Wrong amount"), null))).isEqualTo(200);
        JsonNode afterReverse = json(get("/api/groups/" + groupId + "/settlements", bala.token));
        assertThat(afterReverse.get(0).get("status").asText()).isEqualTo("CANCELLED");
        assertThat(json(get("/api/groups/" + groupId, bala.token)).get("pendingSettlementId").isNull()).isTrue();
    }

    @Test
    void largeGroupsFallBackToGreedy() throws Exception {
        Account admin = register("Large Admin");
        long groupId = createGroup(admin, "Large Group", "INR");
        long[] memberIds = new long[17];
        memberIds[0] = admin.id;
        List<Map<String, Object>> participants = new java.util.ArrayList<>();
        participants.add(participant(admin.id));
        for (int i = 1; i < 17; i++) {
            Account member = register("Large Member " + i);
            memberIds[i] = member.id;
            addMember(admin, groupId, member);
            participants.add(participant(member.id));
        }
        // 1700 paise / 17 = 100 paise each; admin paid 1700 -> +1600, others -100 each (17 non-zero balances)
        createExpense(admin, groupId, "Group treat", 1_700L, "EQUAL", List.of(payer(admin.id, 1_700L)), participants);

        JsonNode balances = groupBalances(admin, groupId);
        assertThat(balanceOf(balances, admin.id).get("netBalanceMinor").asLong()).isEqualTo(1_600L);
        assertThat(balanceOf(balances, memberIds[16]).get("netBalanceMinor").asLong()).isEqualTo(-100L);

        // EXACT above the limit must fall back to GREEDY and report it truthfully
        MvcResult exactRequested = preview(admin, groupId, "EXACT");
        assertThat(status(exactRequested)).as(body(exactRequested)).isEqualTo(201);
        JsonNode plan = json(exactRequested);
        assertThat(plan.get("algorithm").asText()).isEqualTo("GREEDY");
        assertThat(plan.get("transfers").size()).isEqualTo(16);
        assertThat(plan.get("totalAmountMinor").asLong()).isEqualTo(1_600L);
        assertTransfersSettle(balances, plan.get("transfers"));

        // AUTO also uses greedy for 17 members
        MvcResult auto = preview(admin, groupId, "AUTO");
        assertThat(status(auto)).isEqualTo(201);
        assertThat(json(auto).get("algorithm").asText()).isEqualTo("GREEDY");
    }

    @Test
    void confirmRequiresPaymentMethodAndMembership() throws Exception {
        Account bala = register("Conf Bala");
        Account rahul = register("Conf Rahul");
        Account outsider = register("Conf Outsider");
        long groupId = createGroup(bala, "Confirm Group", "INR");
        addMember(bala, groupId, rahul);
        createExpense(bala, groupId, "Fuel", 4_000L, "EQUAL",
                List.of(payer(bala.id, 4_000L)), List.of(participant(bala.id), participant(rahul.id)));

        long settlementId = json(preview(bala, groupId, "AUTO")).get("id").asLong();

        // Missing payment method -> 400 validation error
        MvcResult noMethod = post("/api/settlements/" + settlementId + "/confirm", bala.token,
                Map.of("reference", "no method"), null);
        assertThat(status(noMethod)).isEqualTo(400);

        // Outsider cannot confirm and the plan stays PENDING
        MvcResult outsiderConfirm = post("/api/settlements/" + settlementId + "/confirm", outsider.token,
                Map.of("paymentMethod", "CASH"), null);
        assertThat(status(outsiderConfirm)).isEqualTo(403);
        assertThat(json(get("/api/groups/" + groupId + "/settlements", bala.token))
                .get(0).get("status").asText()).isEqualTo("PENDING");

        // Unknown settlement -> 404
        assertThat(status(post("/api/settlements/99999999/confirm", bala.token,
                Map.of("paymentMethod", "CASH"), null))).isEqualTo(404);
    }
}
