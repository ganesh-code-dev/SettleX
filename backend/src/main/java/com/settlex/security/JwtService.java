package com.settlex.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and verifies HMAC-SHA256 access tokens.
 * Every token carries a unique jti (token id) so a single token can be revoked on logout.
 */
@Service
public class JwtService {

    private final SecretKey key;
    private final long ttlSeconds;
    private final String issuer;

    public JwtService(@Value("${settlex.jwt.secret}") String secret,
                      @Value("${settlex.jwt.access-token-ttl-seconds:3600}") long ttlSeconds,
                      @Value("${settlex.jwt.issuer:settlex}") String issuer) {
        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException("settlex.jwt.secret must be at least 32 bytes long for HS256");
        }
        if (ttlSeconds <= 0) {
            throw new IllegalStateException("settlex.jwt.access-token-ttl-seconds must be positive");
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.ttlSeconds = ttlSeconds;
        this.issuer = issuer;
    }

    public IssuedToken issue(SecurityUser user) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlSeconds);
        String jti = UUID.randomUUID().toString();
        String token = Jwts.builder()
                .id(jti)
                .subject(String.valueOf(user.getId()))
                .issuer(issuer)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .claim("email", user.getUsername())
                .claim("role", user.getRole().name())
                .signWith(key)
                .compact();
        return new IssuedToken(token, jti, expiresAt, ttlSeconds);
    }

    /**
     * Verifies signature, issuer and expiry.
     *
     * @throws JwtException if the token is invalid, expired or tampered with
     */
    public ParsedToken parse(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(issuer)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        Long userId;
        try {
            userId = Long.valueOf(claims.getSubject());
        } catch (NumberFormatException ex) {
            throw new JwtException("Token subject is not a valid user id");
        }
        return new ParsedToken(userId, claims.getId(), claims.get("email", String.class),
                claims.get("role", String.class), claims.getExpiration().toInstant());
    }

    public long ttlSeconds() {
        return ttlSeconds;
    }

    public record IssuedToken(String token, String jti, Instant expiresAt, long expiresInSeconds) {
    }

    public record ParsedToken(Long userId, String jti, String email, String role, Instant expiresAt) {
    }
}
