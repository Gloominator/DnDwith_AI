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
    public enum Agent { NARRATIVE, EDITOR, SUMMARY, ITEMCREATOR, OTHER }

    @Data
    public static class UsageStats {
        private final AtomicLong tokensSentWithoutCache = new AtomicLong(0);
        private final AtomicLong tokensCachedImplicit = new AtomicLong(0);
        private final AtomicLong tokensCachedExplicit = new AtomicLong(0);
        private final AtomicLong modelOutputTokens = new AtomicLong(0);

        // Per-agent counters
        private final AtomicLong narrativeSent = new AtomicLong(0);
        private final AtomicLong narrativeImplicit = new AtomicLong(0);
        private final AtomicLong narrativeExplicit = new AtomicLong(0);
        private final AtomicLong narrativeOutput = new AtomicLong(0);

        private final AtomicLong editorSent = new AtomicLong(0);
        private final AtomicLong editorImplicit = new AtomicLong(0);
        private final AtomicLong editorExplicit = new AtomicLong(0);
        private final AtomicLong editorOutput = new AtomicLong(0);

        private final AtomicLong summarySent = new AtomicLong(0);
        private final AtomicLong summaryImplicit = new AtomicLong(0);
        private final AtomicLong summaryExplicit = new AtomicLong(0);
        private final AtomicLong summaryOutput = new AtomicLong(0);

        public UsageSnapshot snapshot() {
            return new UsageSnapshot(
                    tokensSentWithoutCache.get(),
                    tokensCachedImplicit.get(),
                    tokensCachedExplicit.get(),
                    modelOutputTokens.get(),
                    new AgentSnapshot(
                            narrativeSent.get(), narrativeImplicit.get(), narrativeExplicit.get(), narrativeOutput.get()
                    ),
                    new AgentSnapshot(
                            editorSent.get(), editorImplicit.get(), editorExplicit.get(), editorOutput.get()
                    ),
                    new AgentSnapshot(
                            summarySent.get(), summaryImplicit.get(), summaryExplicit.get(), summaryOutput.get()
                    )
            );
        }
    }

    @Data
    public static class UsageSnapshot {
        private final long tokensSentWithoutCache;
        private final long tokensCachedImplicit;
        private final long tokensCachedExplicit;
        private final long modelOutputTokens;
        private final AgentSnapshot narrative;
        private final AgentSnapshot editor;
        private final AgentSnapshot summary;
    }

    @Data
    public static class AgentSnapshot {
        private final long tokensSentWithoutCache;
        private final long tokensCachedImplicit;
        private final long tokensCachedExplicit;
        private final long modelOutputTokens;
    }

    private final Map<String, UsageStats> usageBySession = new ConcurrentHashMap<>();
    private final com.dndwithai.service.CampaignService campaignService;
    private final com.dndwithai.service.UserUsageService userUsageService;

    private com.dndwithai.model.User resolveUserBySession(String sessionId) {
        try {
            return campaignService.getCampaignBySessionId(sessionId)
                    .map(c -> c.getUser())
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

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

    public void recordAgent(String sessionId, Agent agent, CacheMode cacheMode, int promptTokenCount, int cachedContentTokenCount, int candidatesTokenCount) {
        if (sessionId == null || sessionId.isEmpty()) return;
        // Always update overall totals
        record(sessionId, cacheMode, promptTokenCount, cachedContentTokenCount, candidatesTokenCount);
        int sentWithoutCache = Math.max(0, promptTokenCount - Math.max(0, cachedContentTokenCount));
        UsageStats stats = usageBySession.computeIfAbsent(sessionId, id -> new UsageStats());

        switch (agent) {
            case NARRATIVE -> {
                stats.getNarrativeSent().addAndGet(sentWithoutCache);
                if (cacheMode == CacheMode.IMPLICIT) stats.getNarrativeImplicit().addAndGet(Math.max(0, cachedContentTokenCount));
                if (cacheMode == CacheMode.EXPLICIT) stats.getNarrativeExplicit().addAndGet(Math.max(0, cachedContentTokenCount));
                stats.getNarrativeOutput().addAndGet(Math.max(0, candidatesTokenCount));
            }
            case EDITOR -> {
                stats.getEditorSent().addAndGet(sentWithoutCache);
                if (cacheMode == CacheMode.IMPLICIT) stats.getEditorImplicit().addAndGet(Math.max(0, cachedContentTokenCount));
                if (cacheMode == CacheMode.EXPLICIT) stats.getEditorExplicit().addAndGet(Math.max(0, cachedContentTokenCount));
                stats.getEditorOutput().addAndGet(Math.max(0, candidatesTokenCount));
            }
            case SUMMARY -> {
                stats.getSummarySent().addAndGet(sentWithoutCache);
                if (cacheMode == CacheMode.IMPLICIT) stats.getSummaryImplicit().addAndGet(Math.max(0, cachedContentTokenCount));
                if (cacheMode == CacheMode.EXPLICIT) stats.getSummaryExplicit().addAndGet(Math.max(0, cachedContentTokenCount));
                stats.getSummaryOutput().addAndGet(Math.max(0, candidatesTokenCount));
            }
            case ITEMCREATOR -> {
                // No separate per-agent bucket; totals already updated
            }
            case OTHER -> {
                // No per-agent bucket; totals already updated
            }
        }

        // Persist per-user aggregates (period-based)
        try {
            com.dndwithai.model.User user = resolveUserBySession(sessionId);
            if (user != null) {
                String periodKey = UserUsageService.currentPeriodKeyUtc();
                long implicitTokens = (cacheMode == CacheMode.IMPLICIT) ? Math.max(0, cachedContentTokenCount) : 0L;
                long explicitReadTokens = (cacheMode == CacheMode.EXPLICIT) ? Math.max(0, cachedContentTokenCount) : 0L;
                userUsageService.addUsage(
                        user,
                        periodKey,
                        agent == null ? Agent.OTHER.name() : agent.name(),
                        sentWithoutCache,
                        Math.max(0, candidatesTokenCount),
                        implicitTokens,
                        0L,
                        0L,
                        explicitReadTokens
                );
            }
        } catch (Exception ignore) {}
    }

    /**
     * Record tokens that were explicitly cached (i.e., paid for at cache creation time).
     * This should be called only when a new cachedContent resource is created/refreshed, not on reuse.
     */
    public void recordExplicitCacheCreation(String sessionId, Agent agent, int cachedTokens, int ttlSeconds) {
        if (sessionId == null || sessionId.isEmpty()) {
            log.debug("Skipping explicit cache creation record due to missing sessionId");
            return;
        }
        if (cachedTokens <= 0) return;
        UsageStats stats = usageBySession.computeIfAbsent(sessionId, id -> new UsageStats());
        stats.getTokensCachedExplicit().addAndGet(cachedTokens);

        // Persist explicit cache ingest and storage token-hours for the owning user
        try {
            com.dndwithai.model.User user = resolveUserBySession(sessionId);
            if (user != null) {
                String periodKey = UserUsageService.currentPeriodKeyUtc();
                long tokenHours = Math.max(0L, Math.round((cachedTokens * (ttlSeconds / 3600.0))));
                userUsageService.addUsage(
                        user,
                        periodKey,
                        (agent == null ? Agent.OTHER : agent).name(),
                        0L,
                        0L,
                        0L,
                        cachedTokens,
                        tokenHours,
                        0L
                );
            }
        } catch (Exception ignore) {}
    }

    public UsageSnapshot getSnapshot(String sessionId) {
        UsageStats stats = usageBySession.get(sessionId);
        if (stats == null) {
            return new UsageSnapshot(0, 0, 0, 0,
                    new AgentSnapshot(0,0,0,0), new AgentSnapshot(0,0,0,0), new AgentSnapshot(0,0,0,0));
        }
        return stats.snapshot();
    }

    public void reset(String sessionId) {
        usageBySession.remove(sessionId);
    }
}


