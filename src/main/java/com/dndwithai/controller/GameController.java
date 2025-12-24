package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.User;
import com.dndwithai.model.request.ChatRequest;
import com.dndwithai.model.request.SummarizeRequest;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.TokenUsageService;
import com.dndwithai.service.OnboardingService;
import com.dndwithai.service.GameService;
import com.dndwithai.repository.ChatMessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@RestController
@RequiredArgsConstructor
@Slf4j
public class GameController {
    
    private final GameService gameService;
    private final CampaignService campaignService;
    private final TokenUsageService tokenUsageService;
    private final OnboardingService onboardingService;
    private final ChatMessageRepository chatMessageRepository;
    private final com.dndwithai.service.TariffService tariffService;
    private final ObjectMapper objectMapper;
    
    @PostMapping("/chat")
    public ResponseEntity<?> chat(@RequestBody ChatRequest request, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Received chat request from user: {}", user.getUsername());
        
        // Validate campaign ownership
        if (!validateCampaignAccess(request.getSessionId(), user)) {
            return ResponseEntity.status(403).build();
        }

        // Tariff preflight
        try {
            tariffService.assertNotBlocked(request.getSessionId());
        } catch (org.springframework.web.server.ResponseStatusException rse) {
            return ResponseEntity.status(rse.getStatusCode()).body(java.util.Map.of("error", rse.getReason()));
        }
        
        String jsonResponse = gameService.processGameChat(request, user.getUsername());
        
        log.debug("GameService returned response length: {}", jsonResponse.length());
        log.debug("Response starts with error message: {}", jsonResponse.contains("Unfortunately, an error occurred"));
        
        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        log.info("Returning chat response for user: {}", user.getUsername());
        
        return ResponseEntity.ok(response);
    }

    @GetMapping("/chat/progress")
    public ResponseEntity<?> getChatProgress(@RequestParam String sessionId, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }

        var snapshotOpt = gameService.getJobSnapshot(sessionId);
        java.util.Map<String, Object> response = new java.util.HashMap<>();
        if (snapshotOpt.isEmpty()) {
            response.put("jobId", null);
            response.put("stage", null);
            response.put("done", true);
            response.put("result", null);
            return ResponseEntity.ok(response);
        }

        var snapshot = snapshotOpt.get();
        response.put("jobId", snapshot.jobId());
        response.put("stage", snapshot.stage() == null ? null : snapshot.stage().name().toLowerCase());
        response.put("done", snapshot.done());
        if (snapshot.resultJson() != null) {
            try {
                response.put("result", objectMapper.readTree(snapshot.resultJson()));
            } catch (Exception ex) {
                log.warn("Failed to parse chat job result JSON for session {}", sessionId, ex);
                response.put("result", snapshot.resultJson());
            }
        } else {
            response.put("result", null);
        }
        if (snapshot.error() != null) {
            response.put("error", snapshot.error());
        }
        return ResponseEntity.ok(response);
    }

    @PostMapping("/chat/cancel")
    public ResponseEntity<?> cancelChatJob(@RequestBody Map<String, String> body, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String sessionId = body == null ? null : body.get("sessionId");
        String jobId = body == null ? null : body.get("jobId");
        if (sessionId == null || sessionId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing sessionId"));
        }
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }
        boolean cancelled = gameService.cancelChatJob(sessionId, jobId);
        return ResponseEntity.ok(Map.of("cancelled", cancelled));
    }

    @PostMapping("/session0/chat")
    public ResponseEntity<?> sessionZeroChat(@RequestBody ChatRequest request, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Received Session 0 chat request from user: {}", user.getUsername());
        
        String sessionId = request.getSessionId();
        
        // Create campaign if it doesn't exist (first time entering session 0)
        ensureCampaignExists(sessionId, user);
        // Ensure we have an active campaign-only player card when using a premade
        tryEnsureActivePlayerCardForPremade(sessionId, user, request);
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }

        // Tariff preflight
        try {
            tariffService.assertNotBlocked(sessionId);
        } catch (org.springframework.web.server.ResponseStatusException rse) {
            return ResponseEntity.status(rse.getStatusCode()).body(java.util.Map.of("error", rse.getReason()));
        }
        
        request.setSessionZero(Boolean.TRUE);
        String jsonResponse = gameService.processGameChat(request, user.getUsername());
        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/session0/complete")
    public ResponseEntity<?> completeSessionZero(@RequestBody Map<String, String> body, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String sessionId = body == null ? null : body.get("sessionId");
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }
        
        gameService.markSessionZeroCompleted(sessionId);
        campaignService.markSessionZeroCompleted(sessionId);
        onboardingService.markOnboardingCompleted(sessionId);
        try {
            Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            Long playerCardId = null;
            if (campaignOpt.isPresent() && campaignOpt.get().getActivePlayerCard() != null) {
                try { playerCardId = campaignOpt.get().getActivePlayerCard().getId(); } catch (Exception ignore) {}
            }
            if (playerCardId != null) {
                return ResponseEntity.ok(Map.of("success", true, "playerCardId", playerCardId));
            }
        } catch (Exception e) {
            log.warn("[Session0/Complete] Could not fetch active player card id for session {}", sessionId, e);
        }
        return ResponseEntity.ok(Map.of("success", true));
    }
    
    @PostMapping("/set-active-character")
    public ResponseEntity<?> setActiveCharacter(@RequestBody Map<String, Object> body, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String sessionId = (String) body.get("sessionId");
        Object playerCardIdObj = body.get("playerCardId");
        
        if (sessionId == null || playerCardIdObj == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing sessionId or playerCardId"));
        }
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }
        
        try {
            Long playerCardId = Long.parseLong(playerCardIdObj.toString());
            Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            
            if (campaignOpt.isEmpty()) {
                return ResponseEntity.status(404).body(Map.of("error", "Campaign not found"));
            }
            
            Campaign campaign = campaignOpt.get();
            campaignService.setActivePlayerCard(campaign.getId(), playerCardId, user);
            log.info("Set active player card {} for campaign {} (session {})", playerCardId, campaign.getId(), sessionId);
            
            return ResponseEntity.ok(Map.of("success", true));
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid playerCardId"));
        } catch (Exception e) {
            log.error("Failed to set active character", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to set active character"));
        }
    }

    // Tiny logging endpoint: persist display messages and optional player snapshot deltas each turn
    @PostMapping("/log-turn")
    public ResponseEntity<?> logTurn(@RequestBody Map<String, Object> body, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String sessionId = (String) body.get("sessionId");
        String userText = (String) body.get("userText");
        String assistantText = (String) body.get("assistantText");
        String playerCardJson = (String) body.get("playerCardJson");

        if (sessionId == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing sessionId"));
        }
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }

        try {
            // Update last played
            Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            if (campaignOpt.isPresent()) {
                Campaign campaign = campaignOpt.get();
                campaignService.updateLastPlayed(sessionId);
                // Optional: update active player card snapshot if provided
                if (playerCardJson != null && !playerCardJson.isBlank()) {
                    onboardingService.updateActivePlayerCardFromJson(user, sessionId, playerCardJson);
                }
                // Persist display messages in order (user then assistant) if provided
                int startIdx = 0;
                try {
                    startIdx = chatMessageRepository.findByCampaignOrderByMessageIndexAsc(campaign).size();
                } catch (Exception ignore) {}
                if (userText != null && !userText.isBlank()) {
                    var u = new com.dndwithai.model.ChatMessageEntity();
                    u.setRole("user");
                    u.setContent(userText);
                    u.setCampaign(campaign);
                    u.setMessageIndex(startIdx);
                    chatMessageRepository.save(u);
                    startIdx++;
                }
                if (assistantText != null && !assistantText.isBlank()) {
                    var a = new com.dndwithai.model.ChatMessageEntity();
                    a.setRole("assistant");
                    a.setContent(assistantText);
                    a.setCampaign(campaign);
                    a.setMessageIndex(startIdx);
                    chatMessageRepository.save(a);
                }
            }
            return ResponseEntity.ok(Map.of("success", true));
        } catch (Exception e) {
            log.error("Failed to log turn", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "log_failed"));
        }
    }
    
    @PostMapping("/summarize")
    public ResponseEntity<?> summarize(@RequestBody SummarizeRequest request, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("[Summary Debug] ========== INCOMING SUMMARIZE REQUEST ==========");
        log.info("[Summary Debug] User: {}, SessionId: {}", user.getUsername(), request.getSessionId());
        log.info("[Summary Debug] Frontend sent {} messages", request.getMessages() != null ? request.getMessages().size() : 0);
        
        // Validate campaign ownership
        if (!validateCampaignAccess(request.getSessionId(), user)) {
            log.warn("[Summary Debug] ❌ Campaign access denied for sessionId: {}", request.getSessionId());
            return ResponseEntity.status(403).build();
        }
        
        // Tariff preflight
        try {
            tariffService.assertNotBlocked(request.getSessionId());
        } catch (org.springframework.web.server.ResponseStatusException rse) {
            log.warn("[Summary Debug] ❌ Tariff blocked for sessionId: {}", request.getSessionId());
            return ResponseEntity.status(rse.getStatusCode()).body(java.util.Map.of("error", rse.getReason()));
        }

        String jsonResponse = gameService.generateSummary(request.getSessionId(), request.getMessages());
        log.info("[Summary Debug] Summary response length: {} chars", jsonResponse.length());

        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/usage")
    public ResponseEntity<TokenUsageService.UsageSnapshot> getUsage(@RequestParam String sessionId, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }
        
        return ResponseEntity.ok(tokenUsageService.getSnapshot(sessionId));
    }

    @PostMapping("/usage/reset")
    public ResponseEntity<Void> resetUsage(@RequestParam String sessionId, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }
        
        tokenUsageService.reset(sessionId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/usage/meta")
    public ResponseEntity<UsageMeta> getUsageMeta() {
        UsageMeta meta = new UsageMeta(
                3 * 60 * 60, // ttlSeconds
                0.30,        // inputUsdPerMillion (Flash reference)
                2.50,        // outputUsdPerMillion (Flash reference)
                0.075,       // explicitCacheIngestUsdPerMillion (Flash reference)
                1.00         // explicitCacheStorageUsdPerMillionPerHour (Flash reference)
        );
        return ResponseEntity.ok(meta);
    }

    public record UsageMeta(
            int ttlSeconds,
            double inputUsdPerMillion,
            double outputUsdPerMillion,
            double explicitCacheIngestUsdPerMillion,
            double explicitCacheStorageUsdPerMillionPerHour
    ) {}
    
    private boolean validateCampaignAccess(String sessionId, User user) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        
        Optional<Campaign> campaign = campaignService.getCampaignBySessionId(sessionId);
        if (campaign.isEmpty()) {
            // Campaign doesn't exist yet - allow for new campaign creation
            return true;
        }
        
        return campaign.get().getUser().getId().equals(user.getId());
    }
    
    private void ensureCampaignExists(String sessionId, User user) {
        if (sessionId == null || sessionId.isBlank()) {
            log.warn("Cannot create campaign with null/blank sessionId");
            return;
        }
        
        try {
            Optional<Campaign> existing = campaignService.getCampaignBySessionId(sessionId);
            if (existing.isEmpty()) {
                log.info("Creating new campaign for session: {} user: {}", sessionId, user.getUsername());
                
                Campaign campaign = new Campaign();
                campaign.setSessionId(sessionId);
                campaign.setName("Adventure - " + sessionId.substring(0, Math.min(8, sessionId.length())));
                campaign.setDescription("Campaign created during session zero");
                campaign.setSessionZeroCompleted(false);
                campaign.setOnboardingCompleted(false);
                
                campaignService.createCampaign(user, campaign);
                log.info("Campaign created successfully for session: {}", sessionId);
            }
        } catch (Exception e) {
            log.error("Failed to ensure campaign exists for session: {}", sessionId, e);
        }
    }

    // If frontend provided a currentPlayerCard snapshot and no activePlayerCard is set,
    // create a campaign-only PlayerCard entity and set it as active. This handles premades.
    private void tryEnsureActivePlayerCardForPremade(String sessionId, User user, ChatRequest request) {
        try {
            Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            if (campaignOpt.isEmpty()) return;
            Campaign campaign = campaignOpt.get();
            if (campaign.getActivePlayerCard() != null) return; // already set

            String cardJson = request.getCurrentPlayerCard();
            if (cardJson == null || cardJson.isBlank() || "{}".equals(cardJson.trim())) return;
            // Safe path: ensure active card from JSON (sanitizes relational collections)
            var ensured = onboardingService.ensureActivePlayerCardFromJson(user, sessionId, cardJson);
            ensured.ifPresent(pc -> log.info("Created/ensured campaign-only player card {} and set active for campaign {}", pc.getId(), campaign.getId()));
        } catch (Exception e) {
            log.warn("Failed to ensure active player card for premade", e);
        }
    }
}