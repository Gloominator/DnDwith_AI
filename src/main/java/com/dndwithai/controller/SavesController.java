package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessageEntity;
import com.dndwithai.model.User;
import com.dndwithai.model.save.SaveData;
import com.dndwithai.service.CampaignService;
import com.dndwithai.repository.CampaignRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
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
    private final CampaignRepository campaignRepository;
    private final ObjectMapper objectMapper;

    @GetMapping("/saves")
    public List<SaveData> list(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Listing campaigns for user: {}", user.getUsername());
        
        List<Campaign> campaigns = campaignService.getUserCampaigns(user);
        return campaigns.stream()
                .map(this::convertCampaignToSaveData)
                .collect(Collectors.toList());
    }

    @GetMapping("/saves/read")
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
            if (!campaign.getUser().getId().equals(user.getId())) {
                return ResponseEntity.status(403).build();
            }
            
            return ResponseEntity.ok(convertCampaignToSaveData(campaign));
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PostMapping("/saves/upsert")
    public ResponseEntity<SaveData> upsert(Authentication authentication, @RequestBody SaveData payload) {
        User user = (User) authentication.getPrincipal();
        log.info("Upserting campaign '{}' for user: {}", payload.getName(), user.getUsername());
        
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
                campaign.setSessionId(UUID.randomUUID().toString());
                updateCampaignFromSaveData(campaign, payload);
                campaign = campaignService.createCampaign(user, campaign);
            }
            
            campaign = campaignService.updateCampaign(campaign);
            return ResponseEntity.ok(convertCampaignToSaveData(campaign));
        } catch (Exception e) {
            log.error("Failed to upsert campaign", e);
            return ResponseEntity.badRequest().build();
        }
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
    public ResponseEntity<String> exportAll(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Exporting all campaigns for user: {}", user.getUsername());
        
        try {
            List<Campaign> campaigns = campaignService.getUserCampaigns(user);
            List<SaveData> saveDataList = campaigns.stream()
                    .map(this::convertCampaignToSaveData)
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
                campaignService.createCampaign(user, campaign);
            }
            
            List<Campaign> allCampaigns = campaignService.getUserCampaigns(user);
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
        SaveData data = new SaveData();
        data.setId(campaign.getId().toString());
        data.setName(campaign.getName());
        data.setAdventureSlug(campaign.getAdventureSlug());
        data.setCreatedAt(campaign.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        data.setLastPlayed(campaign.getLastPlayed().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        data.setPreferences(campaign.getPreferences());
        data.setSynopsis(campaign.getSynopsis());
        data.setAdventureSummary(campaign.getAdventureSummary());
        
        // Get active player card if exists
        if (campaign.getActivePlayerCard() != null) {
            try {
                data.setPlayerCardJson(objectMapper.writeValueAsString(campaign.getActivePlayerCard()));
            } catch (Exception e) {
                log.warn("Failed to serialize player card", e);
            }
        }
        
        // Get chat messages if exists
        if (campaign.getChatMessages() != null && !campaign.getChatMessages().isEmpty()) {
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
        if (data.getAdventureSummary() != null) campaign.setAdventureSummary(data.getAdventureSummary());
        
        // Note: playerCardJson and messages are handled separately through other services
    }
}


