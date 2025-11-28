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

    // Pricing (USD per million tokens)
    // Flash (default for narrative/editor/itemcreator)
    private static final double FLASH_INPUT_USD_PER_M = 0.30;
    private static final double FLASH_OUTPUT_USD_PER_M = 2.50;
    private static final double FLASH_EXPL_INGEST_USD_PER_M = 0.075;
    private static final double FLASH_EXPL_STORAGE_USD_PER_M_PER_HOUR = 1.00;
    
    // TTS pricing (per million characters, based on Google Cloud TTS standard pricing)
    private static final double TTS_USD_PER_M_CHARS = 4.00;

    // Pro (used for SUMMARY agent). Two tiers based on prompt size threshold (<= 200k vs > 200k)
    private static final int PRO_PROMPT_TIER_THRESHOLD = 200_000;
    private static final double PRO_INPUT_USD_PER_M_LE = 1.25;
    private static final double PRO_INPUT_USD_PER_M_GT = 2.50;
    private static final double PRO_OUTPUT_USD_PER_M_LE = 10.00;
    private static final double PRO_OUTPUT_USD_PER_M_GT = 15.00;
    private static final double PRO_EXPL_INGEST_USD_PER_M_LE = 0.125;
    private static final double PRO_EXPL_INGEST_USD_PER_M_GT = 0.25;
    private static final double PRO_EXPL_STORAGE_USD_PER_M_PER_HOUR = 4.50;

    // Fixed tariffs
    // none: 0, test: 0.05, basic: 5, luxury: 15, pro-test: 6 (Gemini 3 Pro, low thinking), pro-stable: 6 (Gemini 2.5 Pro, full thinking)
    private static final Map<String, Double> TARIFF_LIMITS = Map.of(
            "none", 0.0,
            "test", 0.05,
            "basic", 5.0,
            "luxury", 15.0,
            "pro-test", 6.0,
            "pro-stable", 6.0
    );

    public record TariffPlan(String name, double limitUsd) {}

    public List<TariffPlan> listTariffs() {
        return List.of(
                new TariffPlan("none", TARIFF_LIMITS.get("none")),
                new TariffPlan("test", TARIFF_LIMITS.get("test")),
                new TariffPlan("basic", TARIFF_LIMITS.get("basic")),
                new TariffPlan("luxury", TARIFF_LIMITS.get("luxury")),
                new TariffPlan("pro-test", TARIFF_LIMITS.get("pro-test")),
                new TariffPlan("pro-stable", TARIFF_LIMITS.get("pro-stable"))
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

        // Compute cost increment (implicit path) using per-agent pricing
        int sentWithoutCache = Math.max(0, promptTokenCount - Math.max(0, cachedContentTokenCount));
        boolean proEverywhere = isProEverywhere(user);
        double inputRate = inputRatePerM(agent, promptTokenCount, proEverywhere);
        double outputRate = outputRatePerM(agent, promptTokenCount, proEverywhere);
        double inputUsd = (sentWithoutCache / 1_000_000.0) * inputRate;
        double outputUsd = (Math.max(0, candidatesTokenCount) / 1_000_000.0) * outputRate;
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
        boolean proEverywhere = isProEverywhere(user);
        double ingestRate = proEverywhere ? PRO_EXPL_INGEST_USD_PER_M_LE : FLASH_EXPL_INGEST_USD_PER_M;
        double storageRate = proEverywhere ? PRO_EXPL_STORAGE_USD_PER_M_PER_HOUR : FLASH_EXPL_STORAGE_USD_PER_M_PER_HOUR;
        double ingest = (cachedTokens / 1_000_000.0) * ingestRate;
        long tokenHours = Math.max(0L, Math.round((cachedTokens * (ttlSeconds / 3600.0))));
        double storage = (tokenHours / 1_000_000.0) * storageRate;
        double delta = ingest + storage;
        if (delta <= 0) return;

        user.setTariffCycleCostUsd(safe(user.getTariffCycleCostUsd()) + delta);
        userRepository.save(user);
    }

    /**
     * Records cost for Text-to-Speech generation.
     * Charged per character based on Google Cloud TTS standard pricing.
     *
     * @param sessionId Session ID to resolve user
     * @param characterCount Number of characters converted to speech
     */
    @Transactional
    public void recordTtsCost(String sessionId, int characterCount) {
        User user = resolveUserBySession(sessionId);
        if (user == null) return;
        if (!hasActiveTariff(user)) return;
        maybeRotateCycle(user);

        if (characterCount <= 0) return;
        
        double delta = (characterCount / 1_000_000.0) * TTS_USD_PER_M_CHARS;
        if (delta <= 0) return;

        log.info("[Tariff] Recording TTS cost: user={}, chars={}, cost=${}", 
                user.getUsername(), characterCount, String.format("%.6f", delta));

        user.setTariffCycleCostUsd(safe(user.getTariffCycleCostUsd()) + delta);
        userRepository.save(user);
    }
    
    /**
     * Returns the TTS rate per million characters for display purposes.
     */
    public double getTtsRatePerMillionChars() {
        return TTS_USD_PER_M_CHARS;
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

    public boolean isProEverywhere(String sessionId) {
        User user = resolveUserBySession(sessionId);
        return isProEverywhere(user);
    }

    private boolean isProEverywhere(User user) {
        String t = safeLower(user == null ? null : user.getTariff());
        return "pro-test".equals(t) || "pro-stable".equals(t);
    }

    /**
     * Returns true if user is on the pro-stable tariff (Gemini 2.5 Pro with full thinking).
     */
    public boolean isProStable(String sessionId) {
        User user = resolveUserBySession(sessionId);
        return isProStable(user);
    }

    private boolean isProStable(User user) {
        String t = safeLower(user == null ? null : user.getTariff());
        return "pro-stable".equals(t);
    }

    /**
     * Returns true if user is on the pro-test tariff (Gemini 3 Pro Preview with low thinking).
     */
    public boolean isProTest(String sessionId) {
        User user = resolveUserBySession(sessionId);
        String t = safeLower(user == null ? null : user.getTariff());
        return "pro-test".equals(t);
    }

    private double inputRatePerM(TokenUsageService.Agent agent, int promptTokenCount, boolean proEverywhere) {
        if (proEverywhere || agent == TokenUsageService.Agent.SUMMARY) {
            boolean gt = promptTokenCount > PRO_PROMPT_TIER_THRESHOLD;
            return gt ? PRO_INPUT_USD_PER_M_GT : PRO_INPUT_USD_PER_M_LE;
        }
        return FLASH_INPUT_USD_PER_M;
    }

    private double outputRatePerM(TokenUsageService.Agent agent, int promptTokenCount, boolean proEverywhere) {
        if (proEverywhere || agent == TokenUsageService.Agent.SUMMARY) {
            boolean gt = promptTokenCount > PRO_PROMPT_TIER_THRESHOLD;
            return gt ? PRO_OUTPUT_USD_PER_M_GT : PRO_OUTPUT_USD_PER_M_LE;
        }
        return FLASH_OUTPUT_USD_PER_M;
    }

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


