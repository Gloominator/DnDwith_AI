package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class TariffService {

    private final CampaignService campaignService;
    private final UserRepository userRepository;

    // Current pricing (USD per million)
    private static final double INPUT_USD_PER_M = 0.30;
    private static final double OUTPUT_USD_PER_M = 2.50;
    private static final double EXPL_INGEST_USD_PER_M = 0.075;
    private static final double EXPL_STORAGE_USD_PER_M_PER_HOUR = 1.00;

    // Fixed tariffs
    // none: 0, test: 0.05, basic: 5, luxury: 15
    private static final Map<String, Double> TARIFF_LIMITS = Map.of(
            "none", 0.0,
            "test", 0.05,
            "basic", 5.0,
            "luxury", 15.0
    );

    public record TariffPlan(String name, double limitUsd) {}

    public List<TariffPlan> listTariffs() {
        return List.of(
                new TariffPlan("none", TARIFF_LIMITS.get("none")),
                new TariffPlan("test", TARIFF_LIMITS.get("test")),
                new TariffPlan("basic", TARIFF_LIMITS.get("basic")),
                new TariffPlan("luxury", TARIFF_LIMITS.get("luxury"))
        );
    }

    @Transactional(readOnly = true)
    public void assertNotBlocked(String sessionId) {
        User user = resolveUserBySession(sessionId);
        if (user == null) return; // no user: allow (e.g., before campaign exists)
        // If tariff is null, treat as unlimited for now
        String tariff = safeLower(user.getTariff());
        if (tariff == null) return;
        Double limit = TARIFF_LIMITS.get(tariff);
        if (limit == null) return;

        // Reset cycle if needed
        maybeRotateCycle(user);

        double used = safe(user.getTariffCycleCostUsd());
        if (tariff.equals("none")) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "AI access is currently disabled for your account. Please contact support to enable a plan.");
        }
        if (used >= limit) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "You’ve reached your plan’s AI usage limit for this month. Please wait for your cycle reset or contact support to change your plan.");
        }
    }

    @Transactional
    public void onTariffSelected(String username, String tariffName) {
        User user = userRepository.findByUsername(username).orElse(null);
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
        }
        String t = safeLower(tariffName);
        if (t == null || !TARIFF_LIMITS.containsKey(t)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown tariff");
        }
        user.setTariff(t);
        user.setTariffStartAt(Instant.now());
        user.setTariffCycleCostUsd(0.0);
        userRepository.save(user);
    }

    @Transactional
    public void recordImplicitCallCost(String sessionId, TokenUsageService.CacheMode cacheMode, TokenUsageService.Agent agent,
                                       int promptTokenCount, int cachedContentTokenCount, int candidatesTokenCount) {
        User user = resolveUserBySession(sessionId);
        if (user == null) return;
        if (!hasActiveTariff(user)) return;
        maybeRotateCycle(user);

        // Compute cost increment (implicit path):
        int sentWithoutCache = Math.max(0, promptTokenCount - Math.max(0, cachedContentTokenCount));
        double inputUsd = (sentWithoutCache / 1_000_000.0) * INPUT_USD_PER_M;
        double outputUsd = (Math.max(0, candidatesTokenCount) / 1_000_000.0) * OUTPUT_USD_PER_M;
        double delta = inputUsd + outputUsd;
        if (delta <= 0) return;

        user.setTariffCycleCostUsd(safe(user.getTariffCycleCostUsd()) + delta);
        userRepository.save(user);
    }

    @Transactional
    public void recordExplicitCacheCreation(String sessionId, int cachedTokens, int ttlSeconds) {
        User user = resolveUserBySession(sessionId);
        if (user == null) return;
        if (!hasActiveTariff(user)) return;
        maybeRotateCycle(user);

        if (cachedTokens <= 0 || ttlSeconds <= 0) return;
        double ingest = (cachedTokens / 1_000_000.0) * EXPL_INGEST_USD_PER_M;
        long tokenHours = Math.max(0L, Math.round((cachedTokens * (ttlSeconds / 3600.0))));
        double storage = (tokenHours / 1_000_000.0) * EXPL_STORAGE_USD_PER_M_PER_HOUR;
        double delta = ingest + storage;
        if (delta <= 0) return;

        user.setTariffCycleCostUsd(safe(user.getTariffCycleCostUsd()) + delta);
        userRepository.save(user);
    }

    private void maybeRotateCycle(User user) {
        try {
            Instant start = user.getTariffStartAt();
            if (start == null) return;
            ZonedDateTime zStart = ZonedDateTime.ofInstant(start, ZoneOffset.UTC);
            ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
            if (!now.isBefore(zStart.plusMonths(1))) {
                // Start a new cycle from now
                user.setTariffStartAt(Instant.now());
                user.setTariffCycleCostUsd(0.0);
                userRepository.save(user);
            }
        } catch (Exception e) {
            // best effort
        }
    }

    private boolean hasActiveTariff(User user) {
        String t = safeLower(user.getTariff());
        return t != null && TARIFF_LIMITS.containsKey(t);
    }

    private double safe(Double v) { return v == null ? 0.0 : v; }
    private String safeLower(String s) { return (s == null || s.isBlank()) ? null : s.trim().toLowerCase(); }

    private User resolveUserBySession(String sessionId) {
        try {
            return campaignService.getCampaignBySessionId(sessionId)
                    .map(c -> {
                        try {
                            Long userId = c.getUser() == null ? null : c.getUser().getId();
                            return userId == null ? null : userRepository.findById(userId).orElse(null);
                        } catch (Exception e) {
                            return null;
                        }
                    })
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }
}


