package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.Abilities;
import com.dndwithai.model.game.HP;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.game.Skill;
import com.dndwithai.model.game.Spell;
import com.dndwithai.model.game.InventorySlot;
import com.dndwithai.model.game.Item;
import com.dndwithai.model.game.CustomItem;
import com.dndwithai.model.game.CampaignItem;
import com.dndwithai.model.game.SystemItem;
import com.dndwithai.repository.InventorySlotRepository;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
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
    private final ItemService itemService;
    private final InventorySlotRepository inventorySlotRepository;

    public record CharacterMeta(String id, String name, String cls, int lvl, String updatedAt, String campaignId) {
        // Constructor for backward compatibility if needed, or just use record canonical constructor
        public CharacterMeta(String id, String name, String cls, int lvl, String updatedAt) {
            this(id, name, cls, lvl, updatedAt, null);
        }
    }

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
        // Only list characters from "Shadow Campaigns" (the library)
        List<Campaign> shadowCampaigns = campaignRepository.findShadowCampaigns(user);
        List<CharacterMeta> out = new ArrayList<>();
        
        for (Campaign c : shadowCampaigns) {
            PlayerCard pc = c.getActivePlayerCard();
            if (pc != null) {
                // We use the shadow campaign ID as the reference for deletion, 
                // but the PlayerCard ID for reading content if needed.
                // The frontend expects 'id' to be something it can pass to 'readCharacter'.
                // readCharacter takes a playerCardId (as string).
                String id = pc.getId().toString();
                String name = pc.getName() != null ? pc.getName() : "Unknown";
                String cls = pc.getPlayerClass() != null ? pc.getPlayerClass() : "";
                int lvl = pc.getLevel() != null ? pc.getLevel() : 0;
                String updatedAt = c.getCreatedAt() != null ? c.getCreatedAt().toString() : java.time.Instant.now().toString();
                // We also pass the campaign ID so we can delete the shadow campaign easily
                CharacterMeta meta = new CharacterMeta(id, name, cls, lvl, updatedAt, c.getId().toString());
                out.add(meta);

                // Debug logging to correlate shadow campaigns and player cards
                try {
                    log.info("[Onboarding/listCharacters] user={} shadowCampaignId={} playerCardId={} name='{}' lvl={}",
                            user.getUsername(),
                            c.getId(),
                            pc.getId(),
                            name,
                            lvl);
                } catch (Exception ignore) {}
            }
        }
        
        // Sort by newest first
        out.sort((a, b) -> b.updatedAt().compareTo(a.updatedAt()));
        
        return out;
    }

    @Transactional(readOnly = true)
    public Optional<String> readCharacter(User user, String id) {
        try {
            log.info("[Onboarding/readCharacter] Request by user={} id={}", 
                    user != null ? user.getUsername() : "null", id);
            Long playerCardId = Long.parseLong(id);
            Optional<PlayerCard> pcOpt = playerCardRepository.findById(playerCardId);
            
            if (pcOpt.isEmpty()) {
                log.warn("[Onboarding/readCharacter] PlayerCard not found for id={}", id);
                return Optional.empty();
            }
            
            PlayerCard pc = pcOpt.get();
            if (!pc.getUser().getId().equals(user.getId())) {
                log.warn("[Onboarding/readCharacter] User mismatch for playerCard id={} cardUserId={} requestUserId={}",
                        id,
                        pc.getUser() != null ? pc.getUser().getId() : null,
                        user.getId());
                return Optional.empty();
            }
            
            // Serialize a lightweight, non-recursive snapshot of the player card to avoid
            // deep graph / circular reference issues during JSON serialization.
            LightweightPlayerCard snapshot = LightweightPlayerCard.from(pc);
            String json = objectMapper.writeValueAsString(snapshot);
            try {
                log.info("[Onboarding/readCharacter] Successfully serialized playerCard id={} for user={}", 
                        id, user.getUsername());
            } catch (Exception ignore) {}
            return Optional.of(json);
        } catch (Exception e) {
            log.error("[Onboarding/readCharacter] Failed to read character id={} for user={}", id,
                    user != null ? user.getUsername() : "null", e);
            return Optional.empty();
        }
    }

    /**
     * Lightweight, serialization-safe view of {@link PlayerCard} used for library previews.
     * This intentionally omits bidirectional associations (campaign, loot, spellSlots, customItems)
     * to avoid extremely deep / cyclic object graphs when converting to JSON.
     */
    private static final class LightweightPlayerCard {
        public String name;
        public String race;
        @com.fasterxml.jackson.annotation.JsonProperty("class")
        public String playerClass;
        public String background;
        public Integer level;
        public Integer exp;
        public String expLog;
        public Integer currency;
        public String currencyLog;
        public String chargesLog;
        public String consumablesLog;
        public String hpLog;
        public Boolean isUpdated;
        public Integer tempHP;

        public HP hp;
        public Abilities abilities;
        public java.util.Map<String, Skill> skills;
        public java.util.Map<String, Skill> savingThrows;
        public java.util.Map<String, String> defensesManual;
        public java.util.List<Spell> spells;
        public java.util.List<SimpleLootEntry> loot;

        static LightweightPlayerCard from(PlayerCard pc) {
            LightweightPlayerCard dto = new LightweightPlayerCard();
            dto.name = pc.getName();
            dto.race = pc.getRace();
            dto.playerClass = pc.getPlayerClass();
            dto.background = pc.getBackground();
            dto.level = pc.getLevel();
            dto.exp = pc.getExp();
            dto.expLog = pc.getExpLog();
            dto.currency = pc.getCurrency();
            dto.currencyLog = pc.getCurrencyLog();
            dto.chargesLog = pc.getChargesLog();
            dto.consumablesLog = pc.getConsumablesLog();
            dto.hpLog = pc.getHpLog();
            dto.isUpdated = pc.getIsUpdated();
            dto.tempHP = pc.getTempHP();

            dto.hp = pc.getHp();
            dto.abilities = pc.getAbilities();
            dto.skills = pc.getSkills();
            dto.savingThrows = pc.getSavingThrows();
            dto.defensesManual = pc.getDefensesManual();
            dto.spells = pc.getSpells();
            dto.loot = flattenLoot(pc);
            return dto;
        }

        private static List<SimpleLootEntry> flattenLoot(PlayerCard pc) {
            if (pc == null || pc.getLoot() == null || pc.getLoot().isEmpty()) {
                return Collections.emptyList();
            }
            List<SimpleLootEntry> loot = new ArrayList<>();
            for (InventorySlot slot : pc.getLoot()) {
                if (slot == null) continue;
                Item item = null;
                try {
                    item = slot.getItem();
                } catch (Exception ignore) {}
                if (item == null) continue;

                SimpleLootEntry entry = new SimpleLootEntry();
                try { entry.item_id_suggestion = item.getItemIdSuggestion(); } catch (Exception ignore) {}
                try { entry.name = item.getName(); } catch (Exception ignore) {}
                try { entry.type = item.getType(); } catch (Exception ignore) {}
                try { entry.description = item.getDescription(); } catch (Exception ignore) {}
                try { entry.template = item.getTemplate(); } catch (Exception ignore) {}
                try { entry.properties = sanitizeItemProperties(item.getProperties()); } catch (Exception ignore) {}
                try { entry.quantity = slot.getQuantity() != null ? slot.getQuantity() : 1; } catch (Exception ignore) {}
                try { entry.equipped = slot.getIsEquipped() != null ? slot.getIsEquipped() : Boolean.TRUE; } catch (Exception ignore) {}
                try { entry.attuned = slot.getIsAttuned() != null ? slot.getIsAttuned() : Boolean.FALSE; } catch (Exception ignore) {}
                loot.add(entry);
            }
            return loot;
        }

        private static Map<String, Object> sanitizeItemProperties(Map<String, Object> original) {
            if (original == null || original.isEmpty()) {
                return original;
            }
            Map<String, Object> copy = new LinkedHashMap<>(original);
            try {
                Object effects = copy.get("effects");
                if (effects instanceof List<?>) {
                    List<?> list = (List<?>) effects;
                    List<Object> sanitized = new ArrayList<>(list.size());
                    for (Object obj : list) {
                        if (obj instanceof Map<?, ?>) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> eff = new LinkedHashMap<>((Map<String, Object>) obj);
                            eff.remove("description");
                            sanitized.add(eff);
                        } else {
                            sanitized.add(obj);
                        }
                    }
                    copy.put("effects", sanitized);
                }
            } catch (Exception ignore) {}
            return copy;
        }

        @JsonAutoDetect(fieldVisibility = Visibility.ANY)
        private static final class SimpleLootEntry {
            private String item_id_suggestion;
            private String name;
            private Integer quantity;
            private String type;
            private String description;
            private String template;
            private Map<String, Object> properties;
            private Boolean equipped;
            private Boolean attuned;
        }
    }

    @Transactional(readOnly = true)
    public boolean characterExists(User user, String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        return playerCardRepository.existsLibraryCharacterByNameIgnoreCase(user, name);
    }

    @Transactional
    public PlayerCard saveCharacter(User user, String sessionId, String name, String playerCardJson) throws Exception {
        PlayerCard playerCard = objectMapper.readValue(playerCardJson, PlayerCard.class);
        // Always insert a brand-new PlayerCard row to avoid merging with previous corrupted data
        playerCard.setId(null);
        playerCard.setUser(user);
        sanitizeRelationalCollections(playerCard);
        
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
        playerCard.setId(null);
        playerCard.setUser(user);
        sanitizeRelationalCollections(playerCard);
        Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
        if (campaignOpt.isPresent() && campaignOpt.get().getUser().getId().equals(user.getId())) {
            playerCard.setCampaign(campaignOpt.get());
        }
        playerCard.setCampaignOnly(Boolean.TRUE);
        PlayerCard saved = playerCardRepository.save(playerCard);
        log.info("Saved campaign-only character for session {} and user {}", sessionId, user.getUsername());
        return saved;
    }

    private void sanitizeRelationalCollections(PlayerCard playerCard) {
        if (playerCard == null) return;
        if (playerCard.getLoot() != null && !playerCard.getLoot().isEmpty()) {
            log.info("[Onboarding] Dropping {} loot entries before saveCharacter to avoid null item refs", playerCard.getLoot().size());
        }
        playerCard.setLoot(null);
        playerCard.setCustomItems(null);
        playerCard.setSpellSlots(null);
    }

    @Transactional
    public Optional<PlayerCard> updateActivePlayerCardFromJson(User user, String sessionId, String playerCardJson) {
        try {
            log.debug("[Onboarding] updateActivePlayerCardFromJson: session={}, jsonLen={}", sessionId, playerCardJson != null ? playerCardJson.length() : 0);
            Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
            if (campaignOpt.isEmpty()) {
                log.warn("[Onboarding] Campaign not found for session {}", sessionId);
                return Optional.empty();
            }
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) {
                log.warn("[Onboarding] User mismatch for campaign {}", campaign.getId());
                return Optional.empty();
            }
            PlayerCard active = campaign.getActivePlayerCard();
            if (active == null) {
                log.warn("[Onboarding] No active player card for campaign {}", campaign.getId());
                return Optional.empty();
            }

            // Parse once and copy only safe scalar/JSONB fields; ignore relational collections (loot/customItems/spellSlots)
            var root = objectMapper.readTree(playerCardJson);
            int lootCount = root.has("loot") && root.get("loot").isArray() ? root.get("loot").size() : 0;
            int spellsCount = root.has("spells") && root.get("spells").isArray() ? root.get("spells").size() : 0;
            log.info("[Onboarding] Updating existing player card id={}: incoming loot={}, spells={}", active.getId(), lootCount, spellsCount);
            
            // Log loot count for debugging (removed verbose structure logging)

            // Scalars (do not overwrite with null/blank)
            if (root.has("name")) { String v = nullSafeText(root.get("name")); if (v != null) active.setName(v); }
            if (root.has("race")) { String v = nullSafeText(root.get("race")); if (v != null) active.setRace(v); }
            if (root.has("class")) { String v = nullSafeText(root.get("class")); if (v != null) active.setPlayerClass(v); }
            if (root.has("background")) { String v = nullSafeText(root.get("background")); if (v != null) active.setBackground(v); }
            if (root.has("level") && root.get("level").canConvertToInt()) active.setLevel(root.get("level").asInt());
            if (root.has("exp") && root.get("exp").canConvertToInt()) active.setExp(root.get("exp").asInt());
            if (root.has("expLog")) { String v = nullSafeText(root.get("expLog")); if (v != null) active.setExpLog(v); }
            if (root.has("currency") && root.get("currency").canConvertToInt()) active.setCurrency(root.get("currency").asInt());
            if (root.has("currencyLog")) { String v = nullSafeText(root.get("currencyLog")); if (v != null) active.setCurrencyLog(v); }
            if (root.has("chargesLog")) { String v = nullSafeText(root.get("chargesLog")); if (v != null) active.setChargesLog(v); }
            if (root.has("consumablesLog")) { String v = nullSafeText(root.get("consumablesLog")); if (v != null) active.setConsumablesLog(v); }
            if (root.has("hpLog")) { String v = nullSafeText(root.get("hpLog")); if (v != null) active.setHpLog(v); }
            if (root.has("isUpdated")) active.setIsUpdated(root.get("isUpdated").asBoolean(false));
            // tempHP as scalar; default to 0 when missing/null
            if (root.has("tempHP") && root.get("tempHP").canConvertToInt()) {
                active.setTempHP(root.get("tempHP").asInt());
            }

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
            if (root.has("savingThrows") && root.get("savingThrows").isObject()) {
                com.fasterxml.jackson.databind.JavaType t = objectMapper.getTypeFactory()
                        .constructMapType(java.util.Map.class, String.class, com.dndwithai.model.game.Skill.class);
                java.util.Map<String, com.dndwithai.model.game.Skill> savingThrows = objectMapper.convertValue(root.get("savingThrows"), t);
                active.setSavingThrows(savingThrows);
            }
            if (root.has("defensesManual") && root.get("defensesManual").isObject()) {
                com.fasterxml.jackson.databind.JavaType t2 = objectMapper.getTypeFactory()
                        .constructMapType(java.util.Map.class, String.class, String.class);
                java.util.Map<String, String> def = objectMapper.convertValue(root.get("defensesManual"), t2);
                active.setDefensesManual(def);
            }
            if (root.has("spells") && root.get("spells").isArray()) {
                // Avoid wiping spells when incoming list is empty (e.g., early autosave/partial state)
                if (root.get("spells").size() > 0) {
                    com.fasterxml.jackson.databind.JavaType lt = objectMapper.getTypeFactory()
                            .constructCollectionType(java.util.List.class, com.dndwithai.model.game.Spell.class);
                    java.util.List<com.dndwithai.model.game.Spell> spells = objectMapper.convertValue(root.get("spells"), lt);
                    active.setSpells(spells);
                } else {
                    log.info("[Onboarding] Skipping spells update for player {} (incoming list empty)", active.getId());
                }
            }

            // ===== Loot (Inventory) - MERGE with incoming snapshot =====
            if (root.has("loot") && root.get("loot").isArray()) {
                boolean replaceAllLoot = Boolean.parseBoolean(System.getProperty("dnd.replaceLootOnUpdate", "false"));
                java.util.List<InventorySlot> existing = inventorySlotRepository.findByPlayerCardId(active.getId());
                java.util.Map<String, InventorySlot> bySuggestion = new java.util.HashMap<>();
                for (InventorySlot s : existing) {
                    try {
                        String sugg = s.getItem() != null ? s.getItem().getItemIdSuggestion() : null;
                        if (sugg != null && !sugg.isBlank()) bySuggestion.putIfAbsent(sugg, s);
                    } catch (Exception ignore) {}
                }
                java.util.Set<String> seen = new java.util.HashSet<>();

                var lootArray = root.get("loot");
                for (int i = 0; i < lootArray.size(); i++) {
                    var node = lootArray.get(i);
                    String suggestion = null;
                    if (node.has("item_id_suggestion") && !node.get("item_id_suggestion").isNull()) {
                        suggestion = node.get("item_id_suggestion").asText();
                    } else if (node.has("grantedBy") && node.get("grantedBy").isObject()) {
                        var gb = node.get("grantedBy");
                        if (gb.has("suggestionId") && !gb.get("suggestionId").isNull()) {
                            suggestion = gb.get("suggestionId").asText();
                        }
                    }
                    if (suggestion == null || suggestion.isBlank()) {
                        try {
                            String name = node.has("name") ? node.get("name").asText("") : "item";
                            suggestion = (name == null || name.isBlank()) ? ("item_" + i) : name.trim().toLowerCase().replaceAll("[^a-z0-9_]+", "_");
                        } catch (Exception ignore) {
                            suggestion = "item_" + i;
                        }
                    }
                    seen.add(suggestion);

                    InventorySlot existingSlot = bySuggestion.get(suggestion);
                    if (existingSlot != null) {
                        // Update existing slot fields
                        int qty = existingSlot.getQuantity() != null ? existingSlot.getQuantity() : 1;
                        try { if (node.has("quantity") && node.get("quantity").canConvertToInt()) qty = Math.max(1, node.get("quantity").asInt()); } catch (Exception ignore) {}
                        existingSlot.setQuantity(qty);
                        boolean equipped = true; // default to equipped if not specified
                        try { if (node.has("equipped")) equipped = node.get("equipped").asBoolean(true); } catch (Exception ignore) {}
                        existingSlot.setIsEquipped(equipped);
                        // Preserve isAttuned unless explicitly provided (not present in current payloads)
                        try {
                            if (node.has("attuned")) existingSlot.setIsAttuned(node.get("attuned").asBoolean(existingSlot.getIsAttuned() != null && existingSlot.getIsAttuned()));
                        } catch (Exception ignore) {}
                        try { inventorySlotRepository.save(existingSlot); } catch (Exception e) {
                            log.warn("[Onboarding] Failed to update slot for '{}' (player {}): {}", suggestion, active.getId(), e.getMessage());
                        }

                        // Update the underlying Item with new properties from JSON
                        Item item = existingSlot.getItem();
                        if (item != null) {
                            boolean itemUpdated = false;
                            if (node.has("name") && !node.get("name").isNull() && !node.get("name").asText().isEmpty()) {
                                String newName = node.get("name").asText();
                                if (!newName.equals(item.getName())) {
                                    item.setName(newName);
                                    itemUpdated = true;
                                }
                            }
                            if (node.has("description") && !node.get("description").isNull()) {
                                String newDesc = node.get("description").asText();
                                if (!newDesc.equals(item.getDescription())) {
                                    item.setDescription(newDesc);
                                    itemUpdated = true;
                                }
                            }
                            if (node.has("template") && !node.get("template").isNull()) {
                                String newTemplate = node.get("template").asText();
                                if (!newTemplate.equals(item.getTemplate())) {
                                    item.setTemplate(newTemplate);
                                    itemUpdated = true;
                                }
                            }
                            if (node.has("type") && !node.get("type").isNull()) {
                                String newType = node.get("type").asText();
                                if (!newType.equals(item.getType())) {
                                    item.setType(newType);
                                    itemUpdated = true;
                                }
                            }
                            if (node.has("properties") && node.get("properties").isObject()) {
                                try {
                                    java.util.Map<String, Object> newProps = objectMapper.convertValue(
                                            node.get("properties"), objectMapper.getTypeFactory().constructMapType(java.util.Map.class, String.class, Object.class));
                                    if (!newProps.equals(item.getProperties())) {
                                        item.setProperties(newProps);
                                        itemUpdated = true;
                                    }
                                } catch (Exception e) {
                                    log.warn("[Onboarding] Failed to update item properties for '{}' (player {}): {}", suggestion, active.getId(), e.getMessage());
                                }
                            }

                            // Save the updated item if any changes were made
                            if (itemUpdated) {
                                try {
                                    if (item instanceof CustomItem) {
                                        itemService.updateCustomItem(item.getId(), (CustomItem) item);
                                    } else if (item instanceof CampaignItem) {
                                        itemService.updateCampaignItem(item.getId(), (CampaignItem) item);
                                    } else if (item instanceof SystemItem) {
                                        itemService.updateSystemItem(item.getId(), (SystemItem) item);
                                    }
                                    log.debug("[Onboarding] Updated item '{}' for player {}", suggestion, active.getId());
                                } catch (Exception e) {
                                    log.warn("[Onboarding] Failed to update item '{}' (player {}): {}", suggestion, active.getId(), e.getMessage());
                                }
                            }
                        }
                        continue;
                    }

                    // Resolve or create an Item
                    Item resolvedItem = null;
                    try {
                        java.util.Optional<Item> match = itemService.findItemByIdSuggestion(suggestion, campaign, active);
                        if (match.isPresent()) {
                            resolvedItem = match.get();
                        } else {
                            CustomItem ci = new CustomItem();
                            ci.setPlayerCard(active);
                            ci.setItemIdSuggestion(suggestion);
                            if (node.has("name")) ci.setName(node.get("name").asText("Unnamed Item"));
                            if (node.has("type")) ci.setType(node.get("type").asText("MISC_ITEM"));
                            if (node.has("description")) ci.setDescription(node.get("description").asText(null));
                            if (node.has("template")) ci.setTemplate(node.get("template").asText(null));
                            if (node.has("properties") && node.get("properties").isObject()) {
                                java.util.Map<String, Object> props = objectMapper.convertValue(
                                        node.get("properties"), objectMapper.getTypeFactory().constructMapType(java.util.Map.class, String.class, Object.class));
                                ci.setProperties(props);
                            } else {
                                ci.setProperties(java.util.Collections.emptyMap());
                            }
                            resolvedItem = itemService.createCustomItem(ci);
                        }
                    } catch (Exception e) {
                        log.warn("[Onboarding] Failed to resolve/create item for suggestion '{}': {}", suggestion, e.getMessage());
                        continue; // skip this loot entry
                    }

                    // Build new slot
                    InventorySlot slot = new InventorySlot();
                    slot.setPlayerCard(active);
                    slot.setItem(resolvedItem);
                    int qty = 1;
                    try { if (node.has("quantity") && node.get("quantity").canConvertToInt()) qty = Math.max(1, node.get("quantity").asInt()); } catch (Exception ignore) {}
                    slot.setQuantity(qty);
                    boolean equipped = true; // default equipped true for new items
                    try { if (node.has("equipped")) equipped = node.get("equipped").asBoolean(true); } catch (Exception ignore) {}
                    slot.setIsEquipped(equipped);
                    slot.setIsAttuned(false);

                    try { inventorySlotRepository.save(slot); } catch (Exception e) {
                        log.warn("[Onboarding] Failed to save inventory slot for item '{}' (player {}): {}", suggestion, active.getId(), e.getMessage());
                    }
                }

                if (replaceAllLoot) {
                    for (InventorySlot s : existing) {
                        try {
                            String sugg = s.getItem() != null ? s.getItem().getItemIdSuggestion() : null;
                            if (sugg != null && !seen.contains(sugg)) {
                                inventorySlotRepository.delete(s);
                            }
                        } catch (Exception ignore) {}
                    }
                }
            }

            if (active.getCampaignOnly() == null) active.setCampaignOnly(Boolean.TRUE);
            PlayerCard saved = playerCardRepository.save(active);
            int lootSizePost = 0;
            try { lootSizePost = saved.getLoot() != null ? saved.getLoot().size() : 0; } catch (Exception ignore) {}
            log.info("[Onboarding] Updated player card id={}, spells now={}, loot now={}",
                    saved.getId(), saved.getSpells() != null ? saved.getSpells().size() : 0, lootSizePost);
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
            log.debug("[Onboarding] ensureActivePlayerCardFromJson: session={}, jsonLen={}", sessionId, playerCardJson != null ? playerCardJson.length() : 0);
            Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
            if (campaignOpt.isEmpty()) {
                log.warn("[Onboarding] Campaign not found for session {}", sessionId);
                return Optional.empty();
            }
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) {
                log.warn("[Onboarding] User mismatch for campaign {}", campaign.getId());
                return Optional.empty();
            }

            // If active exists, delegate to merge path
            if (campaign.getActivePlayerCard() != null) {
                log.info("[Onboarding] Active player card exists (id={}), delegating to update path", campaign.getActivePlayerCard().getId());
                return updateActivePlayerCardFromJson(user, sessionId, playerCardJson);
            }

            // Parse JSON to inspect what we're receiving
            var root = objectMapper.readTree(playerCardJson);
            int lootCount = root.has("loot") && root.get("loot").isArray() ? root.get("loot").size() : 0;
            int spellsCount = root.has("spells") && root.get("spells").isArray() ? root.get("spells").size() : 0;
            log.info("[Onboarding] Creating NEW player card from JSON: loot={}, spells={}", lootCount, spellsCount);
            
            // Log loot count for debugging (removed verbose structure logging)

            // Create PlayerCard from JSON, preserving JSONB fields (spells). Loot is materialized below
            PlayerCard parsed = objectMapper.readValue(playerCardJson, PlayerCard.class);
            // Ensure INSERT even if incoming JSON contains an id from another database
            parsed.setId(null);

            int parsedLootSize = parsed.getLoot() != null ? parsed.getLoot().size() : 0;
            int parsedSpellsSize = parsed.getSpells() != null ? parsed.getSpells().size() : 0;
            log.info("[Onboarding] Parsed PlayerCard: loot={}, spells={}", parsedLootSize, parsedSpellsSize);

            // Clear relational collections prior to initial persist
            parsed.setLoot(null);
            parsed.setCustomItems(null);
            parsed.setSpellSlots(null);

            parsed.setUser(user);
            parsed.setCampaign(campaign);
            parsed.setCampaignOnly(Boolean.TRUE);

            PlayerCard saved = playerCardRepository.save(parsed);
            log.info("[Onboarding] Saved new player card id={}, spells={}", saved.getId(), saved.getSpells() != null ? saved.getSpells().size() : 0);

            // ===== Loot (Inventory) - materialize incoming JSON into InventorySlot entities for the new player card =====
            if (lootCount > 0) {
                java.util.List<InventorySlot> newSlots = new java.util.ArrayList<>();
                var lootArray = root.get("loot");
                for (int i = 0; i < lootArray.size(); i++) {
                    var node = lootArray.get(i);
                    String suggestion = null;
                    if (node.has("item_id_suggestion") && !node.get("item_id_suggestion").isNull()) {
                        suggestion = node.get("item_id_suggestion").asText();
                    } else if (node.has("grantedBy") && node.get("grantedBy").isObject()) {
                        var gb = node.get("grantedBy");
                        if (gb.has("suggestionId") && !gb.get("suggestionId").isNull()) {
                            suggestion = gb.get("suggestionId").asText();
                        }
                    }
                    if (suggestion == null || suggestion.isBlank()) {
                        try {
                            String name = node.has("name") ? node.get("name").asText("") : "item";
                            suggestion = (name == null || name.isBlank()) ? ("item_" + i) : name.trim().toLowerCase().replaceAll("[^a-z0-9_]+", "_");
                        } catch (Exception ignore) {
                            suggestion = "item_" + i;
                        }
                    }

                    Item resolvedItem = null;
                    try {
                        java.util.Optional<Item> match = itemService.findItemByIdSuggestion(suggestion, campaign, saved);
                        if (match.isPresent()) {
                            resolvedItem = match.get();
                        } else {
                            // Create a CustomItem for this player from JSON fields
                            CustomItem ci = new CustomItem();
                            ci.setPlayerCard(saved);
                            ci.setItemIdSuggestion(suggestion);
                            if (node.has("name")) ci.setName(node.get("name").asText("Unnamed Item"));
                            if (node.has("type")) ci.setType(node.get("type").asText("MISC_ITEM"));
                            if (node.has("description")) ci.setDescription(node.get("description").asText(null));
                            if (node.has("template")) ci.setTemplate(node.get("template").asText(null));
                            if (node.has("properties") && node.get("properties").isObject()) {
                                java.util.Map<String, Object> props = objectMapper.convertValue(
                                        node.get("properties"), objectMapper.getTypeFactory().constructMapType(java.util.Map.class, String.class, Object.class));
                                ci.setProperties(props);
                            } else {
                                ci.setProperties(java.util.Collections.emptyMap());
                            }
                            resolvedItem = itemService.createCustomItem(ci);
                        }
                    } catch (Exception e) {
                        log.warn("[Onboarding] (create) Failed to resolve/create item for suggestion '{}': {}", suggestion, e.getMessage());
                        continue;
                    }

                    InventorySlot slot = new InventorySlot();
                    slot.setPlayerCard(saved);
                    slot.setItem(resolvedItem);
                    int qty = 1;
                    try { if (node.has("quantity") && node.get("quantity").canConvertToInt()) qty = Math.max(1, node.get("quantity").asInt()); } catch (Exception ignore) {}
                    slot.setQuantity(qty);
                    boolean equipped = false;
                    try { if (node.has("equipped")) equipped = node.get("equipped").asBoolean(false); } catch (Exception ignore) {}
                    slot.setIsEquipped(equipped);
                    slot.setIsAttuned(false);

                    try {
                        InventorySlot savedSlot = inventorySlotRepository.save(slot);
                        newSlots.add(savedSlot);
                    } catch (Exception e) {
                        log.warn("[Onboarding] (create) Failed to save inventory slot for '{}' (player {}): {}", suggestion, saved.getId(), e.getMessage());
                    }
                }
                try {
                    saved.setLoot(newSlots);
                    saved = playerCardRepository.save(saved);
                    log.info("[Onboarding] (create) Loot persisted for new player {}: {} slots", saved.getId(), newSlots.size());
                } catch (Exception e) {
                    log.warn("[Onboarding] (create) Failed to attach loot list to player {}: {}", saved.getId(), e.getMessage());
                }
            }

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
