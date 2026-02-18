package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessageEntity;
import com.dndwithai.model.User;
import com.dndwithai.model.save.SaveData;
import com.dndwithai.model.game.AdventureSummary;
import com.dndwithai.model.game.AdventureUnit;
import com.dndwithai.model.game.PlayerCard;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.model.multiplayer.ParticipantStatus;
import com.dndwithai.repository.MultiplayerParticipantRepository;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.GameService;
import com.dndwithai.repository.PlayerCardRepository;
import com.dndwithai.repository.ChatMessageRepository;
import com.dndwithai.service.OnboardingService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequiredArgsConstructor
@Slf4j
public class SavesController {

    private final CampaignService campaignService;
    private final GameService gameService;
    private final ObjectMapper objectMapper;
    private final PlayerCardRepository playerCardRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final OnboardingService onboardingService;
    private final MultiplayerParticipantRepository participantRepository;

    @GetMapping("/saves")
    @Transactional(readOnly = true)
    public List<SaveData> list(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Listing campaigns for user: {}", user.getUsername());
        
        List<Campaign> campaigns = campaignService.getUserCampaigns(user);
        return campaigns.stream()
                .map(this::convertCampaignToSaveData)
                .collect(Collectors.toList());
    }

    @GetMapping("/saves/read")
    @Transactional(readOnly = true)
    public ResponseEntity<SaveData> read(Authentication authentication, @RequestParam String id) {
        User user = (User) authentication.getPrincipal();
        log.info("Reading campaign {} for user: {}", id, user.getUsername());
        
        try {
            Long campaignId = Long.parseLong(id);
            Optional<Campaign> campaignOpt = campaignService.getCampaignById(campaignId);
            
            if (campaignOpt.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            
            Campaign campaign = campaignOpt.get();
            MultiplayerParticipant guestParticipant = null;
            if (!campaign.getUser().getId().equals(user.getId())) {
                // Allow multiplayer participants to read the host's campaign
                Optional<MultiplayerParticipant> participant = participantRepository.findByCampaignIdAndUserId(campaignId, user.getId());
                if (participant.isEmpty() || participant.get().getStatus() == ParticipantStatus.LEFT) {
                    return ResponseEntity.status(403).build();
                }
                guestParticipant = participant.get();
                log.info("[SavesRead] Multiplayer participant {} accessing campaign {} as guest", user.getUsername(), campaignId);
            }
            
            // Fallback: if active player card is not set, try to recover one and set it as active
            if (campaign.getActivePlayerCard() == null) {
                try {
                    var pcs = playerCardRepository.findTopByCampaignAndCampaignOnlyTrueOrderByIdDesc(campaign);
                    if (pcs.isPresent()) {
                        campaign.setActivePlayerCard(pcs.get());
                        campaignService.updateCampaign(campaign);
                        log.info("[SaveData] Fallback: set latest campaign-only player card {} as active for campaign {}", pcs.get().getId(), campaign.getId());
                    } else {
                        log.warn("[SaveData] No campaign-only player card found for campaign {}", campaign.getId());
                        // Try any player card linked to this campaign
                        var anyCards = playerCardRepository.findByCampaignId(campaign.getId());
                        if (anyCards != null && !anyCards.isEmpty()) {
                            // Pick the highest id (most recent)
                            var candidate = anyCards.stream().max(java.util.Comparator.comparingLong(pc -> pc.getId())).orElse(null);
                            if (candidate != null) {
                                campaign.setActivePlayerCard(candidate);
                                campaignService.updateCampaign(campaign);
                                log.info("[SaveData] Fallback-2: set latest player card {} as active for campaign {}", candidate.getId(), campaign.getId());
                            }
                        } else {
                            log.warn("[SaveData] No player cards at all for campaign {}", campaign.getId());
                        }
                    }
                } catch (Exception e) {
                    log.warn("[SaveData] Fallback failed to set active player card for campaign {}", campaign.getId(), e);
                }
            }

            if (campaign.getActivePlayerCard() != null) {
                try {
                    log.info("[SaveData] Active player card for campaign {}: id={}, name={}",
                            campaign.getId(),
                            campaign.getActivePlayerCard().getId(),
                            campaign.getActivePlayerCard().getName());
                } catch (Exception e) {
                    log.warn("[SaveData] Could not log active player card details for campaign {}", campaign.getId(), e);
                }
            } else {
                log.warn("[SaveData] Campaign {} has no active player card before conversion", campaign.getId());
            }

            // First conversion attempt
            SaveData result = convertCampaignToSaveData(campaign);
            if (result.getPlayerCardJson() == null) {
                log.warn("[SaveData] playerCardJson is NULL after first conversion for campaign {}. Inspecting repository for candidates...", campaign.getId());
                try {
                    var all = playerCardRepository.findByCampaignId(campaign.getId());
                    log.info("[SaveData] Campaign {} has {} player cards in DB", campaign.getId(), all == null ? 0 : all.size());
                    if (all != null && !all.isEmpty()) {
                        var ids = all.stream().map(pc -> pc.getId().toString()).collect(java.util.stream.Collectors.joining(","));
                        log.info("[SaveData] Player card IDs for campaign {} => [{}]", campaign.getId(), ids);
                        // Choose the most recent (max id)
                        var candidate = all.stream().max(java.util.Comparator.comparingLong(pc -> pc.getId())).orElse(null);
                        if (candidate != null) {
                            campaign.setActivePlayerCard(candidate);
                            campaignService.updateCampaign(campaign);
                            log.info("[SaveData] Repair: set active player card to id={} name='{}' for campaign {}", candidate.getId(), candidate.getName(), campaign.getId());
                            // Convert again
                            result = convertCampaignToSaveData(campaign);
                            if (result.getPlayerCardJson() == null) {
                                log.warn("[SaveData] playerCardJson is STILL NULL after repair for campaign {}", campaign.getId());
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("[SaveData] Exception while repairing player card for campaign {}", campaign.getId(), e);
                }
            }

            // If snapshot appears thin (no loot and no spells), suppress playerCardJson so FE can fall back to session HERO
            try {
                if (result != null && result.getPlayerCardJson() != null && !result.getPlayerCardJson().isBlank()) {
                    var node = objectMapper.readTree(result.getPlayerCardJson());
                    boolean hasLoot = node.has("loot") && node.get("loot").isArray() && node.get("loot").size() > 0;
                    boolean hasSpells = node.has("spells") && node.get("spells").isArray() && node.get("spells").size() > 0;
                    if (!hasLoot && !hasSpells) {
                        log.info("[SaveData] Suppressing thin playerCardJson for campaign {} to preserve FE session HERO", campaign.getId());
                        result.setPlayerCardJson(null);
                    }
                }
            } catch (Exception ignore) {}

            // For multiplayer guests, substitute their own character card from MultiplayerParticipant
            if (guestParticipant != null && guestParticipant.getPlayerCard() != null) {
                try {
                    PlayerCard guestCard = guestParticipant.getPlayerCard();
                    String guestCardJson = serializePlayerCardSnapshot(guestCard, campaign);
                    if (guestCardJson != null && !guestCardJson.isBlank()) {
                        result.setPlayerCardJson(guestCardJson);
                        log.info("[SavesRead] Substituted guest player card: id={}, name='{}', len={} for user {} in campaign {}",
                                guestCard.getId(), guestCard.getName(), guestCardJson.length(),
                                user.getUsername(), campaignId);
                    } else {
                        log.warn("[SavesRead] Guest player card serialized to empty for participant {} in campaign {}",
                                guestParticipant.getId(), campaignId);
                    }
                } catch (Exception e) {
                    log.warn("[SavesRead] Failed to serialize guest player card for participant {} in campaign {}",
                            guestParticipant.getId(), campaignId, e);
                }
            }

            // Final return with debug summary
            try {
                String pcLen = result.getPlayerCardJson() == null ? "null" : String.valueOf(result.getPlayerCardJson().length());
                int msgs = result.getMessages() == null ? 0 : result.getMessages().size();
                log.info("[SaveData] Returning campaign {} -> sessionId={}, playerCardLen={}, messages={} ",
                        campaign.getId(), result.getSessionId(), pcLen, msgs);
                try {
                    Long ts = extractLastLocalEditAt(result.getPlayerCardJson());
                    log.info("[Read] Debug: lastLocalEditAt={}", ts);
                } catch (Exception ignore) {}
            } catch (Exception ignore) {}
            return ResponseEntity.ok(result);
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PostMapping("/saves/upsert")
    @Transactional
    public ResponseEntity<SaveData> upsert(Authentication authentication, @RequestBody SaveData payload) {
        User user = (User) authentication.getPrincipal();
        log.info("Upserting campaign '{}' for user: {}", payload.getName(), user.getUsername());
        // Debug lengths of incoming text fields
        try {
            String prefsLen = payload.getPreferences() == null ? "null" : String.valueOf(payload.getPreferences().length());
            String synopsisLen = payload.getSynopsis() == null ? "null" : String.valueOf(payload.getSynopsis().length());
            String pcLen = payload.getPlayerCardJson() == null ? "null" : String.valueOf(payload.getPlayerCardJson().length());
            int msgs = payload.getMessages() == null ? 0 : payload.getMessages().size();
            log.info("[Upsert] Incoming payload id={}, slug='{}', prefsLen={}, synopsisLen={}, playerCardLen={}, messages={}", payload.getId(), payload.getAdventureSlug(), prefsLen, synopsisLen, pcLen, msgs);
            try {
                Long incomingTs = extractLastLocalEditAt(payload.getPlayerCardJson());
                log.info("[Upsert] Incoming playerCard.lastLocalEditAt={}", incomingTs);
            } catch (Exception ignore) {}
        } catch (Exception e) {
            log.warn("[Upsert] Failed to log incoming payload field lengths", e);
        }
        
        try {
            Campaign campaign;
            if (payload.getId() != null && !payload.getId().isBlank()) {
                // Update existing
                try {
                    Long campaignId = Long.parseLong(payload.getId());
                    Optional<Campaign> existing = campaignService.getCampaignById(campaignId);
                    if (existing.isPresent() && existing.get().getUser().getId().equals(user.getId())) {
                        campaign = existing.get();
                        updateCampaignFromSaveData(campaign, payload);
                    } else {
                        return ResponseEntity.status(403).build();
                    }
                } catch (NumberFormatException e) {
                    return ResponseEntity.badRequest().build();
                }
            } else {
                // Create new
                campaign = new Campaign();
                if (payload.getSessionId() != null && !payload.getSessionId().isBlank()) {
                    campaign.setSessionId(payload.getSessionId());
                    log.info("[Upsert] Using client-supplied sessionId={} for new campaign", payload.getSessionId());
                }
                updateCampaignFromSaveData(campaign, payload);
                campaign = campaignService.createCampaign(user, campaign);
            }
            
            // After updates, log campaign field lengths before persisting
            try {
                String prefsLen = campaign.getPreferences() == null ? "null" : String.valueOf(campaign.getPreferences().length());
                String synopsisLen = campaign.getSynopsis() == null ? "null" : String.valueOf(campaign.getSynopsis().length());
                log.info("[Upsert] Before save campaign id={}, prefsLen={}, synopsisLen={}", campaign.getId(), prefsLen, synopsisLen);
            } catch (Exception e) {
                log.warn("[Upsert] Failed to log campaign field lengths before save", e);
            }

            campaign = campaignService.updateCampaign(campaign);
            // Ensure active player card if snapshot provided
            try {
                String sessionId = campaign.getSessionId();
                String pcJson = payload.getPlayerCardJson();
                if (pcJson != null && !pcJson.isBlank() && sessionId != null && !sessionId.isBlank()) {
                    var ensured = onboardingService.ensureActivePlayerCardFromJson(user, sessionId, pcJson);
                    if (ensured.isPresent()) {
                        log.info("[Upsert] Ensured active player card id={} for campaign {}", ensured.get().getId(), campaign.getId());
                    } else {
                        log.warn("[Upsert] Failed to ensure active player card for campaign {}", campaign.getId());
                    }
                }
            } catch (Exception e) {
                log.warn("[Upsert] Exception ensuring active player card from JSON", e);
            }
            SaveData out = convertCampaignToSaveData(campaign);
            try {
                String pcLen = out.getPlayerCardJson() == null ? "null" : String.valueOf(out.getPlayerCardJson().length());
                int msgs = out.getMessages() == null ? 0 : out.getMessages().size();
                log.info("[Upsert] Persisted campaign id={}, sessionId={}, playerCardLen={}, messages={}", campaign.getId(), out.getSessionId(), pcLen, msgs);
                try {
                    Long storedTs = extractLastLocalEditAt(out.getPlayerCardJson());
                    log.info("[Upsert] Out snapshot debug: lastLocalEditAt={}", storedTs);
                } catch (Exception ignore) {}
            } catch (Exception ignore) {}
            return ResponseEntity.ok(out);
        } catch (Exception e) {
            log.error("Failed to upsert campaign", e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Safely extract lastLocalEditAt from a playerCardJson string (if present and numeric).
     */
    private Long extractLastLocalEditAt(String json) {
        try {
            if (json == null || json.isBlank()) return null;
            var node = objectMapper.readTree(json);
            var ts = node.get("lastLocalEditAt");
            if (ts != null && ts.isNumber()) return ts.asLong();
            return null;
        } catch (Exception e) {
            log.warn("[Debug] Failed to parse lastLocalEditAt from playerCardJson", e);
            return null;
        }
    }

    /**
     * Update summary units (chunks) and re-aggregate the display strings.
     * Used by the summary editor to save chunk-level edits.
     */
    @PostMapping("/saves/{id}/summary")
    @Transactional
    public ResponseEntity<AdventureSummary> updateSummaryUnits(
            Authentication authentication,
            @PathVariable String id,
            @RequestBody SummaryUnitsUpdateRequest request) {
        User user = (User) authentication.getPrincipal();
        log.info("Updating summary units for campaign {} for user: {}", id, user.getUsername());
        
        try {
            Long campaignId = Long.parseLong(id);
            Optional<Campaign> campaignOpt = campaignService.getCampaignById(campaignId);
            
            if (campaignOpt.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) {
                return ResponseEntity.status(403).build();
            }
            
            AdventureSummary updated = gameService.updateSummaryUnits(
                campaignId, 
                request.getHistoryUnits(), 
                request.getRelationshipsUnits()
            );
            
            return ResponseEntity.ok(updated);
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().build();
        } catch (Exception e) {
            log.error("Failed to update summary units for campaign {}", id, e);
            return ResponseEntity.internalServerError().build();
        }
    }

    // Request DTO for summary units update
    @lombok.Data
    public static class SummaryUnitsUpdateRequest {
        private List<AdventureUnit> historyUnits;
        private List<AdventureUnit> relationshipsUnits;
    }

    @DeleteMapping("/saves")
    public ResponseEntity<?> delete(Authentication authentication, @RequestParam String id) {
        User user = (User) authentication.getPrincipal();
        log.info("Deleting campaign {} for user: {}", id, user.getUsername());
        
        try {
            Long campaignId = Long.parseLong(id);
            Optional<Campaign> campaign = campaignService.getCampaignById(campaignId);
            
            if (campaign.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            
            if (!campaign.get().getUser().getId().equals(user.getId())) {
                return ResponseEntity.status(403).build();
            }
            
            campaignService.deleteCampaign(campaignId);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (Exception e) {
            log.error("Failed to delete campaign", e);
            return ResponseEntity.internalServerError().body(Map.of("success", false));
        }
    }

    @GetMapping("/saves/export")
    @Transactional(readOnly = true)
    public ResponseEntity<String> exportAll(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Exporting all campaigns for user: {}", user.getUsername());
        
        try {
            List<Campaign> campaigns = campaignService.getUserCampaignsWithDetails(user);
            List<SaveData> saveDataList = campaigns.stream()
                    .map(this::convertCampaignToSaveDataFull)
                    .collect(Collectors.toList());
            String json = objectMapper.writeValueAsString(saveDataList);
            return ResponseEntity.ok(json);
        } catch (Exception e) {
            log.error("Failed to export campaigns", e);
            return ResponseEntity.ok("[]");
        }
    }

    @PostMapping("/saves/import")
    public ResponseEntity<List<SaveData>> importAll(Authentication authentication, @RequestBody String json) {
        User user = (User) authentication.getPrincipal();
        log.info("Importing campaigns for user: {}", user.getUsername());
        
        try {
            List<SaveData> incoming = objectMapper.readValue(
                json == null ? "[]" : json, 
                new TypeReference<List<SaveData>>(){}
            );
            
            for (SaveData saveData : incoming) {
                Campaign campaign = new Campaign();
                campaign.setSessionId(UUID.randomUUID().toString());
                updateCampaignFromSaveData(campaign, saveData);
                campaign = campaignService.createCampaign(user, campaign);

                // Import chat messages
                if (saveData.getMessages() != null && !saveData.getMessages().isEmpty()) {
                    log.info("[Import] Importing {} chat messages for campaign {}", saveData.getMessages().size(), campaign.getId());
                    int index = 0;
                    for (com.dndwithai.model.ChatMessage msgDto : saveData.getMessages()) {
                        ChatMessageEntity entity = ChatMessageEntity.fromDto(msgDto, campaign, index++);
                        chatMessageRepository.save(entity);
                    }
                } else {
                    log.info("[Import] No chat messages to import for campaign {}", campaign.getId());
                }

                // If the import includes a player card snapshot, attach it as the active card
                try {
                    String pcJson = saveData.getPlayerCardJson();
                    if (pcJson != null && !pcJson.isBlank()) {
                        var ensured = onboardingService.ensureActivePlayerCardFromJson(user, campaign.getSessionId(), pcJson);
                        if (ensured.isPresent()) {
                            log.info("[Import] Attached player card id={} to imported campaign {}", ensured.get().getId(), campaign.getId());
                        } else {
                            log.warn("[Import] Failed to attach player card to imported campaign {}", campaign.getId());
                        }
                    } else {
                        log.info("[Import] No playerCardJson provided for imported campaign '{}'", campaign.getName());
                    }
                } catch (Exception e) {
                    log.warn("[Import] Exception while attaching player card for campaign {}", campaign.getId(), e);
                }
            }
            
            // Use a transactional read-only service method to fetch and initialize all necessary data (chat history, player cards)
            // This avoids LazyInitializationException without requiring this controller method to be transactional,
            // preventing rollback of the import if the subsequent read fails or triggers a rollback-only state.
            List<Campaign> allCampaigns = campaignService.getUserCampaignsWithDetails(user);
            List<SaveData> result = allCampaigns.stream()
                    .map(this::convertCampaignToSaveData)
                    .collect(Collectors.toList());
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            log.error("Failed to import campaigns", e);
            return ResponseEntity.badRequest().body(List.of());
        }
    }

    private SaveData convertCampaignToSaveData(Campaign campaign) {
        try {
            log.info("[SaveData] convertCampaignToSaveData start for campaign id={}, hasActivePC={}", campaign.getId(), campaign.getActivePlayerCard() != null);
        } catch (Exception ignore) {}
        SaveData data = new SaveData();
        data.setId(campaign.getId().toString());
        data.setSessionId(campaign.getSessionId());  // Include sessionId for frontend
        data.setName(campaign.getName());
        data.setAdventureSlug(campaign.getAdventureSlug());
        data.setCreatedAt(campaign.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        data.setLastPlayed(campaign.getLastPlayed().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        data.setPreferences(campaign.getPreferences());
        data.setSynopsis(campaign.getSynopsis());
        data.setPlayerNotes(campaign.getPlayerNotes());
        data.setStoryNotes(campaign.getStoryNotes());
        data.setAdventureSummary(campaign.getAdventureSummary());
        
        // Get active player card if exists
        if (campaign.getActivePlayerCard() != null) {
            try {
                try {
                    // Log sizes to verify initialization state before snapshot
                    int lootSize = 0;
                    int spellsSize = 0;
                    try { if (campaign.getActivePlayerCard().getLoot() != null) lootSize = campaign.getActivePlayerCard().getLoot().size(); } catch (Exception e) { log.warn("[SaveData] loot size read failed before snapshot", e); }
                    try { if (campaign.getActivePlayerCard().getSpells() != null) spellsSize = campaign.getActivePlayerCard().getSpells().size(); } catch (Exception e) { log.warn("[SaveData] spells size read failed before snapshot", e); }
                    log.info("[SaveData] Active PC sizes before snapshot: loot={}, spells={}", lootSize, spellsSize);
                } catch (Exception ignore) {}
                String playerCardJson = serializePlayerCardSnapshot(campaign.getActivePlayerCard(), campaign);
                if (playerCardJson != null && !playerCardJson.isBlank()) {
                    data.setPlayerCardJson(playerCardJson);
                    log.info("[SaveData] Campaign {} has activePlayerCard: {} (length: {})",
                            campaign.getId(),
                            campaign.getActivePlayerCard().getName(),
                            playerCardJson.length());
                } else {
                    log.warn("[SaveData] Player card snapshot for campaign {} serialized to empty/null", campaign.getId());
                }
            } catch (Exception e) {
                log.warn("[SaveData] Failed to serialize player card snapshot for campaign {}", campaign.getId(), e);
            }
        } else {
            log.warn("[SaveData] Campaign {} has NO activePlayerCard set!", campaign.getId());
        }
        
        // Get chat messages - capped at 100 most recent for performance
        // Fetch descending (most recent first), then reverse to ascending for display
        List<ChatMessageEntity> recentMessages = chatMessageRepository.findTop100ByCampaignOrderByMessageIndexDesc(campaign);
        
        // Debug: Get total message count and compare with lastSummarizedMessageIndex
        long totalMessageCount = chatMessageRepository.countByCampaign(campaign);
        int lastSummarizedIdx = (campaign.getAdventureSummary() != null && campaign.getAdventureSummary().getLastSummarizedMessageIndex() != null) 
            ? campaign.getAdventureSummary().getLastSummarizedMessageIndex() 
            : -1;
        log.info("[Summary Debug] SAVE DATA LOAD - Campaign {}: totalDbMessages={}, lastSummarizedIdx={}, returningMessages={}", 
            campaign.getId(), totalMessageCount, lastSummarizedIdx, 
            recentMessages != null ? recentMessages.size() : 0);
        
        if (totalMessageCount > 100) {
            log.warn("[Summary Debug] ⚠️ POTENTIAL DISCREPANCY: Campaign {} has {} total messages but frontend will only receive last 100. Frontend message count will NOT match actual DB indices!", 
                campaign.getId(), totalMessageCount);
        }
        
        if (recentMessages != null && !recentMessages.isEmpty()) {
            java.util.Collections.reverse(recentMessages); // Now oldest-first for display
            // Log the index range of messages being returned
            int firstIdx = recentMessages.get(0).getMessageIndex();
            int lastIdx = recentMessages.get(recentMessages.size() - 1).getMessageIndex();
            log.info("[Summary Debug] Messages being returned: indices [{} - {}], count={}", firstIdx, lastIdx, recentMessages.size());
            
            List<com.dndwithai.model.ChatMessage> messages = recentMessages.stream()
                    .map(msg -> new com.dndwithai.model.ChatMessage(msg.getRole(), msg.getContent()))
                    .collect(Collectors.toList());
            data.setMessages(messages);
        } else {
            log.info("[SaveData] Campaign {} has NO chat messages in database", campaign.getId());
        }
        
        return data;
    }

    /**
     * Full conversion for exports - includes ALL chat messages (no cap).
     * Use getUserCampaignsWithDetails() to ensure chatMessages are initialized.
     */
    private SaveData convertCampaignToSaveDataFull(Campaign campaign) {
        SaveData data = new SaveData();
        data.setId(campaign.getId().toString());
        data.setSessionId(campaign.getSessionId());
        data.setName(campaign.getName());
        data.setAdventureSlug(campaign.getAdventureSlug());
        data.setCreatedAt(campaign.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        data.setLastPlayed(campaign.getLastPlayed().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        data.setPreferences(campaign.getPreferences());
        data.setSynopsis(campaign.getSynopsis());
        data.setPlayerNotes(campaign.getPlayerNotes());
        data.setStoryNotes(campaign.getStoryNotes());
        data.setAdventureSummary(campaign.getAdventureSummary());
        
        // Get active player card if exists
        if (campaign.getActivePlayerCard() != null) {
            try {
                String playerCardJson = serializePlayerCardSnapshot(campaign.getActivePlayerCard(), campaign);
                if (playerCardJson != null && !playerCardJson.isBlank()) {
                    data.setPlayerCardJson(playerCardJson);
                }
            } catch (Exception e) {
                log.warn("[Export] Failed to serialize player card for campaign {}", campaign.getId(), e);
            }
        }
        
        // Get ALL chat messages for export (no cap)
        if (campaign.getChatMessages() != null && !campaign.getChatMessages().isEmpty()) {
            log.info("[Export] Campaign {} exporting {} chat messages (full history)", campaign.getId(), campaign.getChatMessages().size());
            List<com.dndwithai.model.ChatMessage> messages = campaign.getChatMessages().stream()
                    .map(msg -> new com.dndwithai.model.ChatMessage(msg.getRole(), msg.getContent()))
                    .collect(Collectors.toList());
            data.setMessages(messages);
        }
        
        return data;
    }

    private void updateCampaignFromSaveData(Campaign campaign, SaveData data) {
        if (data.getName() != null) campaign.setName(data.getName());
        if (data.getAdventureSlug() != null) campaign.setAdventureSlug(data.getAdventureSlug());
        if (data.getPreferences() != null) campaign.setPreferences(data.getPreferences());
        if (data.getSynopsis() != null) campaign.setSynopsis(data.getSynopsis());
        if (data.getPlayerNotes() != null) campaign.setPlayerNotes(data.getPlayerNotes());
        if (data.getStoryNotes() != null) campaign.setStoryNotes(data.getStoryNotes());
        if (data.getAdventureSummary() != null) campaign.setAdventureSummary(data.getAdventureSummary());
        
        // Note: playerCardJson and messages are handled separately through other services
    }

    /**
     * Serialize a player card into a safe JSON snapshot for the save data.
     * Removes back-references to avoid infinite recursion and lazy proxy issues.
     */
    private String serializePlayerCardSnapshot(PlayerCard card, Campaign campaign) {
        try {
            // Ensure lazy collections are initialized within the transactional scope
            try { if (card.getLoot() != null) { card.getLoot().size(); } } catch (Exception ignore) {}
            try {
                int lootSize = card.getLoot() == null ? -1 : card.getLoot().size();
                int spellsSize = card.getSpells() == null ? -1 : card.getSpells().size();
                log.info("[SaveData] serialize snapshot: pcId={}, lootSize={}, spellsSize={}", card.getId(), lootSize, spellsSize);
            } catch (Exception e) {
                log.warn("[SaveData] snapshot pre-log failed", e);
            }
            PlayerCardSnapshot s = new PlayerCardSnapshot();
            s.id = card.getId();
            s.hp = card.getHp();
            s.hpLog = card.getHpLog();
            s.currency = card.getCurrency();
            s.currencyLog = card.getCurrencyLog();
            s.chargesLog = card.getChargesLog();
            s.consumablesLog = card.getConsumablesLog();
            s.name = card.getName();
            s.race = card.getRace();
            s.playerClass = card.getPlayerClass();
            s.background = card.getBackground();
            s.level = card.getLevel();
            s.exp = card.getExp();
            s.expLog = card.getExpLog();
            // Flatten loot to a simple serializable structure to avoid lazy proxies and recursion
            try {
                java.util.List<SimpleLootEntry> lootOut = new java.util.ArrayList<>();
                if (card.getLoot() != null) {
                    for (com.dndwithai.model.game.InventorySlot slot : card.getLoot()) {
                        if (slot == null) continue;
                        com.dndwithai.model.game.Item it = null;
                        try { it = slot.getItem(); } catch (Exception ignore) {}
                        if (it == null) continue;
                        SimpleLootEntry e = new SimpleLootEntry();
                        try { e.item_id_suggestion = it.getItemIdSuggestion(); } catch (Exception ignore) {}
                        try { e.name = it.getName(); } catch (Exception ignore) {}
                        try { e.type = it.getType(); } catch (Exception ignore) {}
                        try { e.description = it.getDescription(); } catch (Exception ignore) {}
                        try { e.template = it.getTemplate(); } catch (Exception ignore) {}
                        try {
                            // Sanitize properties for snapshot (remove editor-only effect descriptions)
                            e.properties = sanitizeItemPropertiesForSnapshot(it.getProperties());
                        } catch (Exception ignore) {}
                        try { e.quantity = slot.getQuantity() != null ? slot.getQuantity() : 1; } catch (Exception ignore) {}
                        try { e.equipped = slot.getIsEquipped() != null ? slot.getIsEquipped() : Boolean.TRUE; } catch (Exception ignore) {}
                        lootOut.add(e);
                    }
                }
                s.loot = lootOut;
            } catch (Exception ex) {
                log.warn("[SaveData] Failed to flatten loot for snapshot", ex);
            }
            s.spells = card.getSpells();
            s.abilities = card.getAbilities();
            s.skills = card.getSkills();
            s.savingThrows = card.getSavingThrows();
            s.tempHP = card.getTempHP();
            s.defensesManual = card.getDefensesManual();
            s.isUpdated = card.getIsUpdated();
            s.campaignOnly = card.getCampaignOnly();
            // Use campaign's lastPlayed timestamp as proxy for player card modification time
            // This gets updated whenever the campaign is modified
            if (campaign.getLastPlayed() != null) {
                s.lastLocalEditAt = campaign.getLastPlayed().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            }
            return objectMapper.writeValueAsString(s);
        } catch (Exception e) {
            log.warn("[SaveData] serializePlayerCardSnapshot failed", e);
            return null;
        }
    }

    /**
     * Create a sanitized copy of the item's properties for snapshot serialization.
     * Removes editor-only fields (like effect.description) so they don't persist into saves.
     */
    private java.util.Map<String, Object> sanitizeItemPropertiesForSnapshot(java.util.Map<String, Object> original) {
        if (original == null) return null;
        java.util.Map<String, Object> copy = new java.util.LinkedHashMap<>(original);
        try {
            Object effects = copy.get("effects");
            if (effects instanceof java.util.List<?>) {
                java.util.List<?> list = (java.util.List<?>) effects;
                java.util.List<Object> sanitized = new java.util.ArrayList<>(list.size());
                for (Object o : list) {
                    if (o instanceof java.util.Map<?, ?>) {
                        @SuppressWarnings("unchecked")
                        java.util.Map<String, Object> eff = new java.util.LinkedHashMap<>((java.util.Map<String, Object>) o);
                        // Remove editor-facing description from effect
                        eff.remove("description");
                        sanitized.add(eff);
                    } else {
                        sanitized.add(o);
                    }
                }
                copy.put("effects", sanitized);
            }
        } catch (Exception ignore) {}
        return copy;
    }

    // Minimal snapshot DTO to avoid cyclic references (no user/campaign fields)
    @JsonAutoDetect(fieldVisibility = Visibility.ANY)
    private static class PlayerCardSnapshot {
        private Long id;
        private com.dndwithai.model.game.HP hp;
        private String hpLog;
        private Integer currency;
        private String currencyLog;
        private String chargesLog;
        private String consumablesLog;
        private String name;
        private String race;
        @JsonProperty("class")
        private String playerClass;
        private String background;
        private Integer level;
        private Integer exp;
        private String expLog;
        private java.util.List<SimpleLootEntry> loot;
        private java.util.List<com.dndwithai.model.game.Spell> spells;
        private com.dndwithai.model.game.Abilities abilities;
        private java.util.Map<String, com.dndwithai.model.game.Skill> skills;
        private java.util.Map<String, com.dndwithai.model.game.Skill> savingThrows;
        private Integer tempHP;
        private java.util.Map<String, String> defensesManual;
        private Boolean isUpdated;
        private Boolean campaignOnly;
        private Long lastLocalEditAt;  // Added to preserve timestamp for reconciliation
    }

    // Minimal serializable loot entry compatible with FE shape
    @JsonAutoDetect(fieldVisibility = Visibility.ANY)
    private static class SimpleLootEntry {
        private String item_id_suggestion;
        private String name;
        private Integer quantity;
        private String type;
        private String description;
        private String template;
        private java.util.Map<String, Object> properties;
        private Boolean equipped;
    }

    /**
     * Delete a specific chat message by campaign ID and message index.
     * After deletion, re-indexes remaining messages to maintain contiguous indices.
     */
    @DeleteMapping("/saves/{campaignId}/messages/{messageIndex}")
    @Transactional
    public ResponseEntity<?> deleteMessage(
            Authentication authentication,
            @PathVariable Long campaignId,
            @PathVariable Integer messageIndex) {
        User user = (User) authentication.getPrincipal();
        log.info("[DeleteMessage] User {} deleting message at index {} from campaign {}", 
                user.getUsername(), messageIndex, campaignId);
        
        try {
            Optional<Campaign> campaignOpt = campaignService.getCampaignById(campaignId);
            
            if (campaignOpt.isEmpty()) {
                log.warn("[DeleteMessage] Campaign {} not found", campaignId);
                return ResponseEntity.notFound().build();
            }
            
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) {
                log.warn("[DeleteMessage] User {} not authorized for campaign {}", user.getUsername(), campaignId);
                return ResponseEntity.status(403).build();
            }
            
            // Find the message to delete
            Optional<ChatMessageEntity> messageOpt = chatMessageRepository.findByCampaignAndMessageIndex(campaign, messageIndex);
            if (messageOpt.isEmpty()) {
                log.warn("[DeleteMessage] Message at index {} not found in campaign {}", messageIndex, campaignId);
                return ResponseEntity.notFound().build();
            }
            
            // Delete the message
            chatMessageRepository.delete(messageOpt.get());
            log.info("[DeleteMessage] Deleted message id={} at index {} from campaign {}", 
                    messageOpt.get().getId(), messageIndex, campaignId);
            
            // Re-index remaining messages (decrement indices > deleted index)
            List<ChatMessageEntity> toReindex = chatMessageRepository
                    .findByCampaignAndMessageIndexGreaterThanOrderByMessageIndexAsc(campaign, messageIndex);
            for (ChatMessageEntity msg : toReindex) {
                msg.setMessageIndex(msg.getMessageIndex() - 1);
                chatMessageRepository.save(msg);
            }
            log.info("[DeleteMessage] Re-indexed {} messages after deletion", toReindex.size());
            
            long remaining = chatMessageRepository.countByCampaign(campaign);
            return ResponseEntity.ok(Map.of(
                "success", true, 
                "deletedIndex", messageIndex,
                "remainingCount", remaining
            ));
        } catch (Exception e) {
            log.error("[DeleteMessage] Failed to delete message", e);
            return ResponseEntity.internalServerError().body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    /**
     * Bulk delete messages from a specific index onwards (for regeneration - removes last N messages).
     * Useful when regenerating: delete from the user's message index to the end.
     */
    @DeleteMapping("/saves/{campaignId}/messages")
    @Transactional
    public ResponseEntity<?> deleteMessagesFromIndex(
            Authentication authentication,
            @PathVariable Long campaignId,
            @RequestParam Integer fromIndex) {
        User user = (User) authentication.getPrincipal();
        log.info("[DeleteMessages] User {} deleting messages from index {} in campaign {}", 
                user.getUsername(), fromIndex, campaignId);
        
        try {
            Optional<Campaign> campaignOpt = campaignService.getCampaignById(campaignId);
            
            if (campaignOpt.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) {
                return ResponseEntity.status(403).build();
            }
            
            // Find and delete all messages from the specified index onwards
            List<ChatMessageEntity> toDelete = chatMessageRepository
                    .findByCampaignAndMessageIndexGreaterThanOrderByMessageIndexAsc(campaign, fromIndex - 1);
            
            int deletedCount = toDelete.size();
            chatMessageRepository.deleteAll(toDelete);
            log.info("[DeleteMessages] Deleted {} messages from index {} onwards in campaign {}", 
                    deletedCount, fromIndex, campaignId);
            
            long remaining = chatMessageRepository.countByCampaign(campaign);
            return ResponseEntity.ok(Map.of(
                "success", true, 
                "deletedCount", deletedCount,
                "remainingCount", remaining
            ));
        } catch (Exception e) {
            log.error("[DeleteMessages] Failed to delete messages", e);
            return ResponseEntity.internalServerError().body(Map.of("success", false, "error", e.getMessage()));
        }
    }
}


