package com.settlex.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logout strategy: the jti of a logged-out token is stored until the token expires.
 * Redis is used when enabled; if Redis is disabled or unavailable, a bounded local map
 * is used instead, so logout always works.
 */
@Service
public class TokenBlacklistService {

    private static final Logger log = LoggerFactory.getLogger(TokenBlacklistService.class);
    private static final String KEY_PREFIX = "settlex:jwt:blacklist:";

    private final boolean redisEnabled;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ConcurrentHashMap<String, Instant> localBlacklist = new ConcurrentHashMap<>();

    public TokenBlacklistService(@Value("${settlex.cache.redis-enabled:true}") boolean redisEnabled,
                                 ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.redisEnabled = redisEnabled;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    public void blacklist(String jti, Instant expiresAt) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        Duration ttl = Duration.between(Instant.now(), expiresAt);
        if (ttl.isNegative() || ttl.isZero()) {
            return;
        }
        if (redisEnabled) {
            try {
                StringRedisTemplate template = redisTemplateProvider.getIfAvailable();
                if (template != null) {
                    template.opsForValue().set(KEY_PREFIX + jti, "revoked", ttl);
                    return;
                }
            } catch (Exception ex) {
                log.warn("Redis unavailable for token blacklist, using local fallback: {}", ex.getMessage());
            }
        }
        purgeExpiredLocal();
        localBlacklist.put(jti, expiresAt);
    }

    public boolean isBlacklisted(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        if (redisEnabled) {
            try {
                StringRedisTemplate template = redisTemplateProvider.getIfAvailable();
                if (template != null) {
                    return Boolean.TRUE.equals(template.hasKey(KEY_PREFIX + jti));
                }
            } catch (Exception ex) {
                log.warn("Redis unavailable for token check, using local fallback: {}", ex.getMessage());
            }
        }
        Instant expiresAt = localBlacklist.get(jti);
        if (expiresAt == null) {
            return false;
        }
        if (expiresAt.isBefore(Instant.now())) {
            localBlacklist.remove(jti);
            return false;
        }
        return true;
    }

    private void purgeExpiredLocal() {
        Instant now = Instant.now();
        localBlacklist.entrySet().removeIf(entry -> entry.getValue().isBefore(now));
    }
}
