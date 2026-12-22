package com.settlex.security;

import com.settlex.entity.Role;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-key-that-is-at-least-32-bytes-long-0123456789";
    private static final String OTHER_SECRET = "another-unit-test-secret-key-at-least-32-bytes-long-9876543210";

    private final JwtService jwtService = new JwtService(SECRET, 3600, "settlex");
    private final SecurityUser user = new SecurityUser(42L, "Bala", "bala@settlex.test", "hash", Role.GROUP_ADMIN);

    @Test
    void issuesAndParsesToken() {
        JwtService.IssuedToken issued = jwtService.issue(user);

        assertThat(issued.token()).isNotBlank();
        assertThat(issued.expiresInSeconds()).isEqualTo(3600);
        assertThat(issued.jti()).isNotBlank();

        JwtService.ParsedToken parsed = jwtService.parse(issued.token());
        assertThat(parsed.userId()).isEqualTo(42L);
        assertThat(parsed.jti()).isEqualTo(issued.jti());
        assertThat(parsed.email()).isEqualTo("bala@settlex.test");
        assertThat(parsed.role()).isEqualTo("GROUP_ADMIN");
        assertThat(parsed.expiresAt()).isAfter(java.time.Instant.now());
    }

    @Test
    void differentTokensForSameUserHaveDifferentJti() {
        JwtService.IssuedToken first = jwtService.issue(user);
        JwtService.IssuedToken second = jwtService.issue(user);

        assertThat(first.jti()).isNotEqualTo(second.jti());
    }

    @Test
    void rejectsTamperedToken() {
        String token = jwtService.issue(user).token();
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("A") ? "BB" : "AA");

        assertThatThrownBy(() -> jwtService.parse(tampered)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> jwtService.parse("not-a-jwt")).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenSignedWithAnotherSecret() {
        JwtService other = new JwtService(OTHER_SECRET, 3600, "settlex");
        String foreignToken = other.issue(user).token();

        assertThatThrownBy(() -> jwtService.parse(foreignToken)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenFromAnotherIssuer() {
        JwtService otherIssuer = new JwtService(SECRET, 3600, "another-app");
        String foreignToken = otherIssuer.issue(user).token();

        assertThatThrownBy(() -> jwtService.parse(foreignToken)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsExpiredToken() throws InterruptedException {
        JwtService shortLived = new JwtService(SECRET, 1, "settlex");
        String token = shortLived.issue(user).token();
        Thread.sleep(1100);

        assertThatThrownBy(() -> shortLived.parse(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void refusesWeakSecretAndNonPositiveTtl() {
        assertThatThrownBy(() -> new JwtService("too-short", 3600, "settlex"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> new JwtService(SECRET, 0, "settlex"))
                .isInstanceOf(IllegalStateException.class);
    }
}
