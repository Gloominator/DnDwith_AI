package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.model.UserUsage;
import com.dndwithai.repository.UserUsageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserUsageService {

    private final UserUsageRepository repository;

    public static String currentPeriodKeyUtc() {
        return ZonedDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM"));
    }

    @Transactional
    public void addUsage(User user,
                         String periodKey,
                         String agent,
                         long inputTokens,
                         long outputTokens,
                         long implicitCacheTokens,
                         long explicitCacheTokens,
                         long explicitCacheTokenHours,
                         long explicitCacheReadTokens) {
        if (user == null || periodKey == null || periodKey.isBlank() || agent == null || agent.isBlank()) return;
        UserUsage row = repository.findByUserAndPeriodKeyAndAgent(user, periodKey, agent)
                .orElseGet(() -> {
                    UserUsage u = new UserUsage();
                    u.setUser(user);
                    u.setPeriodKey(periodKey);
                    u.setAgent(agent);
                    u.setInputTokens(0);
                    u.setOutputTokens(0);
                    u.setImplicitCacheTokens(0);
                    u.setExplicitCacheTokens(0);
                    u.setExplicitCacheTokenHours(0);
                    u.setExplicitCacheReadTokens(0);
                    return repository.save(u);
                });
        repository.incrementById(row.getId(),
                safe(inputTokens), safe(outputTokens), safe(implicitCacheTokens), safe(explicitCacheTokens), safe(explicitCacheTokenHours), safe(explicitCacheReadTokens));
    }

    private long safe(long v) { return Math.max(0L, v); }

    public Map<String, Object> summarizeForUser(User user, String periodKey,
                                                double inputUsdPerMillion,
                                                double outputUsdPerMillion,
                                                double explicitCacheIngestUsdPerMillion,
                                                double explicitCacheStorageUsdPerMillionPerHour) {
        Map<String, Object> out = new HashMap<>();
        List<UserUsage> rows = repository.findByUserAndPeriodKey(user, periodKey);
        Map<String, Map<String, Long>> byAgent = new HashMap<>();
        long totalIn = 0, totalOut = 0, totalImpl = 0, totalExpl = 0, totalTokenHours = 0, totalExplReads = 0;
        for (UserUsage u : rows) {
            Map<String, Long> a = byAgent.computeIfAbsent(u.getAgent(), k -> new HashMap<>());
            a.merge("inputTokens", u.getInputTokens(), Long::sum);
            a.merge("outputTokens", u.getOutputTokens(), Long::sum);
            a.merge("implicitCacheTokens", u.getImplicitCacheTokens(), Long::sum);
            a.merge("explicitCacheTokens", u.getExplicitCacheTokens(), Long::sum);
            a.merge("explicitCacheTokenHours", u.getExplicitCacheTokenHours(), Long::sum);
            a.merge("explicitCacheReadTokens", u.getExplicitCacheReadTokens(), Long::sum);
            totalIn += u.getInputTokens();
            totalOut += u.getOutputTokens();
            totalImpl += u.getImplicitCacheTokens();
            totalExpl += u.getExplicitCacheTokens();
            totalTokenHours += u.getExplicitCacheTokenHours();
            totalExplReads += u.getExplicitCacheReadTokens();
        }
        double cost = 0.0;
        cost += (totalIn / 1_000_000.0) * inputUsdPerMillion;
        cost += (totalOut / 1_000_000.0) * outputUsdPerMillion;
        cost += (totalExpl / 1_000_000.0) * explicitCacheIngestUsdPerMillion;
        cost += (totalTokenHours / 1_000_000.0) * explicitCacheStorageUsdPerMillionPerHour;
        out.put("periodKey", periodKey);
        out.put("totals", Map.of(
                "inputTokens", totalIn,
                "outputTokens", totalOut,
                "implicitCacheTokens", totalImpl,
                "explicitCacheTokens", totalExpl,
                "explicitCacheTokenHours", totalTokenHours,
                "explicitCacheReadTokens", totalExplReads,
                "costUsd", round2(cost)
        ));
        out.put("byAgent", byAgent);
        out.put("rates", Map.of(
                "inputUsdPerMillion", inputUsdPerMillion,
                "outputUsdPerMillion", outputUsdPerMillion,
                "explicitCacheIngestUsdPerMillion", explicitCacheIngestUsdPerMillion,
                "explicitCacheStorageUsdPerMillionPerHour", explicitCacheStorageUsdPerMillionPerHour
        ));
        return out;
    }

    private double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}


