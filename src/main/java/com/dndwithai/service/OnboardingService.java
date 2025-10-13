package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class OnboardingService {

    private final ObjectMapper objectMapper;
    private final PlayerCardRepository playerCardRepository;
    private final CampaignRepository campaignRepository;
    private final CampaignService campaignService;

    public record CharacterMeta(String id, String name, String cls, int lvl, String updatedAt) {}

    // ==== Onboarding tracking - DATABASE ONLY ====

    public boolean isOnboardingCompleted(String sessionId) {
        try {
            Optional<Campaign> campaign = campaignService.getCampaignBySessionId(sessionId);
            return campaign.isPresent() && Boolean.TRUE.equals(campaign.get().getOnboardingCompleted());
        } catch (Exception e) {
            log.warn("Could not check campaign onboarding status for session {}", sessionId, e);
            return false;
        }
    }

    public void markOnboardingCompleted(String sessionId) {
        try {
            campaignService.markOnboardingCompleted(sessionId);
            log.info("Marked onboarding completed for session: {}", sessionId);
        } catch (Exception e) {
            log.error("Failed to mark onboarding completed for session {}", sessionId, e);
        }
    }

    // ==== Character persistence (for new character creation flow - uses database) ====

    @Transactional(readOnly = true)
    public List<CharacterMeta> listCharacters(User user) {
        List<PlayerCard> playerCards = playerCardRepository.findByUserOrderByIdDesc(user);
        List<CharacterMeta> out = new ArrayList<>();
        
        for (PlayerCard pc : playerCards) {
            String id = pc.getId().toString();
            String name = pc.getName() != null ? pc.getName() : "Unknown";
            String cls = pc.getPlayerClass() != null ? pc.getPlayerClass() : "";
            int lvl = pc.getLevel() != null ? pc.getLevel() : 0;
            String updatedAt = java.time.Instant.now().toString();
            out.add(new CharacterMeta(id, name, cls, lvl, updatedAt));
        }
        
        return out;
    }

    @Transactional(readOnly = true)
    public Optional<String> readCharacter(User user, String id) {
        try {
            Long playerCardId = Long.parseLong(id);
            Optional<PlayerCard> pcOpt = playerCardRepository.findById(playerCardId);
            
            if (pcOpt.isEmpty()) {
                return Optional.empty();
            }
            
            PlayerCard pc = pcOpt.get();
            if (!pc.getUser().getId().equals(user.getId())) {
                return Optional.empty();
            }
            
            String json = objectMapper.writeValueAsString(pc);
            return Optional.of(json);
        } catch (Exception e) {
            log.error("Failed to read character", e);
            return Optional.empty();
        }
    }

    @Transactional(readOnly = true)
    public boolean characterExists(User user, String name) {
        return playerCardRepository.existsByUserAndName(user, name);
    }

    @Transactional
    public PlayerCard saveCharacter(User user, String sessionId, String name, String playerCardJson) throws Exception {
        PlayerCard playerCard = objectMapper.readValue(playerCardJson, PlayerCard.class);
        playerCard.setUser(user);
        
        Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
        if (campaignOpt.isPresent() && campaignOpt.get().getUser().getId().equals(user.getId())) {
            playerCard.setCampaign(campaignOpt.get());
        }
        
        PlayerCard saved = playerCardRepository.save(playerCard);
        log.info("Saved character '{}' for user {}", name, user.getUsername());
        return saved;
    }

    @Transactional
    public PlayerCard saveCampaignOnlyCharacter(User user, String sessionId, String playerCardJson) throws Exception {
        PlayerCard playerCard = objectMapper.readValue(playerCardJson, PlayerCard.class);
        playerCard.setUser(user);
        Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
        if (campaignOpt.isPresent() && campaignOpt.get().getUser().getId().equals(user.getId())) {
            playerCard.setCampaign(campaignOpt.get());
        }
        playerCard.setCampaignOnly(Boolean.TRUE);
        PlayerCard saved = playerCardRepository.save(playerCard);
        log.info("Saved campaign-only character for session {} and user {}", sessionId, user.getUsername());
        return saved;
    }

    @Transactional
    public Optional<PlayerCard> updateActivePlayerCardFromJson(User user, String sessionId, String playerCardJson) {
        try {
            Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
            if (campaignOpt.isEmpty()) return Optional.empty();
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) return Optional.empty();
            PlayerCard active = campaign.getActivePlayerCard();
            if (active == null) return Optional.empty();

            // Parse once and copy only safe scalar/JSONB fields; ignore relational collections (loot/customItems/spellSlots)
            var root = objectMapper.readTree(playerCardJson);

            // Scalars
            if (root.has("name")) active.setName(nullSafeText(root.get("name")));
            if (root.has("race")) active.setRace(nullSafeText(root.get("race")));
            if (root.has("class")) active.setPlayerClass(nullSafeText(root.get("class")));
            if (root.has("background")) active.setBackground(nullSafeText(root.get("background")));
            if (root.has("level") && root.get("level").canConvertToInt()) active.setLevel(root.get("level").asInt());
            if (root.has("exp") && root.get("exp").canConvertToInt()) active.setExp(root.get("exp").asInt());
            if (root.has("expLog")) active.setExpLog(nullSafeText(root.get("expLog")));
            if (root.has("currency") && root.get("currency").canConvertToInt()) active.setCurrency(root.get("currency").asInt());
            if (root.has("currencyLog")) active.setCurrencyLog(nullSafeText(root.get("currencyLog")));
            if (root.has("chargesLog")) active.setChargesLog(nullSafeText(root.get("chargesLog")));
            if (root.has("hpLog")) active.setHpLog(nullSafeText(root.get("hpLog")));
            if (root.has("isUpdated")) active.setIsUpdated(root.get("isUpdated").asBoolean(false));

            // Embedded structs
            if (root.has("hp") && root.get("hp").isObject()) {
                var hp = objectMapper.treeToValue(root.get("hp"), com.dndwithai.model.game.HP.class);
                active.setHp(hp);
            }
            if (root.has("abilities") && root.get("abilities").isObject()) {
                var abilities = objectMapper.treeToValue(root.get("abilities"), com.dndwithai.model.game.Abilities.class);
                active.setAbilities(abilities);
            }

            // JSONB maps/collections
            if (root.has("skills") && root.get("skills").isObject()) {
                com.fasterxml.jackson.databind.JavaType t = objectMapper.getTypeFactory()
                        .constructMapType(java.util.Map.class, String.class, com.dndwithai.model.game.Skill.class);
                java.util.Map<String, com.dndwithai.model.game.Skill> skills = objectMapper.convertValue(root.get("skills"), t);
                active.setSkills(skills);
            }
            if (root.has("defensesManual") && root.get("defensesManual").isObject()) {
                com.fasterxml.jackson.databind.JavaType t2 = objectMapper.getTypeFactory()
                        .constructMapType(java.util.Map.class, String.class, String.class);
                java.util.Map<String, String> def = objectMapper.convertValue(root.get("defensesManual"), t2);
                active.setDefensesManual(def);
            }
            if (root.has("spells") && root.get("spells").isArray()) {
                com.fasterxml.jackson.databind.JavaType lt = objectMapper.getTypeFactory()
                        .constructCollectionType(java.util.List.class, com.dndwithai.model.game.Spell.class);
                java.util.List<com.dndwithai.model.game.Spell> spells = objectMapper.convertValue(root.get("spells"), lt);
                active.setSpells(spells);
            }

            if (active.getCampaignOnly() == null) active.setCampaignOnly(Boolean.TRUE);
            PlayerCard saved = playerCardRepository.save(active);
            return Optional.of(saved);
        } catch (Exception e) {
            log.warn("Failed to update active player card from JSON for session {}", sessionId, e);
            return Optional.empty();
        }
    }

    private String nullSafeText(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || node.isNull()) return null;
        String s = node.asText();
        return (s == null || s.isBlank()) ? null : s;
    }

    /**
     * Ensure the campaign has an active player card. If one exists, merge JSON into it.
     * If none exists, create a campaign-only PlayerCard from JSON while sanitizing fields that
     * could violate constraints (e.g., loot -> InventorySlot with null item_id). Sets the card active.
     */
    @Transactional
    public Optional<PlayerCard> ensureActivePlayerCardFromJson(User user, String sessionId, String playerCardJson) {
        try {
            Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
            if (campaignOpt.isEmpty()) return Optional.empty();
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) return Optional.empty();

            // If active exists, delegate to merge path
            if (campaign.getActivePlayerCard() != null) {
                return updateActivePlayerCardFromJson(user, sessionId, playerCardJson);
            }

            // Create a minimal PlayerCard from JSON, but DO NOT persist loot/spellSlots/customItems from JSON
            PlayerCard parsed = objectMapper.readValue(playerCardJson, PlayerCard.class);
            // Sanitize collections that map to relational tables to avoid null FKs
            parsed.setLoot(null);           // InventorySlot relations – don't import from JSON here
            parsed.setCustomItems(null);    // Custom items – create later via editor flow
            parsed.setSpellSlots(null);     // Slot entities – not imported from JSON

            parsed.setUser(user);
            parsed.setCampaign(campaign);
            parsed.setCampaignOnly(Boolean.TRUE);

            PlayerCard saved = playerCardRepository.save(parsed);
            try {
                campaignService.setActivePlayerCard(campaign.getId(), saved.getId(), user);
                log.info("[Onboarding] Created and set active player card {} for campaign {} (session {})", saved.getId(), campaign.getId(), sessionId);
            } catch (Exception e) {
                log.warn("[Onboarding] Failed to set active player card after create", e);
            }
            return Optional.of(saved);
        } catch (Exception e) {
            log.warn("Failed to ensure active player card from JSON for session {}", sessionId, e);
            return Optional.empty();
        }
    }
}


