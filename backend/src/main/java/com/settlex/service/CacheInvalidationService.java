package com.settlex.service;

import com.settlex.config.CacheConfig;
import com.settlex.repository.GroupMemberRepository;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Evicts read-model caches for a group and for the dashboards of its members.
 *
 * <p>Eviction is registered to run after the surrounding transaction commits, so a
 * concurrent reader can never re-cache data that was read before the commit.</p>
 */
@Service
public class CacheInvalidationService {

    private final CacheManager cacheManager;
    private final GroupMemberRepository groupMemberRepository;

    public CacheInvalidationService(CacheManager cacheManager, GroupMemberRepository groupMemberRepository) {
        this.cacheManager = cacheManager;
        this.groupMemberRepository = groupMemberRepository;
    }

    /** Evicts group balances, group analytics and the dashboards of all current group members. */
    public void evictGroupAfterCommit(Long groupId) {
        evictGroupAfterCommit(groupId, List.of());
    }

    /** Same as {@link #evictGroupAfterCommit(Long)}, also evicting extra users (for example a just-added member). */
    public void evictGroupAfterCommit(Long groupId, Collection<Long> extraUserIds) {
        Set<Long> userIds = new LinkedHashSet<>(groupMemberRepository.findUserIdsByGroupId(groupId));
        if (extraUserIds != null) {
            userIds.addAll(extraUserIds);
        }
        runAfterCommit(() -> {
            evict(CacheConfig.GROUP_BALANCES, groupId);
            evict(CacheConfig.GROUP_ANALYTICS, groupId);
            for (Long userId : userIds) {
                evict(CacheConfig.DASHBOARD, userId);
            }
        });
    }

    /** Evicts one user's dashboard after commit. */
    public void evictDashboardAfterCommit(Long userId) {
        runAfterCommit(() -> evict(CacheConfig.DASHBOARD, userId));
    }

    private void runAfterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private void evict(String cacheName, Object key) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }
}
