package com.settlex.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Base class for full-stack integration tests: real Spring context, real Spring Security,
 * real Flyway schema on H2 (PostgreSQL mode), real controllers and services.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestSupport {

    protected static final String PASSWORD = "Str0ng!Pass1";

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @BeforeEach
    void baseSetUp() {
        // Keeps each test independent of cached read models.
    }

    /** Simple value holder with public fields so tests can read {@code account.token} directly. */
    protected static final class Account {
        public final long id;
        public final String email;
        public final String name;
        public final String token;

        protected Account(long id, String email, String name, String token) {
            this.id = id;
            this.email = email;
            this.name = name;
            this.token = token;
        }
    }

    protected String uniqueEmail(String prefix) {
        String safePrefix = prefix.toLowerCase().replaceAll("[^a-z0-9]", "");
        return safePrefix + "." + UUID.randomUUID().toString().substring(0, 8) + "@settlex.test";
    }

    protected Account register(String name) throws Exception {
        String email = uniqueEmail(name);
        MvcResult result = post("/api/auth/register", null,
                Map.of("name", name, "email", email, "password", PASSWORD), null);
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        JsonNode json = json(result);
        return new Account(json.get("user").get("id").asLong(), email, name, json.get("accessToken").asText());
    }

    protected MvcResult get(String path, String token) throws Exception {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.get(path);
        return perform(builder, token);
    }

    protected MvcResult post(String path, String token, Object requestBody, String idempotencyKey) throws Exception {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON);
        if (requestBody != null) {
            builder.content(objectMapper.writeValueAsString(requestBody));
        }
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        return perform(builder, token);
    }

    protected MvcResult put(String path, String token, Object requestBody, String idempotencyKey) throws Exception {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.put(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestBody));
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        return perform(builder, token);
    }

    protected MvcResult delete(String path, String token) throws Exception {
        return perform(MockMvcRequestBuilders.delete(path), token);
    }

    private MvcResult perform(MockHttpServletRequestBuilder builder, String token) throws Exception {
        if (token != null) {
            builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(builder).andReturn();
    }

    protected JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(body(result));
    }

    protected String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    protected int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    protected long createGroup(Account admin, String name, String currency) throws Exception {
        MvcResult result = post("/api/groups", admin.token,
                Map.of("name", name, "description", "Integration test group", "currency", currency), null);
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        return json(result).get("id").asLong();
    }

    protected void addMember(Account admin, long groupId, Account member) throws Exception {
        MvcResult result = post("/api/groups/" + groupId + "/members", admin.token,
                Map.of("email", member.email), null);
        assertThat(status(result)).as(body(result)).isEqualTo(201);
    }

    protected Map<String, Object> payer(long userId, long amountMinor) {
        Map<String, Object> payer = new LinkedHashMap<>();
        payer.put("userId", userId);
        payer.put("amountMinor", amountMinor);
        return payer;
    }

    protected Map<String, Object> participant(long userId) {
        Map<String, Object> participant = new LinkedHashMap<>();
        participant.put("userId", userId);
        return participant;
    }

    protected Map<String, Object> exactParticipant(long userId, long amountMinor) {
        Map<String, Object> participant = new LinkedHashMap<>();
        participant.put("userId", userId);
        participant.put("amountMinor", amountMinor);
        return participant;
    }

    protected Map<String, Object> percentageParticipant(long userId, int basisPoints) {
        Map<String, Object> participant = new LinkedHashMap<>();
        participant.put("userId", userId);
        participant.put("percentageBp", basisPoints);
        return participant;
    }

    protected Map<String, Object> sharesParticipant(long userId, int units) {
        Map<String, Object> participant = new LinkedHashMap<>();
        participant.put("userId", userId);
        participant.put("sharesUnits", units);
        return participant;
    }

    protected Map<String, Object> expenseRequest(String description, long amountMinor, String currency,
                                                 String category, String splitType,
                                                 List<Map<String, Object>> payers,
                                                 List<Map<String, Object>> participants) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("description", description);
        request.put("amountMinor", amountMinor);
        request.put("currency", currency);
        request.put("category", category);
        request.put("expenseDate", LocalDate.now().toString());
        request.put("splitType", splitType);
        request.put("payers", payers);
        request.put("participants", participants);
        return request;
    }

    protected long createExpense(Account actor, long groupId, String description, long amountMinor,
                                 String splitType, List<Map<String, Object>> payers,
                                 List<Map<String, Object>> participants) throws Exception {
        MvcResult result = post("/api/groups/" + groupId + "/expenses", actor.token,
                expenseRequest(description, amountMinor, "INR", "FOOD", splitType, payers, participants), null);
        assertThat(status(result)).as(body(result)).isEqualTo(201);
        return json(result).get("id").asLong();
    }

    protected MvcResult preview(Account actor, long groupId, String algorithm) throws Exception {
        return post("/api/groups/" + groupId + "/settlements/preview", actor.token,
                Map.of("algorithm", algorithm), null);
    }

    protected JsonNode groupBalances(Account actor, long groupId) throws Exception {
        MvcResult result = get("/api/groups/" + groupId + "/balances", actor.token);
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        return json(result);
    }

    protected JsonNode balanceOf(JsonNode balancesJson, long userId) {
        for (JsonNode balance : balancesJson.get("balances")) {
            if (balance.get("userId").asLong() == userId) {
                return balance;
            }
        }
        throw new AssertionError("No balance for user " + userId);
    }

    /**
     * Applies the suggested transfers to the current net balances and asserts that every
     * balance becomes exactly zero (value is conserved, every creditor and debtor is settled).
     */
    protected void assertTransfersSettle(JsonNode balancesJson, JsonNode transfersJson) {
        Map<Long, Long> remaining = new HashMap<>();
        for (JsonNode balance : balancesJson.get("balances")) {
            remaining.put(balance.get("userId").asLong(), balance.get("netBalanceMinor").asLong());
        }
        long totalDebt = remaining.values().stream().filter(v -> v < 0).mapToLong(v -> -v).sum();
        long totalTransferred = 0L;
        for (JsonNode transfer : transfersJson) {
            long amount = transfer.get("amountMinor").asLong();
            long from = transfer.get("fromUserId").asLong();
            long to = transfer.get("toUserId").asLong();
            assertThat(amount).isPositive();
            assertThat(from).isNotEqualTo(to);
            remaining.merge(from, amount, Long::sum);
            remaining.merge(to, -amount, Long::sum);
            totalTransferred += amount;
        }
        remaining.forEach((userId, left) ->
                assertThat(left).as("remaining balance of user %s", userId).isZero());
        assertThat(totalTransferred).isGreaterThanOrEqualTo(totalDebt);
    }
}
