package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.User;
import com.dndwithai.model.dto.CampaignCreateRequest;
import com.dndwithai.model.dto.CampaignResponse;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.OnboardingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/campaigns")
@RequiredArgsConstructor
@Slf4j
public class CampaignController {

    private final CampaignService campaignService;
    private final OnboardingService onboardingService;

    @GetMapping
    public ResponseEntity<List<CampaignResponse>> getUserCampaigns(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting campaigns for user: {}", user.getUsername());

        List<Campaign> campaigns = campaignService.getUserCampaigns(user);
        List<CampaignResponse> responses = campaigns.stream()
                .map(this::convertToResponse)
                .toList();

        return ResponseEntity.ok(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CampaignResponse> getCampaign(@PathVariable Long id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting campaign {} for user: {}", id, user.getUsername());

        Optional<Campaign> campaignOpt = campaignService.getCampaignById(id);
        if (campaignOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        Campaign campaign = campaignOpt.get();

        // Check ownership
        if (!campaignService.isCampaignOwnedByUser(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        return ResponseEntity.ok(convertToResponse(campaign));
    }

    @GetMapping("/by-session/{sessionId}")
    public ResponseEntity<CampaignResponse> getCampaignBySessionId(@PathVariable String sessionId, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting campaign by sessionId '{}' for user: {}", sessionId, user.getUsername());

        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(convertToResponse(campaignOpt.get()));
    }

    // ==== Campaign Settings Endpoints (preferences, synopsis, notes) ====

    @PatchMapping("/by-session/{sessionId}/preferences")
    public ResponseEntity<Map<String, Object>> updatePreferences(
            @PathVariable String sessionId,
            @RequestBody Map<String, String> payload,
            Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String preferences = payload.get("preferences");
        log.info("[Preferences] PATCH request for sessionId={}, prefsLen={}, user={}",
                sessionId, preferences != null ? preferences.length() : "null", user.getUsername());

        // Validate ownership
        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            log.warn("[Preferences] Campaign not found or not owned: sessionId={}, user={}", sessionId, user.getUsername());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Campaign not found"));
        }

        try {
            Campaign updated = campaignService.updatePreferences(sessionId, preferences != null ? preferences : "");
            log.info("[Preferences] Successfully updated preferences for sessionId={}", sessionId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "preferences", updated.getPreferences() != null ? updated.getPreferences() : ""
            ));
        } catch (Exception e) {
            log.error("[Preferences] Failed to update preferences for sessionId={}", sessionId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @PatchMapping("/by-session/{sessionId}/synopsis")
    public ResponseEntity<Map<String, Object>> updateSynopsis(
            @PathVariable String sessionId,
            @RequestBody Map<String, String> payload,
            Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String synopsis = payload.get("synopsis");
        String incomingTrimmed = synopsis != null ? synopsis.trim() : "";
        log.info("[Synopsis] PATCH request for sessionId={}, synopsisLen={}, user={}",
                sessionId, synopsis != null ? synopsis.length() : "null", user.getUsername());

        // Validate ownership
        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            log.warn("[Synopsis] Campaign not found or not owned: sessionId={}, user={}", sessionId, user.getUsername());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Campaign not found"));
        }

        // PROTECTION: Log warning if trying to clear non-empty synopsis
        // The actual blocking happens in CampaignServiceImpl.updateSynopsis
        Campaign existing = campaignOpt.get();
        String existingSynopsis = existing.getSynopsis();
        if (incomingTrimmed.isEmpty() && existingSynopsis != null && !existingSynopsis.trim().isEmpty()) {
            log.warn("[Synopsis] ⚠️ Received empty synopsis for campaign with existing content! sessionId={}, existingLen={}. Will be blocked by service layer.",
                    sessionId, existingSynopsis.length());
        }

        try {
            Campaign updated = campaignService.updateSynopsis(sessionId, synopsis != null ? synopsis : "");
            log.info("[Synopsis] Synopsis update completed for sessionId={}, finalLen={}", 
                    sessionId, updated.getSynopsis() != null ? updated.getSynopsis().length() : 0);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "synopsis", updated.getSynopsis() != null ? updated.getSynopsis() : ""
            ));
        } catch (Exception e) {
            log.error("[Synopsis] Failed to update synopsis for sessionId={}", sessionId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @PatchMapping("/by-session/{sessionId}/player-notes")
    public ResponseEntity<Map<String, Object>> updatePlayerNotes(
            @PathVariable String sessionId,
            @RequestBody Map<String, String> payload,
            Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String playerNotes = payload.get("playerNotes");
        log.info("[PlayerNotes] PATCH request for sessionId={}, notesLen={}, user={}",
                sessionId, playerNotes != null ? playerNotes.length() : "null", user.getUsername());

        // Validate ownership
        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            log.warn("[PlayerNotes] Campaign not found or not owned: sessionId={}, user={}", sessionId, user.getUsername());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Campaign not found"));
        }

        try {
            Campaign updated = campaignService.updatePlayerNotes(sessionId, playerNotes != null ? playerNotes : "");
            log.info("[PlayerNotes] Successfully updated player notes for sessionId={}", sessionId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "playerNotes", updated.getPlayerNotes() != null ? updated.getPlayerNotes() : ""
            ));
        } catch (Exception e) {
            log.error("[PlayerNotes] Failed to update player notes for sessionId={}", sessionId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @PatchMapping("/by-session/{sessionId}/story-notes")
    public ResponseEntity<Map<String, Object>> updateStoryNotes(
            @PathVariable String sessionId,
            @RequestBody Map<String, String> payload,
            Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String storyNotes = payload.get("storyNotes");
        log.info("[StoryNotes] PATCH request for sessionId={}, notesLen={}, user={}",
                sessionId, storyNotes != null ? storyNotes.length() : "null", user.getUsername());

        // Validate ownership
        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            log.warn("[StoryNotes] Campaign not found or not owned: sessionId={}, user={}", sessionId, user.getUsername());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Campaign not found"));
        }

        try {
            Campaign updated = campaignService.updateStoryNotes(sessionId, storyNotes != null ? storyNotes : "");
            log.info("[StoryNotes] Successfully updated story notes for sessionId={}", sessionId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "storyNotes", updated.getStoryNotes() != null ? updated.getStoryNotes() : ""
            ));
        } catch (Exception e) {
            log.error("[StoryNotes] Failed to update story notes for sessionId={}", sessionId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    @PatchMapping("/by-session/{sessionId}/messages")
    public ResponseEntity<Map<String, Object>> updateChatMessages(
            @PathVariable String sessionId,
            @RequestBody Map<String, Object> payload,
            Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        List<Map<String, String>> messagesRaw = (List<Map<String, String>>) payload.get("messages");
        int messageCount = messagesRaw != null ? messagesRaw.size() : 0;
        log.info("[ChatMessages] PATCH request for sessionId={}, messageCount={}, user={}",
                sessionId, messageCount, user.getUsername());

        // Validate ownership
        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            log.warn("[ChatMessages] Campaign not found or not owned: sessionId={}, user={}", sessionId, user.getUsername());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Campaign not found"));
        }

        try {
            // Convert raw maps to ChatMessage objects
            List<ChatMessage> messages = new ArrayList<>();
            if (messagesRaw != null) {
                for (Map<String, String> msgMap : messagesRaw) {
                    String role = msgMap.get("role");
                    String content = msgMap.get("content");
                    if (role != null && content != null) {
                        messages.add(new ChatMessage(role, content));
                    }
                }
            }

            Campaign updated = campaignService.updateChatMessages(sessionId, messages);
            log.info("[ChatMessages] Successfully updated {} messages for sessionId={}", messages.size(), sessionId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "messageCount", messages.size()
            ));
        } catch (Exception e) {
            log.error("[ChatMessages] Failed to update chat messages for sessionId={}", sessionId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @PatchMapping("/by-session/{sessionId}/player-card")
    public ResponseEntity<Map<String, Object>> updatePlayerCard(
            @PathVariable String sessionId,
            @RequestBody Map<String, String> payload,
            Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String playerCardJson = payload.get("playerCardJson");
        log.info("[PlayerCard] PATCH request for sessionId={}, jsonLen={}, user={}",
                sessionId, playerCardJson != null ? playerCardJson.length() : "null", user.getUsername());

        // Validate ownership
        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            log.warn("[PlayerCard] Campaign not found or not owned: sessionId={}, user={}", sessionId, user.getUsername());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Campaign not found"));
        }

        if (playerCardJson == null || playerCardJson.isBlank()) {
            log.warn("[PlayerCard] Empty playerCardJson received for sessionId={}", sessionId);
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false, "error", "playerCardJson is required"));
        }

        try {
            // Use OnboardingService to create/update the player card
            Optional<PlayerCard> updated = onboardingService.ensureActivePlayerCardFromJson(user, sessionId, playerCardJson);
            if (updated.isPresent()) {
                log.info("[PlayerCard] Successfully updated player card for sessionId={}, playerCardId={}",
                        sessionId, updated.get().getId());
                return ResponseEntity.ok(Map.of(
                        "success", true,
                        "playerCardId", updated.get().getId()
                ));
            } else {
                log.warn("[PlayerCard] Failed to update player card for sessionId={}", sessionId);
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body(Map.of("success", false, "error", "Failed to update player card"));
            }
        } catch (Exception e) {
            log.error("[PlayerCard] Exception updating player card for sessionId={}", sessionId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @GetMapping("/{id}/validate")
    public ResponseEntity<Map<String, Object>> validateCampaign(@PathVariable Long id,
                                                                Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Validating campaign {} for user {}", id, user.getUsername());

        Optional<Campaign> campaignOpt = campaignService.getCampaignById(id);
        if (campaignOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of(
                            "valid", false,
                            "reason", "not_found"
                    ));
        }

        Campaign campaign = campaignOpt.get();
        if (!campaign.getUser().getId().equals(user.getId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of(
                            "valid", false,
                            "reason", "forbidden"
                    ));
        }

        return ResponseEntity.ok(Map.of(
                "valid", true,
                "id", campaign.getId(),
                "sessionId", campaign.getSessionId(),
                "sessionZeroCompleted", Boolean.TRUE.equals(campaign.getSessionZeroCompleted()),
                "onboardingCompleted", Boolean.TRUE.equals(campaign.getOnboardingCompleted())
        ));
    }

    @PostMapping
    public ResponseEntity<CampaignResponse> createCampaign(@Valid @RequestBody CampaignCreateRequest request,
                                                          Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Creating campaign '{}' for user: {}", request.getName(), user.getUsername());

        try {
            Campaign campaign = convertToEntity(request);
            Campaign created = campaignService.createCampaign(user, campaign);
            return ResponseEntity.status(HttpStatus.CREATED).body(convertToResponse(created));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to create campaign: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<CampaignResponse> updateCampaign(@PathVariable Long id,
                                                          @Valid @RequestBody CampaignCreateRequest request,
                                                          Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Updating campaign {} for user: {}", id, user.getUsername());

        // Check ownership
        if (!campaignService.isCampaignOwnedByUser(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            Optional<Campaign> existingOpt = campaignService.getCampaignById(id);
            if (existingOpt.isEmpty()) {
                return ResponseEntity.notFound().build();
            }

            Campaign existing = existingOpt.get();
            updateCampaignFromRequest(existing, request);
            Campaign updated = campaignService.updateCampaign(existing);
            return ResponseEntity.ok(convertToResponse(updated));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to update campaign: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteCampaign(@PathVariable Long id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Deleting campaign {} for user: {}", id, user.getUsername());

        // Check ownership
        if (!campaignService.isCampaignOwnedByUser(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            campaignService.deleteCampaign(id);
            return ResponseEntity.noContent().build();

        } catch (Exception e) {
            log.warn("Failed to delete campaign: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/recent")
    public ResponseEntity<List<CampaignResponse>> getRecentCampaigns(@RequestParam(defaultValue = "5") int limit,
                                                                    Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting {} recent campaigns for user: {}", limit, user.getUsername());

        List<Campaign> campaigns = campaignService.getRecentUserCampaigns(user, limit);
        List<CampaignResponse> responses = campaigns.stream()
                .map(this::convertToResponse)
                .toList();

        return ResponseEntity.ok(responses);
    }

    @PostMapping("/{id}/set-active-player-card")
    public ResponseEntity<CampaignResponse> setActivePlayerCard(@PathVariable Long id,
                                                               @RequestParam Long playerCardId,
                                                               Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Setting active player card {} for campaign {} for user: {}", playerCardId, id, user.getUsername());

        try {
            Campaign updated = campaignService.setActivePlayerCard(id, playerCardId, user);
            return ResponseEntity.ok(convertToResponse(updated));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to set active player card: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    // ==== Shadow Campaign (Your Characters Library) Endpoints ====

    @GetMapping("/shadow-count")
    public ResponseEntity<java.util.Map<String, Long>> getShadowCount(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("[ShadowCount] Request received for user: {}", user.getUsername());
        try {
            long count = campaignService.countShadows(user);
            log.info("[ShadowCount] Successfully counted shadows for user {}: {}", user.getUsername(), count);
            return ResponseEntity.ok(java.util.Map.of("count", count));
        } catch (Exception e) {
            log.error("[ShadowCount] Failed to count shadows for user {}", user.getUsername(), e);
            throw e;
        }
    }

    @PostMapping("/shadow-copy")
    public ResponseEntity<?> createShadowCopy(@RequestBody java.util.Map<String, Object> payload,
                                              Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String sourceSessionId = (String) payload.get("sessionId");
        boolean replaceOldest = Boolean.TRUE.equals(payload.get("replaceOldest"));
        boolean ignoreNameLimit = Boolean.TRUE.equals(payload.get("ignoreNameLimit"));
        
        log.info("[ShadowCopy] Request received - user: {}, sessionId: {}, replaceOldest: {}, ignoreNameLimit={}", 
                user.getUsername(), sourceSessionId, replaceOldest, ignoreNameLimit);
        
        if (sourceSessionId == null) {
            log.warn("[ShadowCopy] Missing sessionId in request payload");
            return ResponseEntity.badRequest().body(java.util.Map.of("error", "sessionId is required"));
        }
        
        // Validate ownership
        log.debug("[ShadowCopy] Checking if campaign exists for sessionId: {}", sourceSessionId);
        if (!campaignService.existsBySessionId(sourceSessionId)) {
            log.warn("[ShadowCopy] Campaign not found for sessionId: {}", sourceSessionId);
            return ResponseEntity.notFound().build();
        }
        
        log.debug("[ShadowCopy] Validating campaign ownership for user: {}", user.getUsername());
        Optional<Campaign> c = campaignService.getCampaignBySessionIdAndUser(sourceSessionId, user);
        if (c.isEmpty()) {
            log.warn("[ShadowCopy] Campaign ownership validation failed - user: {}, sessionId: {}", 
                    user.getUsername(), sourceSessionId);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        
        Campaign sourceCampaign = c.get();
        log.info("[ShadowCopy] Campaign found - id: {}, name: {}, activePlayerCardId: {}", 
                sourceCampaign.getId(), sourceCampaign.getName(), 
                sourceCampaign.getActivePlayerCard() != null ? sourceCampaign.getActivePlayerCard().getId() : "null");
        
        try {
            log.info("[ShadowCopy] Calling service to create shadow copy...");
            Optional<Campaign> shadowOpt = campaignService.createShadowCopy(sourceSessionId, replaceOldest, ignoreNameLimit);
            if (shadowOpt.isEmpty()) {
                log.info("[ShadowCopy] Duplicate character detected. Skipping new shadow campaign creation for user={}", 
                        user.getUsername());
                return ResponseEntity.ok(java.util.Map.of("success", true, "skipped", true));
            }
            Campaign shadow = shadowOpt.get();
            log.info("[ShadowCopy] Shadow copy created successfully - shadowId: {}, shadowName: {}", 
                    shadow.getId(), shadow.getName());
            return ResponseEntity.ok(java.util.Map.of("success", true, "id", shadow.getId()));
        } catch (IllegalStateException e) {
            log.warn("[ShadowCopy] IllegalStateException: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(java.util.Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            log.warn("[ShadowCopy] IllegalArgumentException: {}", e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[ShadowCopy] Unexpected error creating shadow copy for user: {}, sessionId: {}", 
                    user.getUsername(), sourceSessionId, e);
            return ResponseEntity.internalServerError().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/shadow/{id}")
    public ResponseEntity<?> deleteShadow(@PathVariable Long id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        
        if (!campaignService.isCampaignOwnedByUser(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        
        try {
            campaignService.deleteShadow(id);
            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            log.warn("Failed to delete shadow campaign {}", id, e);
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/shadow-clone")
    public ResponseEntity<?> cloneShadowToSession(@RequestBody java.util.Map<String, Object> payload,
                                                  Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        Long shadowId = payload.get("shadowId") instanceof Number ? ((Number) payload.get("shadowId")).longValue() : null;
        String targetSessionId = (String) payload.get("targetSessionId");

        log.info("[ShadowClone] HTTP POST /campaigns/shadow-clone user={} rawPayload={}", 
                user != null ? user.getUsername() : "null", payload);
        
        if (shadowId == null || targetSessionId == null) {
            log.warn("[ShadowClone] Bad request: missing shadowId or targetSessionId. shadowId={} targetSessionId={}",
                    shadowId, targetSessionId);
            return ResponseEntity.badRequest().build();
        }
        
        // Ownership checks
        if (!campaignService.isCampaignOwnedByUser(shadowId, user)) {
            log.warn("[ShadowClone] Forbidden: user does not own shadow campaign. user={} shadowId={}", 
                    user.getUsername(), shadowId);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        
        try {
            log.info("[ShadowClone] Invoking campaignService.cloneCharacterToSession shadowId={} targetSessionId={} user={}",
                    shadowId, targetSessionId, user.getUsername());
            Campaign clonedCampaign = campaignService.cloneCharacterToSession(shadowId, targetSessionId);
            log.info("[ShadowClone] cloneCharacterToSession completed successfully shadowId={} targetSessionId={} user={}",
                    shadowId, targetSessionId, user.getUsername());

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("campaignId", clonedCampaign.getId());
            response.put("sessionId", clonedCampaign.getSessionId());
            if (clonedCampaign.getActivePlayerCard() != null) {
                response.put("activePlayerCardId", clonedCampaign.getActivePlayerCard().getId());
            }
            response.put("name", clonedCampaign.getName());

            return ResponseEntity.ok(response);
        } catch (Exception e) {
             log.error("[ShadowClone] Failed to clone shadow. user={} shadowId={} targetSessionId={}",
                     user != null ? user.getUsername() : "null", shadowId, targetSessionId, e);
             return ResponseEntity.internalServerError().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    // Conversion methods
    private Campaign convertToEntity(CampaignCreateRequest request) {
        Campaign campaign = new Campaign();
        campaign.setSessionId(request.getSessionId());
        campaign.setName(request.getName());
        campaign.setAdventureSlug(request.getAdventureSlug());
        campaign.setDescription(request.getDescription());
        campaign.setPreferences(request.getPreferences());
        campaign.setSynopsis(request.getSynopsis());
        // Explicitly set hidden flag for normal campaigns created via this controller
        campaign.setIsHiddenCampaign(false);
        return campaign;
    }

    private void updateCampaignFromRequest(Campaign campaign, CampaignCreateRequest request) {
        if (request.getName() != null) {
            campaign.setName(request.getName());
        }
        if (request.getAdventureSlug() != null) {
            campaign.setAdventureSlug(request.getAdventureSlug());
        }
        if (request.getDescription() != null) {
            campaign.setDescription(request.getDescription());
        }
        if (request.getPreferences() != null) {
            campaign.setPreferences(request.getPreferences());
        }
        if (request.getSynopsis() != null) {
            campaign.setSynopsis(request.getSynopsis());
        }
    }

    private CampaignResponse convertToResponse(Campaign campaign) {
        CampaignResponse response = new CampaignResponse();
        response.setId(campaign.getId());
        response.setSessionId(campaign.getSessionId());
        response.setName(campaign.getName());
        response.setAdventureSlug(campaign.getAdventureSlug());
        response.setDescription(campaign.getDescription());
        response.setCreatedAt(campaign.getCreatedAt());
        response.setLastPlayed(campaign.getLastPlayed());
        response.setPreferences(campaign.getPreferences());
        response.setSynopsis(campaign.getSynopsis());
        response.setPlayerNotes(campaign.getPlayerNotes());
        response.setStoryNotes(campaign.getStoryNotes());
        response.setSessionZeroCompleted(campaign.getSessionZeroCompleted());
        response.setOnboardingCompleted(campaign.getOnboardingCompleted());
        response.setAdventureSummary(campaign.getAdventureSummary());

        // Set active player card ID if present
        if (campaign.getActivePlayerCard() != null) {
            response.setActivePlayerCardId(campaign.getActivePlayerCard().getId());
        }

        return response;
    }
}
