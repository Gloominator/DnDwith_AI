package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.OnboardingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequiredArgsConstructor
@Slf4j
public class OnboardingController {

    private final OnboardingService onboardingService;
    private final CampaignService campaignService;
    private final ObjectMapper objectMapper;

    @GetMapping("/onboarding")
    public Map<String, Object> getOnboarding(@RequestParam String sessionId, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return Map.of("onboarding", false, "error", "Unauthorized");
        }
        
        Map<String, Object> out = new HashMap<>();
        boolean completed = onboardingService.isOnboardingCompleted(sessionId);
        out.put("onboarding", completed);
        return out;
    }

    @PostMapping("/onboarding/commit")
    public ResponseEntity<?> commit(@RequestBody Map<String, Object> body, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String sessionId = (String) body.get("sessionId");
        String characterName = (String) body.get("characterName");
        Boolean overwrite = (Boolean) body.getOrDefault("overwrite", Boolean.FALSE);
        Boolean skipSave = (Boolean) body.getOrDefault("skipSave", Boolean.FALSE);
        Object playerCard = body.get("playerCard");
        log.info("[Onboarding/Commit] Received request sessionId={} name='{}' overwrite={} skipSave={}", sessionId, characterName, overwrite, skipSave);
        
        if (sessionId == null || characterName == null || playerCard == null) {
            log.warn("[Onboarding/Commit] Missing required fields sessionId? {} name? {} playerCard? {}", sessionId == null, characterName == null, playerCard == null);
            return ResponseEntity.badRequest().body(Map.of("error", "Missing required fields"));
        }
        
        // Validate campaign ownership
        if (!validateCampaignAccess(sessionId, user)) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized"));
        }
        
        try {
            String json = objectMapper.writeValueAsString(playerCard);
            log.debug("[Onboarding/Commit] Serialized playerCard JSON length={}", json != null ? json.length() : "null");
            // Minimal gate: required fields
            var node = objectMapper.readTree(json);
            var missing = new java.util.ArrayList<String>();
            if (!node.hasNonNull("name") || node.get("name").asText().isBlank()) missing.add("name");
            if (!node.hasNonNull("race") || node.get("race").asText().isBlank()) missing.add("race");
            if (!node.hasNonNull("class") || node.get("class").asText().isBlank()) missing.add("class");
            if (!node.hasNonNull("level") || node.get("level").asInt(0) < 1) missing.add("level");
            var abilities = node.get("abilities");
            String[] keys = {"str","dex","con","int","wis","cha"};
            boolean abilitiesOk = abilities != null && abilities.isObject();
            if (abilitiesOk) {
                for (String k : keys) {
                    if (!abilities.has(k) || !abilities.get(k).canConvertToInt()) { abilitiesOk = false; break; }
                }
            }
            if (!abilitiesOk) missing.add("abilities");
            boolean bonusOk = false;
            if (node.has("skills") && node.get("skills").isObject()) {
                var it = node.get("skills").fields();
                while (it.hasNext()) { var e = it.next(); if (e.getValue().has("proficient") && e.getValue().get("proficient").asBoolean(false)) { bonusOk = true; break; } }
            }
            if (!bonusOk && node.has("loot") && node.get("loot").isArray() && node.get("loot").size() > 0) bonusOk = true;
            if (!bonusOk && node.has("spells") && node.get("spells").isArray() && node.get("spells").size() > 0) bonusOk = true;
            if (!bonusOk && node.has("hp") && node.get("hp").has("current") && node.get("hp").has("maximum")) bonusOk = true;
            if (!bonusOk) missing.add("gameplay hooks (skills/loot/spells/hp)");
            if (!missing.isEmpty()) {
                log.warn("[Onboarding/Commit] Missing required payload pieces: {}", missing);
                return ResponseEntity.badRequest().body(Map.of("missing", missing));
            }

            Long resolvedPlayerCardId = null;

            if (Boolean.TRUE.equals(skipSave)) {
                // Premade flow: ensure/create a campaign-only active PlayerCard from JSON
                try {
                    var ensured = onboardingService.ensureActivePlayerCardFromJson(user, sessionId, json);
                    if (ensured.isPresent()) {
                        resolvedPlayerCardId = ensured.get().getId();
                        log.info("[Onboarding/Commit] Ensured campaign-only player card id={} for session {} (skipSave=true)", resolvedPlayerCardId, sessionId);
                    } else {
                        log.warn("[Onboarding/Commit] Failed to ensure campaign-only player card for session {}", sessionId);
                    }
                } catch (Exception e) {
                    log.warn("[Onboarding/Commit] Exception ensuring campaign-only player card for session {}", sessionId, e);
                }
            } else {
                // Library flow: save character to user's library and set as active for campaign
                boolean exists = onboardingService.characterExists(user, characterName);
                log.info("[Onboarding/Commit] characterExists(name='{}') -> {} (overwrite={})", characterName, exists, overwrite);
                if (!overwrite && exists) {
                    return ResponseEntity.status(409).body(Map.of("reason", "name_exists"));
                }
                com.dndwithai.model.game.PlayerCard savedCard = onboardingService.saveCharacter(user, sessionId, characterName, json);

                // Set as active player card for this campaign
                Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
                if (campaignOpt.isPresent() && savedCard != null) {
                    try {
                        campaignService.setActivePlayerCard(campaignOpt.get().getId(), savedCard.getId(), user);
                        resolvedPlayerCardId = savedCard.getId();
                        log.info("Set active player card {} for campaign {}", savedCard.getId(), campaignOpt.get().getId());
                    } catch (Exception e) {
                        log.warn("Failed to set active player card", e);
                    }
                }
            }

            onboardingService.markOnboardingCompleted(sessionId);
            java.util.Map<String, Object> out = new java.util.HashMap<>();
            out.put("success", Boolean.TRUE);
            if (resolvedPlayerCardId != null) out.put("playerCardId", resolvedPlayerCardId);
            return ResponseEntity.ok(out);
        } catch (Exception e) {
            log.error("[Onboarding/Commit] Commit failed (sessionId={}, name='{}', overwrite={}, skipSave={})", sessionId, characterName, overwrite, skipSave, e);
            return ResponseEntity.internalServerError().body(Map.of("error", "commit_failed"));
        }
    }

    @GetMapping("/characters")
    public Map<String, Object> list(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("[Characters/List] Listing characters for user={}", user.getUsername());
        List<OnboardingService.CharacterMeta> list = onboardingService.listCharacters(user);
        try {
            log.info("[Characters/List] Found {} shadow characters for user={}", 
                    list != null ? list.size() : 0, user.getUsername());
        } catch (Exception ignore) {}
        return Map.of("items", list);
    }

    @GetMapping("/characters/all")
    public Map<String, Object> listAll(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        List<OnboardingService.CharacterMeta> list = onboardingService.listCharacters(user);
        return Map.of("items", list);
    }

    @GetMapping("/characters/read")
    public ResponseEntity<?> read(@RequestParam String id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("[Characters/Read] HTTP GET /characters/read id={} user={}", id, user.getUsername());
        return onboardingService.readCharacter(user, id)
            .<ResponseEntity<?>>map(json -> {
                log.info("[Characters/Read] Returning playerCard id={} for user={}", id, user.getUsername());
                return ResponseEntity.ok(Map.of("id", id, "playerCard", json));
            })
            .orElseGet(() -> {
                log.warn("[Characters/Read] PlayerCard not found or not accessible. id={} user={}", id, user.getUsername());
                return ResponseEntity.notFound().build();
            });
    }
    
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
}


