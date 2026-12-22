package com.settlex.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.settlex.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class IdempotencyAndConcurrencyIntegrationTest extends IntegrationTestSupport {

    @Test
    void expenseCreationIsIdempotentWithSameKey() throws Exception {
        Account admin = register("Idem Admin");
        Account member = register("Idem Member");
        long groupId = createGroup(admin, "Idempotency Group", "INR");
        addMember(admin, groupId, member);
        String url = "/api/groups/" + groupId + "/expenses";
        Map<String, Object> request = expenseRequest("Coffee", 6_000L, "INR", "FOOD", "EQUAL",
                List.of(payer(admin.id, 6_000L)), List.of(participant(admin.id), participant(member.id)));
        String key = UUID.randomUUID().toString();

        MvcResult first = post(url, admin.token, request, key);
        assertThat(status(first)).as(body(first)).isEqualTo(201);
        assertThat(first.getResponse().getHeader("X-Idempotent-Replayed")).isEqualTo("false");
        long firstId = json(first).get("id").asLong();

        // Same key + same payload: stored response is replayed, the action does not run again
        MvcResult second = post(url, admin.token, request, key);
        assertThat(status(second)).as(body(second)).isEqualTo(201);
        assertThat(second.getResponse().getHeader("X-Idempotent-Replayed")).isEqualTo("true");
        assertThat(json(second).get("id").asLong()).isEqualTo(firstId);

        JsonNode list = json(get(url, admin.token));
        assertThat(list.get("totalElements").asLong()).isEqualTo(1);

        // Same key + different payload: rejected
        Map<String, Object> different = expenseRequest("Coffee (changed)", 7_000L, "INR", "FOOD", "EQUAL",
                List.of(payer(admin.id, 7_000L)), List.of(participant(admin.id), participant(member.id)));
        MvcResult mismatch = post(url, admin.token, different, key);
        assertThat(status(mismatch)).isEqualTo(422);
        assertThat(json(mismatch).get("message").asText()).contains("Idempotency-Key");

        // The same key can be used by another user independently
        Account other = register("Idem Other");
        long otherGroup = createGroup(other, "Other Idem Group", "INR");
        MvcResult otherResult = post("/api/groups/" + otherGroup + "/expenses", other.token,
                expenseRequest("Coffee", 2_000L, "INR", "FOOD", "EQUAL",
                        List.of(payer(other.id, 2_000L)), List.of(participant(other.id))), key);
        assertThat(status(otherResult)).as(body(otherResult)).isEqualTo(201);
    }

    @Test
    void keyIsReleasedWhenTheBusinessActionFails() throws Exception {
        Account admin = register("Rel Admin");
        long groupId = createGroup(admin, "Release Group", "INR");
        String url = "/api/groups/" + groupId + "/expenses";
        String key = UUID.randomUUID().toString();

        // Invalid request (payer sum mismatch) fails with 422
        Map<String, Object> invalid = expenseRequest("Broken", 5_000L, "INR", "FOOD", "EQUAL",
                List.of(payer(admin.id, 4_000L)), List.of(participant(admin.id)));
        MvcResult failed = post(url, admin.token, invalid, key);
        assertThat(status(failed)).isEqualTo(422);

        // The same key now works with a corrected payload because the reservation was released
        Map<String, Object> valid = expenseRequest("Fixed", 5_000L, "INR", "FOOD", "EQUAL",
                List.of(payer(admin.id, 5_000L)), List.of(participant(admin.id)));
        MvcResult retried = post(url, admin.token, valid, key);
        assertThat(status(retried)).as(body(retried)).isEqualTo(201);
        assertThat(retried.getResponse().getHeader("X-Idempotent-Replayed")).isEqualTo("false");
        assertThat(json(get(url, admin.token)).get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void concurrentRequestsWithSameKeyCreateOnlyOneExpense() throws Exception {
        Account admin = register("Race Admin");
        Account member = register("Race Member");
        long groupId = createGroup(admin, "Race Group", "INR");
        addMember(admin, groupId, member);
        String url = "/api/groups/" + groupId + "/expenses";
        Map<String, Object> request = expenseRequest("Concurrent dinner", 10_000L, "INR", "FOOD", "EQUAL",
                List.of(payer(admin.id, 10_000L)), List.of(participant(admin.id), participant(member.id)));
        String key = UUID.randomUUID().toString();

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return post(url, admin.token, request, key);
                }));
            }
            start.countDown();
            List<Long> ids = new ArrayList<>();
            int created = 0;
            for (Future<MvcResult> future : futures) {
                MvcResult result = future.get(30, TimeUnit.SECONDS);
                int status = status(result);
                assertThat(status).as(body(result)).isIn(201, 409);
                if (status == 201) {
                    created++;
                    ids.add(json(result).get("id").asLong());
                }
            }
            // Every successful response refers to the same single expense
            assertThat(created).isGreaterThanOrEqualTo(1);
            assertThat(ids.stream().distinct().count()).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }

        // Exactly one expense row exists
        JsonNode list = json(get(url, admin.token));
        assertThat(list.get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void concurrentConfirmOfTheSameSettlementSucceedsOnce() throws Exception {
        Account admin = register("Confirm Admin");
        Account member = register("Confirm Member");
        long groupId = createGroup(admin, "Confirm Race Group", "INR");
        addMember(admin, groupId, member);
        createExpense(admin, groupId, "Hotel", 20_000L, "EQUAL",
                List.of(payer(admin.id, 20_000L)), List.of(participant(admin.id), participant(member.id)));

        MvcResult previewResult = preview(admin, groupId, "AUTO");
        assertThat(status(previewResult)).isEqualTo(201);
        long settlementId = json(previewResult).get("id").asLong();

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                String token = i % 2 == 0 ? admin.token : member.token;
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return post("/api/settlements/" + settlementId + "/confirm", token,
                            Map.of("paymentMethod", "CASH"), null);
                }));
            }
            start.countDown();
            int success = 0;
            int conflict = 0;
            for (Future<MvcResult> future : futures) {
                MvcResult result = future.get(30, TimeUnit.SECONDS);
                int status = status(result);
                assertThat(status).as(body(result)).isIn(200, 409);
                if (status == 200) {
                    success++;
                } else {
                    conflict++;
                }
            }
            assertThat(success).isEqualTo(1);
            assertThat(conflict).isEqualTo(threads - 1);
        } finally {
            pool.shutdownNow();
        }

        JsonNode history = json(get("/api/groups/" + groupId + "/settlements", admin.token));
        JsonNode settlement = null;
        for (JsonNode item : history) {
            if (item.get("id").asLong() == settlementId) {
                settlement = item;
            }
        }
        assertThat(settlement).isNotNull();
        assertThat(settlement.get("status").asText()).isEqualTo("CONFIRMED");
        // One payment record per transfer, no duplicates
        assertThat(settlement.get("paymentRecords").size()).isEqualTo(settlement.get("transferCount").asInt());
    }

    @Test
    void confirmIsIdempotentWithSameKey() throws Exception {
        Account admin = register("IdemConf Admin");
        Account member = register("IdemConf Member");
        long groupId = createGroup(admin, "Idem Confirm Group", "INR");
        addMember(admin, groupId, member);
        createExpense(admin, groupId, "Tickets", 8_000L, "EQUAL",
                List.of(payer(admin.id, 8_000L)), List.of(participant(admin.id), participant(member.id)));
        long settlementId = json(preview(admin, groupId, "AUTO")).get("id").asLong();
        String key = UUID.randomUUID().toString();

        MvcResult first = post("/api/settlements/" + settlementId + "/confirm", admin.token,
                Map.of("paymentMethod", "UPI", "reference", "TXN-1"), key);
        assertThat(status(first)).as(body(first)).isEqualTo(200);
        assertThat(first.getResponse().getHeader("X-Idempotent-Replayed")).isEqualTo("false");

        // Retry with the same key returns the stored confirmation instead of a 409
        MvcResult retry = post("/api/settlements/" + settlementId + "/confirm", admin.token,
                Map.of("paymentMethod", "UPI", "reference", "TXN-1"), key);
        assertThat(status(retry)).as(body(retry)).isEqualTo(200);
        assertThat(retry.getResponse().getHeader("X-Idempotent-Replayed")).isEqualTo("true");
        assertThat(json(retry).get("id").asLong()).isEqualTo(settlementId);
        assertThat(json(retry).get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(json(retry).get("paymentRecords").size()).isEqualTo(1);

        // Without the key, a second confirm is a conflict
        MvcResult noKey = post("/api/settlements/" + settlementId + "/confirm", admin.token,
                Map.of("paymentMethod", "UPI"), null);
        assertThat(status(noKey)).isEqualTo(409);
    }

    @Test
    void concurrentExpenseCorrectionsUseOptimisticLocking() throws Exception {
        Account admin = register("OptLock Admin");
        Account member = register("OptLock Member");
        long groupId = createGroup(admin, "OptLock Group", "INR");
        addMember(admin, groupId, member);
        long expenseId = createExpense(admin, groupId, "Original", 10_000L, "EQUAL",
                List.of(payer(admin.id, 10_000L)), List.of(participant(admin.id), participant(member.id)));

        Map<String, Object> correctionA = expenseRequest("Correction A", 11_000L, "INR", "FOOD", "EQUAL",
                List.of(payer(admin.id, 11_000L)), List.of(participant(admin.id), participant(member.id)));
        correctionA.put("correctionReason", "Correction A");
        Map<String, Object> correctionB = expenseRequest("Correction B", 12_000L, "INR", "FOOD", "EQUAL",
                List.of(payer(admin.id, 12_000L)), List.of(participant(admin.id), participant(member.id)));
        correctionB.put("correctionReason", "Correction B");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<MvcResult> first = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return put("/api/expenses/" + expenseId, admin.token, correctionA, null);
            });
            Future<MvcResult> second = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return put("/api/expenses/" + expenseId, admin.token, correctionB, null);
            });
            start.countDown();
            MvcResult resultA = first.get(30, TimeUnit.SECONDS);
            MvcResult resultB = second.get(30, TimeUnit.SECONDS);

            int statusA = status(resultA);
            int statusB = status(resultB);
            assertThat(statusA).as(body(resultA)).isIn(200, 409);
            assertThat(statusB).as(body(resultB)).isIn(200, 409);
            // At least one correction succeeds; a concurrent loser gets 409 (stale version)
            assertThat(List.of(statusA, statusB)).contains(200);
        } finally {
            pool.shutdownNow();
        }

        // Final state is consistent: one active version, balances match the winning correction
        JsonNode expense = json(get("/api/expenses/" + expenseId, admin.token));
        assertThat(expense.get("status").asText()).isEqualTo("ACTIVE");
        long amount = expense.get("amountMinor").asLong();
        assertThat(amount).isIn(11_000L, 12_000L);
        assertThat(expense.get("revision").asInt()).isEqualTo(2);

        JsonNode balances = groupBalances(admin, groupId);
        assertThat(balances.get("totalExpenseMinor").asLong()).isEqualTo(amount);
        long net = balanceOf(balances, admin.id).get("netBalanceMinor").asLong() + balanceOf(balances, member.id).get("netBalanceMinor").asLong();
        assertThat(net).isZero();

        // Audit log has exactly one EXPENSE_CORRECTED entry for the winning request
        JsonNode audit = json(get("/api/groups/" + groupId + "/audit-logs?page=0&size=50", admin.token));
        int corrected = 0;
        for (JsonNode entry : audit.get("content")) {
            if (entry.get("action").asText().equals("EXPENSE_CORRECTED")) {
                corrected++;
            }
        }
        assertThat(corrected).isEqualTo(1);
    }
}
