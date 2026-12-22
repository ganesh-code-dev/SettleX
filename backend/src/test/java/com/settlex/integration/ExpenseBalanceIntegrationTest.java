package com.settlex.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.settlex.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExpenseBalanceIntegrationTest extends IntegrationTestSupport {

    @Test
    void tripScenarioBalancesAreExact() throws Exception {
        Account bala = register("Bala");
        Account rahul = register("Rahul");
        Account kiran = register("Kiran");
        Account arjun = register("Arjun");
        long groupId = createGroup(bala, "Goa Trip", "INR");
        addMember(bala, groupId, rahul);
        addMember(bala, groupId, kiran);
        addMember(bala, groupId, arjun);

        List<Map<String, Object>> everyone = List.of(
                participant(bala.id), participant(rahul.id), participant(kiran.id), participant(arjun.id));
        createExpense(bala, groupId, "Accommodation", 300_000L, "EQUAL", List.of(payer(bala.id, 300_000L)), everyone);
        createExpense(rahul, groupId, "Food", 150_000L, "EQUAL", List.of(payer(rahul.id, 150_000L)), everyone);
        createExpense(kiran, groupId, "Transport", 100_000L, "EQUAL", List.of(payer(kiran.id, 100_000L)), everyone);

        JsonNode balances = groupBalances(bala, groupId);
        assertThat(balances.get("currency").asText()).isEqualTo("INR");
        assertThat(balances.get("totalExpenseMinor").asLong()).isEqualTo(550_000L);
        assertThat(balances.get("expenseCount").asLong()).isEqualTo(3L);
        // Total 5500.00 / 4 = 1375.00 = 137500 paise each (exact, no remainder)
        assertThat(balanceOf(balances, bala.id).get("paidMinor").asLong()).isEqualTo(300_000L);
        assertThat(balanceOf(balances, bala.id).get("shareMinor").asLong()).isEqualTo(137_500L);
        assertThat(balanceOf(balances, bala.id).get("netBalanceMinor").asLong()).isEqualTo(162_500L);
        assertThat(balanceOf(balances, bala.id).get("status").asText()).isEqualTo("IS_OWED");
        assertThat(balanceOf(balances, rahul.id).get("netBalanceMinor").asLong()).isEqualTo(12_500L);
        assertThat(balanceOf(balances, kiran.id).get("netBalanceMinor").asLong()).isEqualTo(-37_500L);
        assertThat(balanceOf(balances, kiran.id).get("status").asText()).isEqualTo("OWES");
        assertThat(balanceOf(balances, arjun.id).get("netBalanceMinor").asLong()).isEqualTo(-137_500L);
        assertThat(balances.get("totalOutstandingMinor").asLong()).isEqualTo(175_000L);

        // Group detail includes members and live balances
        JsonNode detail = json(get("/api/groups/" + groupId, arjun.token));
        assertThat(detail.get("memberCount").asInt()).isEqualTo(4);
        assertThat(detail.get("members").size()).isEqualTo(4);
        assertThat(detail.get("myRole").asText()).isEqualTo("MEMBER");
        assertThat(detail.get("balances").get("totalExpenseMinor").asLong()).isEqualTo(550_000L);
        assertThat(detail.get("pendingSettlementId").isNull()).isTrue();

        // Groups list shows the caller's balance in this group
        JsonNode groups = json(get("/api/groups", bala.token));
        JsonNode card = null;
        for (JsonNode group : groups) {
            if (group.get("id").asLong() == groupId) {
                card = group;
            }
        }
        assertThat(card).isNotNull();
        assertThat(card.get("myNetBalanceMinor").asLong()).isEqualTo(162_500L);
        assertThat(card.get("totalExpenseMinor").asLong()).isEqualTo(550_000L);
        assertThat(card.get("memberCount").asInt()).isEqualTo(4);
        assertThat(card.get("myRole").asText()).isEqualTo("ADMIN");
    }

    @Test
    void allSplittingMethodsComputeExactShares() throws Exception {
        Account a = register("Split Alice");
        Account b = register("Split Bob");
        Account c = register("Split Carol");
        long groupId = createGroup(a, "Splits Group", "INR");
        addMember(a, groupId, b);
        addMember(a, groupId, c);
        long u1 = a.id;
        long u2 = b.id;
        long u3 = c.id;

        // 1. EQUAL with odd paise: 100 / 3 = 34, 33, 33 for ascending user ids
        long eqId = createExpense(a, groupId, "Odd equal", 100L, "EQUAL",
                List.of(payer(u1, 100L)), List.of(participant(u1), participant(u2), participant(u3)));
        JsonNode eq = json(get("/api/expenses/" + eqId, a.token));
        assertThat(shareOf(eq, u1)).isEqualTo(34L);
        assertThat(shareOf(eq, u2)).isEqualTo(33L);
        assertThat(shareOf(eq, u3)).isEqualTo(33L);
        assertThat(sumShares(eq)).isEqualTo(100L);

        // 2. EXACT with two payers
        long exId = createExpense(a, groupId, "Exact", 10_000L, "EXACT",
                List.of(payer(u1, 6_000L), payer(u2, 4_000L)),
                List.of(exactParticipant(u1, 2_000L), exactParticipant(u2, 3_000L), exactParticipant(u3, 5_000L)));
        JsonNode ex = json(get("/api/expenses/" + exId, a.token));
        assertThat(ex.get("payers").size()).isEqualTo(2);
        assertThat(shareOf(ex, u1)).isEqualTo(2_000L);
        assertThat(shareOf(ex, u2)).isEqualTo(3_000L);
        assertThat(shareOf(ex, u3)).isEqualTo(5_000L);
        assertThat(sumShares(ex)).isEqualTo(10_000L);

        // 3. PERCENTAGE in basis points with remainders
        long pcId = createExpense(a, groupId, "Percent", 1_000L, "PERCENTAGE",
                List.of(payer(u1, 1_000L)),
                List.of(percentageParticipant(u1, 3333), percentageParticipant(u2, 3333), percentageParticipant(u3, 3334)));
        JsonNode pc = json(get("/api/expenses/" + pcId, a.token));
        assertThat(shareOf(pc, u1)).isEqualTo(333L);
        assertThat(shareOf(pc, u2)).isEqualTo(333L);
        assertThat(shareOf(pc, u3)).isEqualTo(334L);
        assertThat(sumShares(pc)).isEqualTo(1_000L);

        // 4. SHARES (custom units), input order deliberately unsorted
        long shId = createExpense(a, groupId, "Units", 6_000L, "SHARES",
                List.of(payer(u1, 6_000L)),
                List.of(sharesParticipant(u3, 3), sharesParticipant(u1, 1), sharesParticipant(u2, 2)));
        JsonNode sh = json(get("/api/expenses/" + shId, a.token));
        assertThat(shareOf(sh, u1)).isEqualTo(1_000L);
        assertThat(shareOf(sh, u2)).isEqualTo(2_000L);
        assertThat(shareOf(sh, u3)).isEqualTo(3_000L);
        assertThat(sumShares(sh)).isEqualTo(6_000L);

        // Aggregate balances over all four expenses
        // Paid: u1 = 100 + 6000 + 1000 + 6000 = 13100, u2 = 4000, u3 = 0
        // Shares: u1 = 34 + 2000 + 333 + 1000 = 3367, u2 = 33 + 3000 + 333 + 2000 = 5366,
        // u3 = 33 + 5000 + 334 + 3000 = 8367 (total 17100 = 100 + 10000 + 1000 + 6000)
        JsonNode balances = groupBalances(a, groupId);
        assertThat(balances.get("totalExpenseMinor").asLong()).isEqualTo(17_100L);
        assertThat(balanceOf(balances, u1).get("netBalanceMinor").asLong()).isEqualTo(9_733L);
        assertThat(balanceOf(balances, u2).get("netBalanceMinor").asLong()).isEqualTo(-1_366L);
        assertThat(balanceOf(balances, u3).get("netBalanceMinor").asLong()).isEqualTo(-8_367L);
        assertThat(balanceOf(balances, u3).get("status").asText()).isEqualTo("OWES");
    }

    @Test
    void invalidExpensesAreRejectedAndNeverStored() throws Exception {
        Account a = register("Val Admin");
        Account b = register("Val Member");
        Account outsider = register("Val Outsider");
        long groupId = createGroup(a, "Validation Group", "INR");
        addMember(a, groupId, b);
        long u1 = a.id;
        long u2 = b.id;
        long outsideId = outsider.id;
        String url = "/api/groups/" + groupId + "/expenses";

        // Payer contributions do not sum to the amount
        MvcResult badPayers = post(url, a.token, expenseRequest("Bad payers", 1000, "INR", "FOOD", "EQUAL",
                List.of(payer(u1, 900)), List.of(participant(u1))), null);
        assertThat(status(badPayers)).isEqualTo(422);
        assertThat(json(badPayers).get("code").asText()).isEqualTo("BUSINESS_RULE_VIOLATION");

        // Exact shares do not sum to the amount
        MvcResult badExact = post(url, a.token, expenseRequest("Bad exact", 1000, "INR", "FOOD", "EXACT",
                List.of(payer(u1, 1000)), List.of(exactParticipant(u1, 400), exactParticipant(u2, 500))), null);
        assertThat(status(badExact)).isEqualTo(422);

        // Percentages do not sum to 10000 basis points
        MvcResult badPercent = post(url, a.token, expenseRequest("Bad percent", 1000, "INR", "FOOD", "PERCENTAGE",
                List.of(payer(u1, 1000)), List.of(percentageParticipant(u1, 5000), percentageParticipant(u2, 4000))), null);
        assertThat(status(badPercent)).isEqualTo(422);

        // Participant is not a member
        MvcResult nonMember = post(url, a.token, expenseRequest("Outsider", 1000, "INR", "FOOD", "EQUAL",
                List.of(payer(u1, 1000)), List.of(participant(u1), participant(outsideId))), null);
        assertThat(status(nonMember)).isEqualTo(422);

        // Currency does not match the group currency
        MvcResult wrongCurrency = post(url, a.token, expenseRequest("Wrong currency", 1000, "USD", "FOOD", "EQUAL",
                List.of(payer(u1, 1000)), List.of(participant(u1))), null);
        assertThat(status(wrongCurrency)).isEqualTo(422);

        // Future date
        Map<String, Object> future = expenseRequest("Future", 1000, "INR", "FOOD", "EQUAL",
                List.of(payer(u1, 1000)), List.of(participant(u1)));
        future.put("expenseDate", LocalDate.now().plusDays(3).toString());
        assertThat(status(post(url, a.token, future, null))).isEqualTo(422);

        // Bean validation: negative amount, empty participants
        Map<String, Object> negative = expenseRequest("Negative", -50, "INR", "FOOD", "EQUAL",
                List.of(payer(u1, 1000)), List.of(participant(u1)));
        MvcResult negativeResult = post(url, a.token, negative, null);
        assertThat(status(negativeResult)).isEqualTo(400);
        assertThat(json(negativeResult).get("code").asText()).isEqualTo("VALIDATION_FAILED");

        Map<String, Object> noParticipants = expenseRequest("Nobody", 1000, "INR", "FOOD", "EQUAL",
                List.of(payer(u1, 1000)), List.of());
        assertThat(status(post(url, a.token, noParticipants, null))).isEqualTo(400);

        // Malformed enum value
        Map<String, Object> badEnum = expenseRequest("Bad enum", 1000, "INR", "FOOD", "EQUAL",
                List.of(payer(u1, 1000)), List.of(participant(u1)));
        badEnum.put("splitType", "SOMETHING_ELSE");
        assertThat(status(post(url, a.token, badEnum, null))).isEqualTo(400);

        // Nothing was stored and balances are unchanged
        JsonNode list = json(get(url, a.token));
        assertThat(list.get("totalElements").asLong()).isZero();
        assertThat(groupBalances(a, groupId).get("totalExpenseMinor").asLong()).isZero();
    }

    @Test
    void expenseListSupportsPaginationFilteringAndSorting() throws Exception {
        Account a = register("List Admin");
        Account b = register("List Member");
        long groupId = createGroup(a, "List Group", "INR");
        addMember(a, groupId, b);
        String url = "/api/groups/" + groupId + "/expenses";

        createExpense(a, groupId, "Pizza night", 90_000L, "EQUAL",
                List.of(payer(a.id, 90_000L)), List.of(participant(a.id), participant(b.id)));
        createExpense(a, groupId, "Cab ride", 30_000L, "SHARES",
                List.of(payer(a.id, 30_000L)), List.of(sharesParticipant(a.id, 1), sharesParticipant(b.id, 2)));
        Map<String, Object> old = expenseRequest("Train ticket", 20_000L, "INR", "TRANSPORT", "EQUAL",
                List.of(payer(b.id, 20_000L)), List.of(participant(a.id), participant(b.id)));
        old.put("expenseDate", LocalDate.now().minusDays(10).toString());
        assertThat(status(post(url, a.token, old, null))).isEqualTo(201);

        JsonNode page0 = json(get(url + "?page=0&size=2&sort=expenseDate&direction=desc", a.token));
        assertThat(page0.get("totalElements").asLong()).isEqualTo(3);
        assertThat(page0.get("totalPages").asInt()).isEqualTo(2);
        assertThat(page0.get("content").size()).isEqualTo(2);
        assertThat(page0.get("last").asBoolean()).isFalse();

        JsonNode page1 = json(get(url + "?page=1&size=2&sort=expenseDate&direction=desc", a.token));
        assertThat(page1.get("content").size()).isEqualTo(1);
        assertThat(page1.get("last").asBoolean()).isTrue();
        assertThat(page1.get("content").get(0).get("description").asText()).isEqualTo("Train ticket");

        // Category filter
        JsonNode transport = json(get(url + "?category=TRANSPORT", a.token));
        assertThat(transport.get("totalElements").asLong()).isEqualTo(1);
        assertThat(transport.get("content").get(0).get("description").asText()).isEqualTo("Train ticket");

        // Description search (case-insensitive)
        JsonNode search = json(get(url + "?q=cab", a.token));
        assertThat(search.get("totalElements").asLong()).isEqualTo(1);
        assertThat(search.get("content").get(0).get("description").asText()).isEqualTo("Cab ride");

        // Date range filter
        JsonNode recent = json(get(url + "?from=" + LocalDate.now().minusDays(1), a.token));
        assertThat(recent.get("totalElements").asLong()).isEqualTo(2);

        // Sort by amount ascending
        JsonNode byAmount = json(get(url + "?sort=amountMinor&direction=asc", a.token));
        assertThat(byAmount.get("content").get(0).get("amountMinor").asLong()).isEqualTo(20_000L);

        // Rejected sort property, direction and page size
        assertThat(status(get(url + "?sort=passwordHash", a.token))).isEqualTo(422);
        assertThat(status(get(url + "?direction=sideways", a.token))).isEqualTo(422);
        assertThat(status(get(url + "?size=500", a.token))).isEqualTo(400);
    }

    @Test
    void correctionReversalAndAuditHistory() throws Exception {
        Account admin = register("Corr Admin");
        Account creator = register("Corr Creator");
        Account other = register("Corr Other");
        long groupId = createGroup(admin, "Correction Group", "INR");
        addMember(admin, groupId, creator);
        addMember(admin, groupId, other);

        long expenseId = createExpense(creator, groupId, "Hotel", 100_000L, "EQUAL",
                List.of(payer(creator.id, 100_000L)),
                List.of(participant(creator.id), participant(admin.id), participant(other.id)));

        Map<String, Object> corrected = expenseRequest("Hotel (corrected)", 120_000L, "INR", "ACCOMMODATION", "EXACT",
                List.of(payer(creator.id, 120_000L)),
                List.of(exactParticipant(admin.id, 40_000L), exactParticipant(creator.id, 40_000L), exactParticipant(other.id, 40_000L)));
        corrected.put("correctionReason", "Forgot breakfast");

        // A plain member who is neither creator nor admin cannot correct or reverse
        MvcResult forbiddenUpdate = put("/api/expenses/" + expenseId, other.token, corrected, null);
        assertThat(status(forbiddenUpdate)).isEqualTo(403);
        assertThat(status(post("/api/expenses/" + expenseId + "/reverse", other.token, Map.of("reason", "nope"), null)))
                .isEqualTo(403);

        // Missing correction reason -> bean validation 400
        Map<String, Object> noReason = new LinkedHashMap<>(corrected);
        noReason.remove("correctionReason");
        assertThat(status(put("/api/expenses/" + expenseId, creator.token, noReason, null))).isEqualTo(400);

        // The creator corrects the expense
        MvcResult updated = put("/api/expenses/" + expenseId, creator.token, corrected, null);
        assertThat(status(updated)).as(body(updated)).isEqualTo(200);
        JsonNode expenseJson = json(updated);
        assertThat(expenseJson.get("amountMinor").asLong()).isEqualTo(120_000L);
        assertThat(expenseJson.get("revision").asInt()).isEqualTo(2);
        assertThat(expenseJson.get("splits").size()).isEqualTo(3);
        assertThat(expenseJson.get("payers").size()).isEqualTo(1);
        assertThat(sumShares(expenseJson)).isEqualTo(120_000L);

        JsonNode balances = groupBalances(admin, groupId);
        assertThat(balanceOf(balances, creator.id).get("netBalanceMinor").asLong()).isEqualTo(80_000L);
        assertThat(balanceOf(balances, admin.id).get("netBalanceMinor").asLong()).isEqualTo(-40_000L);
        assertThat(balanceOf(balances, other.id).get("netBalanceMinor").asLong()).isEqualTo(-40_000L);

        // An admin (not the creator) reverses the expense
        MvcResult reversed = post("/api/expenses/" + expenseId + "/reverse", admin.token,
                Map.of("reason", "Duplicate entry"), null);
        assertThat(status(reversed)).as(body(reversed)).isEqualTo(200);
        JsonNode reversedJson = json(reversed);
        assertThat(reversedJson.get("status").asText()).isEqualTo("REVERSED");
        assertThat(reversedJson.get("reversalReason").asText()).isEqualTo("Duplicate entry");
        assertThat(reversedJson.get("revision").asInt()).isEqualTo(3);

        // Reversed expense is excluded from balances
        JsonNode afterReverse = groupBalances(admin, groupId);
        assertThat(afterReverse.get("totalExpenseMinor").asLong()).isZero();
        assertThat(balanceOf(afterReverse, creator.id).get("netBalanceMinor").asLong()).isZero();

        // Reverse again -> 409; correct a reversed expense -> 422
        assertThat(status(post("/api/expenses/" + expenseId + "/reverse", admin.token, Map.of("reason", "Again"), null)))
                .isEqualTo(409);
        assertThat(status(put("/api/expenses/" + expenseId, creator.token, corrected, null))).isEqualTo(422);

        // Audit history (admin only) contains the full trail with snapshots
        MvcResult auditResult = get("/api/groups/" + groupId + "/audit-logs?page=0&size=50", admin.token);
        assertThat(status(auditResult)).isEqualTo(200);
        JsonNode audit = json(auditResult);
        List<String> actions = new ArrayList<>();
        audit.get("content").forEach(node -> actions.add(node.get("action").asText()));
        assertThat(actions).contains("GROUP_CREATED", "MEMBER_ADDED", "EXPENSE_CREATED",
                "EXPENSE_CORRECTED", "EXPENSE_REVERSED");

        JsonNode correctedLog = findAction(audit, "EXPENSE_CORRECTED");
        assertThat(correctedLog).isNotNull();
        assertThat(correctedLog.get("details").asText())
                .contains("Forgot breakfast", "\"before\"", "\"after\"", "correctionReason");
        assertThat(correctedLog.get("actorName").asText()).isEqualTo("Corr Creator");

        JsonNode reversedLog = findAction(audit, "EXPENSE_REVERSED");
        assertThat(reversedLog).isNotNull();
        assertThat(reversedLog.get("details").asText()).contains("Duplicate entry");
        assertThat(reversedLog.get("actorName").asText()).isEqualTo("Corr Admin");
    }

    @Test
    void membershipSafetyRules() throws Exception {
        Account admin = register("Mem Admin");
        Account member = register("Mem Member");
        Account fresh = register("Mem Fresh");
        long groupId = createGroup(admin, "Membership Group", "INR");
        addMember(admin, groupId, member);
        addMember(admin, groupId, fresh);

        // Duplicate membership -> 409 (unique constraint too)
        MvcResult duplicate = post("/api/groups/" + groupId + "/members", admin.token,
                Map.of("email", member.email), null);
        assertThat(status(duplicate)).isEqualTo(409);

        // Unknown email -> 404
        MvcResult unknown = post("/api/groups/" + groupId + "/members", admin.token,
                Map.of("email", "nobody@settlex.test"), null);
        assertThat(status(unknown)).isEqualTo(404);

        // Admin updates the group; whitespace is trimmed and blank description becomes null
        MvcResult renamed = put("/api/groups/" + groupId, admin.token,
                Map.of("name", "  Renamed Group  ", "description", ""), null);
        assertThat(status(renamed)).isEqualTo(200);
        assertThat(json(renamed).get("name").asText()).isEqualTo("Renamed Group");
        assertThat(json(renamed).get("description").isNull()).isTrue();

        // A member with an outstanding balance cannot be removed
        createExpense(admin, groupId, "Snacks", 30_000L, "EQUAL",
                List.of(payer(admin.id, 30_000L)), List.of(participant(admin.id), participant(member.id)));
        MvcResult removeBlocked = delete("/api/groups/" + groupId + "/members/" + member.id, admin.token);
        assertThat(status(removeBlocked)).isEqualTo(422);
        assertThat(json(removeBlocked).get("message").asText()).contains("outstanding balance");

        // A zero-balance member can be removed
        MvcResult removeOk = delete("/api/groups/" + groupId + "/members/" + fresh.id, admin.token);
        assertThat(status(removeOk)).isEqualTo(204);
        JsonNode detail = json(get("/api/groups/" + groupId, admin.token));
        assertThat(detail.get("memberCount").asInt()).isEqualTo(2);
        for (JsonNode memberNode : detail.get("members")) {
            assertThat(memberNode.get("userId").asLong()).isNotEqualTo(fresh.id);
        }

        // The last admin cannot be removed
        MvcResult removeAdmin = delete("/api/groups/" + groupId + "/members/" + admin.id, admin.token);
        assertThat(status(removeAdmin)).isEqualTo(422);
        assertThat(json(removeAdmin).get("message").asText()).contains("last group admin");

        // Removing someone who is not a member -> 404
        assertThat(status(delete("/api/groups/" + groupId + "/members/" + fresh.id, admin.token))).isEqualTo(404);
    }

    @Test
    void groupsWithDifferentCurrenciesStaySeparate() throws Exception {
        Account a = register("Usd Admin");
        Account b = register("Usd Member");
        long groupId = createGroup(a, "USD Group", "USD");
        addMember(a, groupId, b);

        MvcResult wrongCurrency = post("/api/groups/" + groupId + "/expenses", a.token,
                expenseRequest("Wrong", 1000, "INR", "FOOD", "EQUAL",
                        List.of(payer(a.id, 1000)), List.of(participant(a.id))), null);
        assertThat(status(wrongCurrency)).isEqualTo(422);

        MvcResult ok = post("/api/groups/" + groupId + "/expenses", a.token,
                expenseRequest("Correct", 1000, "USD", "FOOD", "EQUAL",
                        List.of(payer(a.id, 1000)), List.of(participant(a.id), participant(b.id))), null);
        assertThat(status(ok)).as(body(ok)).isEqualTo(201);

        JsonNode balances = groupBalances(a, groupId);
        assertThat(balances.get("currency").asText()).isEqualTo("USD");
        assertThat(balanceOf(balances, a.id).get("netBalanceMinor").asLong()).isEqualTo(500L);
        assertThat(balanceOf(balances, b.id).get("netBalanceMinor").asLong()).isEqualTo(-500L);
    }

    private long shareOf(JsonNode expense, long userId) {
        for (JsonNode split : expense.get("splits")) {
            if (split.get("userId").asLong() == userId) {
                return split.get("shareMinor").asLong();
            }
        }
        throw new AssertionError("No split for user " + userId);
    }

    private long sumShares(JsonNode expense) {
        long sum = 0L;
        for (JsonNode split : expense.get("splits")) {
            sum += split.get("shareMinor").asLong();
        }
        return sum;
    }

    private JsonNode findAction(JsonNode auditPage, String action) {
        for (JsonNode node : auditPage.get("content")) {
            if (node.get("action").asText().equals(action)) {
                return node;
            }
        }
        return null;
    }
}
