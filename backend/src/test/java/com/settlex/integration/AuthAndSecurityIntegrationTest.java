package com.settlex.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.settlex.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuthAndSecurityIntegrationTest extends IntegrationTestSupport {

    @Test
    void registerLoginProfileAndLogoutFlow() throws Exception {
        String email = uniqueEmail("bala");
        MvcResult register = post("/api/auth/register", null,
                Map.of("name", "Bala", "email", email, "password", PASSWORD), null);
        assertThat(status(register)).as(body(register)).isEqualTo(201);
        JsonNode reg = json(register);
        assertThat(reg.get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(reg.get("accessToken").asText()).isNotBlank();
        assertThat(reg.get("expiresInSeconds").asLong()).isPositive();
        assertThat(reg.get("user").get("email").asText()).isEqualTo(email);
        assertThat(reg.get("user").get("role").asText()).isEqualTo("USER");
        assertThat(reg.toString()).doesNotContain(PASSWORD).doesNotContain("passwordHash");

        // Duplicate email (case-insensitive) -> 409
        MvcResult duplicate = post("/api/auth/register", null,
                Map.of("name", "Bala", "email", email.toUpperCase(), "password", PASSWORD), null);
        assertThat(status(duplicate)).isEqualTo(409);
        assertThat(json(duplicate).get("code").asText()).isEqualTo("CONFLICT");

        // Wrong password -> 401, same generic message
        MvcResult wrong = post("/api/auth/login", null, Map.of("email", email, "password", "Wr0ng!Pass99"), null);
        assertThat(status(wrong)).isEqualTo(401);

        // Login works with different letter case in the email
        MvcResult login = post("/api/auth/login", null, Map.of("email", email.toUpperCase(), "password", PASSWORD), null);
        assertThat(status(login)).isEqualTo(200);
        String token = json(login).get("accessToken").asText();

        MvcResult me = get("/api/users/me", token);
        assertThat(status(me)).isEqualTo(200);
        assertThat(json(me).get("email").asText()).isEqualTo(email);

        MvcResult update = put("/api/users/me", token, Map.of("name", "Bala G", "currency", "USD"), null);
        assertThat(status(update)).isEqualTo(200);
        assertThat(json(update).get("name").asText()).isEqualTo("Bala G");
        assertThat(json(update).get("currency").asText()).isEqualTo("USD");

        MvcResult badCurrency = put("/api/users/me", token, Map.of("name", "Bala G", "currency", "rupee"), null);
        assertThat(status(badCurrency)).isEqualTo(400);

        // Logout revokes the token via its jti
        MvcResult logout = post("/api/auth/logout", token, null, null);
        assertThat(status(logout)).isEqualTo(200);
        MvcResult afterLogout = get("/api/users/me", token);
        assertThat(status(afterLogout)).isEqualTo(401);
        assertThat(json(afterLogout).get("code").asText()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void registrationValidationRejectsWeakInput() throws Exception {
        MvcResult weak = post("/api/auth/register", null,
                Map.of("name", "A", "email", "not-an-email", "password", "weak"), null);
        assertThat(status(weak)).isEqualTo(400);
        JsonNode error = json(weak);
        assertThat(error.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(error.get("fieldErrors").size()).isGreaterThanOrEqualTo(3);
        assertThat(error.toString()).doesNotContain("weak");
    }

    @Test
    void protectedEndpointsRequireValidToken() throws Exception {
        assertThat(status(get("/api/users/me", null))).isEqualTo(401);
        assertThat(status(get("/api/groups", "garbage.token.value"))).isEqualTo(401);
        assertThat(status(get("/api/users/me", "garbage.token.value"))).isEqualTo(401);
        // Public endpoints remain open: health works, register validates input instead of returning 401
        assertThat(status(get("/actuator/health", null))).isEqualTo(200);
        MvcResult badRegister = post("/api/auth/register", null,
                Map.of("name", "X", "email", "bad", "password", "x"), null);
        assertThat(status(badRegister)).isEqualTo(400);
    }

    @Test
    void rbacAndGroupIsolation() throws Exception {
        Account admin = register("Rbac Admin");
        Account member = register("Rbac Member");
        Account outsider = register("Rbac Outsider");
        long groupId = createGroup(admin, "RBAC Group", "INR");
        addMember(admin, groupId, member);

        // Creator is promoted to GROUP_ADMIN; plain members stay USER
        assertThat(json(get("/api/users/me", admin.token)).get("role").asText()).isEqualTo("GROUP_ADMIN");
        assertThat(json(get("/api/users/me", member.token)).get("role").asText()).isEqualTo("USER");

        // Member can read the group, but cannot manage it
        assertThat(status(get("/api/groups/" + groupId, member.token))).isEqualTo(200);
        MvcResult memberUpdate = put("/api/groups/" + groupId, member.token,
                Map.of("name", "Hacked", "description", "x"), null);
        assertThat(status(memberUpdate)).isEqualTo(403);
        MvcResult memberAdd = post("/api/groups/" + groupId + "/members", member.token,
                Map.of("email", outsider.email), null);
        assertThat(status(memberAdd)).isEqualTo(403);
        MvcResult memberRemove = delete("/api/groups/" + groupId + "/members/" + admin.id, member.token);
        assertThat(status(memberRemove)).isEqualTo(403);
        assertThat(status(get("/api/groups/" + groupId + "/audit-logs", member.token))).isEqualTo(403);

        // Outsider cannot read or write anything in the group
        assertThat(status(get("/api/groups/" + groupId, outsider.token))).isEqualTo(403);
        assertThat(status(get("/api/groups/" + groupId + "/balances", outsider.token))).isEqualTo(403);
        assertThat(status(get("/api/groups/" + groupId + "/expenses", outsider.token))).isEqualTo(403);
        assertThat(status(get("/api/groups/" + groupId + "/analytics", outsider.token))).isEqualTo(403);
        assertThat(status(get("/api/groups/" + groupId + "/settlements", outsider.token))).isEqualTo(403);
        MvcResult outsiderExpense = post("/api/groups/" + groupId + "/expenses", outsider.token,
                expenseRequest("Sneaky", 1000, "INR", "FOOD", "EQUAL",
                        List.of(payer(outsider.id, 1000)), List.of(participant(outsider.id))), null);
        assertThat(status(outsiderExpense)).isEqualTo(403);
        assertThat(status(preview(outsider, groupId, "AUTO"))).isEqualTo(403);

        // Outsider also cannot read an expense of the group directly
        long expenseId = createExpense(admin, groupId, "Lunch", 1000, "EQUAL",
                List.of(payer(admin.id, 1000)), List.of(participant(admin.id), participant(member.id)));
        assertThat(status(get("/api/expenses/" + expenseId, outsider.token))).isEqualTo(403);
        assertThat(status(get("/api/expenses/" + expenseId, member.token))).isEqualTo(200);

        // Unknown group -> 404
        assertThat(status(get("/api/groups/99999999", admin.token))).isEqualTo(404);
    }
}
