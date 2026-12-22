package com.settlex.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.SimpleCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Cache configuration.
 *
 * <p>PostgreSQL is always the source of truth. Cached values are short-lived read models
 * (group balances, group analytics, dashboard) that are evicted after every financial
 * mutation. With {@code settlex.cache.redis-enabled=true} Redis is used; otherwise an
 * in-memory cache with the same names and TTL behaviour is used (tests, local runs).</p>
 *
 * <p>Cache failures never fail a request: {@link #cacheErrorHandler()} logs and continues.</p>
 */
@Configuration
public class CacheConfig {

    public static final String GROUP_BALANCES = "groupBalances";
    public static final String GROUP_ANALYTICS = "groupAnalytics";
    public static final String DASHBOARD = "dashboard";

    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    @Bean
    @ConditionalOnProperty(prefix = "settlex.cache", name = "redis-enabled", havingValue = "true")
    public CacheManager redisCacheManager(
            RedisConnectionFactory connectionFactory,
            @Value("${settlex.cache.balances-ttl-seconds:60}") long balancesTtl,
            @Value("${settlex.cache.analytics-ttl-seconds:60}") long analyticsTtl,
            @Value("${settlex.cache.dashboard-ttl-seconds:30}") long dashboardTtl) {

        JsonRedisSerializer valueSerializer = new JsonRedisSerializer();
        RedisCacheConfiguration base = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofSeconds(balancesTtl))
                .disableCachingNullValues()
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(valueSerializer));

        Map<String, RedisCacheConfiguration> perCache = new HashMap<>();
        perCache.put(GROUP_BALANCES, base.entryTtl(Duration.ofSeconds(balancesTtl)));
        perCache.put(GROUP_ANALYTICS, base.entryTtl(Duration.ofSeconds(analyticsTtl)));
        perCache.put(DASHBOARD, base.entryTtl(Duration.ofSeconds(dashboardTtl)));

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(base)
                .withInitialCacheConfigurations(perCache)
                .build();
    }

    @Bean
    @ConditionalOnMissingBean(CacheManager.class)
    public CacheManager simpleCacheManager() {
        return new ConcurrentMapCacheManager(GROUP_BALANCES, GROUP_ANALYTICS, DASHBOARD);
    }

    /** Logs cache errors instead of failing requests: the database is the source of truth. */
    @Bean
    public CachingConfigurer cachingConfigurer() {
        return new CachingConfigurer() {
            @Override
            public CacheErrorHandler errorHandler() {
                return new SimpleCacheErrorHandler() {
                    @Override
                    public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
                        log.warn("Cache read failed for {}::{}: {}", cache.getName(), key, exception.getMessage());
                    }

                    @Override
                    public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
                        log.warn("Cache write failed for {}::{}: {}", cache.getName(), key, exception.getMessage());
                    }

                    @Override
                    public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
                        log.warn("Cache evict failed for {}::{}: {}", cache.getName(), key, exception.getMessage());
                    }

                    @Override
                    public void handleCacheClearError(RuntimeException exception, Cache cache) {
                        log.warn("Cache clear failed for {}: {}", cache.getName(), exception.getMessage());
                    }
                };
            }
        };
    }
}
