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
    
    @PostMapping("/chat")
    public ResponseEntity<ChatMessage> chat(@RequestBody ChatRequest request, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Received chat request from user: {}", user.getUsername());
        
        // Validate campaign ownership
        if (!validateCampaignAccess(request.getSessionId(), user)) {
            return ResponseEntity.status(403).build();
        }
        
        String jsonResponse = gameService.processGameChat(request);
        
        log.debug("GameService returned response length: {}", jsonResponse.length());
        log.debug("Response starts with error message: {}", jsonResponse.contains("Unfortunately, an error occurred"));
        
        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        log.info("Returning chat response for user: {}", user.getUsername());
        
        return ResponseEntity.ok(response);
    }

    @PostMapping("/session0/chat")
    public ResponseEntity<ChatMessage> sessionZeroChat(@RequestBody ChatRequest request, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Received Session 0 chat request from user: {}", user.getUsername());
        
        String sessionId = request.getSessionId();
        
        // Create campaign if it doesn't exist (first time entering session 0)
        ensureCampaignExists(sessionId, user);
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).build();
        }
        
        request.setSessionZero(Boolean.TRUE);
        String jsonResponse = gameService.processGameChat(request);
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
        return ResponseEntity.ok(Map.of("success", true));
    }
    
    @PostMapping("/summarize")
    public ResponseEntity<ChatMessage> summarize(@RequestBody SummarizeRequest request, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Received summarize request from user: {}, messages: {}", user.getUsername(), request.getMessages().size());
        
        // Validate campaign ownership
        if (!validateCampaignAccess(request.getSessionId(), user)) {
            return ResponseEntity.status(403).build();
        }
        
        String jsonResponse = gameService.generateSummary(request.getSessionId(), request.getMessages());
        log.info("Summary response length: {}", jsonResponse.length());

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
                0.30,        // inputUsdPerMillion
                2.50,        // outputUsdPerMillion
                0.075,       // explicitCacheIngestUsdPerMillion
                1.00         // explicitCacheStorageUsdPerMillionPerHour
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
}