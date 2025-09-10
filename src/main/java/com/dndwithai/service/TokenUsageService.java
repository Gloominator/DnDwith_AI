package com.dndwithai.service;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
@Slf4j
@RequiredArgsConstructor
public class TokenUsageService {

    public enum CacheMode { EXPLICIT, IMPLICIT, NONE }

    @Data
    public static class UsageStats {
        private final AtomicLong tokensSentWithoutCache = new AtomicLong(0);
        private final AtomicLong tokensCachedImplicit = new AtomicLong(0);
        private final AtomicLong tokensCachedExplicit = new AtomicLong(0);
        private final AtomicLong modelOutputTokens = new AtomicLong(0);

        public UsageSnapshot snapshot() {
            return new UsageSnapshot(
                    tokensSentWithoutCache.get(),
                    tokensCachedImplicit.get(),
                    tokensCachedExplicit.get(),
                    modelOutputTokens.get()
            );
        }
    }

    @Data
    public static class UsageSnapshot {
        private final long tokensSentWithoutCache;
        private final long tokensCachedImplicit;
        private final long tokensCachedExplicit;
        private final long modelOutputTokens;
    }

    private final Map<String, UsageStats> usageBySession = new ConcurrentHashMap<>();

    public void record(String sessionId, CacheMode cacheMode, int promptTokenCount, int cachedContentTokenCount, int candidatesTokenCount) {
        if (sessionId == null || sessionId.isEmpty()) {
            log.debug("Skipping token usage record due to missing sessionId");
            return;
        }
        int sentWithoutCache = Math.max(0, promptTokenCount - Math.max(0, cachedContentTokenCount));
        UsageStats stats = usageBySession.computeIfAbsent(sessionId, id -> new UsageStats());
        stats.getTokensSentWithoutCache().addAndGet(sentWithoutCache);
        // For implicit caching, we track how many prompt tokens were served from cache in this call.
        // For explicit caching reuses, DO NOT add to tokensCachedExplicit here; that counter is only
        // incremented when we actually create a cached content resource (paid caching tokens).
        if (cacheMode == CacheMode.IMPLICIT) {
            stats.getTokensCachedImplicit().addAndGet(Math.max(0, cachedContentTokenCount));
        }
        stats.getModelOutputTokens().addAndGet(Math.max(0, candidatesTokenCount));
    }

    /**
     * Record tokens that were explicitly cached (i.e., paid for at cache creation time).
     * This should be called only when a new cachedContent resource is created/refreshed, not on reuse.
     */
    public void recordExplicitCacheCreation(String sessionId, int cachedTokens) {
        if (sessionId == null || sessionId.isEmpty()) {
            log.debug("Skipping explicit cache creation record due to missing sessionId");
            return;
        }
        if (cachedTokens <= 0) return;
        UsageStats stats = usageBySession.computeIfAbsent(sessionId, id -> new UsageStats());
        stats.getTokensCachedExplicit().addAndGet(cachedTokens);
    }

    public UsageSnapshot getSnapshot(String sessionId) {
        UsageStats stats = usageBySession.get(sessionId);
        if (stats == null) {
            return new UsageSnapshot(0, 0, 0, 0);
        }
        return stats.snapshot();
    }

    public void reset(String sessionId) {
        usageBySession.remove(sessionId);
    }
}


