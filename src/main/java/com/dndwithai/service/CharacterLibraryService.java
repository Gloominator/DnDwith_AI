package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Service for managing the "My Characters" library - free multiplayer characters
 * that can join any game.
 * 
 * Characters are stored in a hidden "Character Library" campaign per user.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class CharacterLibraryService {

    private final CampaignRepository campaignRepository;
    private final PlayerCardRepository playerCardRepository;
    private final ObjectMapper objectMapper;

    private static final String LIBRARY_CAMPAIGN_NAME = "Character Library";

    /**
     * Get or create the user's character library campaign.
     * This is a hidden campaign that stores multiplayer-portable characters.
     *
     * @param user The user
     * @return The character library campaign
     */
    @Transactional
    public Campaign getOrCreateLibraryCampaign(User user) {
        // Check if user already has a library campaign
        List<Campaign> shadowCampaigns = campaignRepository.findShadowCampaigns(user);
        
        // Look for existing library campaign
        for (Campaign c : shadowCampaigns) {
            if (LIBRARY_CAMPAIGN_NAME.equals(c.getName())) {
                return c;
            }
        }

        // Create new library campaign
        log.info("[CharacterLibrary] Creating new character library for user {}", user.getUsername());
        
        Campaign library = new Campaign();
        library.setUser(user);
        library.setName(LIBRARY_CAMPAIGN_NAME);
        library.setDescription("Your collection of multiplayer-portable characters");
        library.setSessionId("library-" + UUID.randomUUID());
        library.setIsHiddenCampaign(true);
        library.setCreatedAt(LocalDateTime.now());
        library.setLastPlayed(LocalDateTime.now());

        return campaignRepository.save(library);
    }

    /**
     * List all multiplayer characters for a user.
     *
     * @param user The user
     * @return List of multiplayer-portable characters
     */
    public List<PlayerCard> listMultiplayerCharacters(User user) {
        Campaign library = getOrCreateLibraryCampaign(user);
        return playerCardRepository.findByCampaignId(library.getId()).stream()
                .filter(pc -> Boolean.TRUE.equals(pc.getIsMultiplayerCharacter()))
                .toList();
    }

    /**
     * Get a specific multiplayer character by ID.
     *
     * @param user The user (for authorization)
     * @param characterId The character ID
     * @return The character if found and owned by user
     */
    public Optional<PlayerCard> getMultiplayerCharacter(User user, Long characterId) {
        Optional<PlayerCard> cardOpt = playerCardRepository.findById(characterId);
        if (cardOpt.isEmpty()) {
            return Optional.empty();
        }

        PlayerCard card = cardOpt.get();
        // Verify ownership and multiplayer status
        if (!card.getUser().getId().equals(user.getId())) {
            return Optional.empty();
        }
        if (!Boolean.TRUE.equals(card.getIsMultiplayerCharacter())) {
            return Optional.empty();
        }

        return Optional.of(card);
    }

    /**
     * Save a new multiplayer character to the user's library.
     *
     * @param user The user
     * @param playerCard The character to save
     * @return The saved character
     */
    @Transactional
    public PlayerCard saveMultiplayerCharacter(User user, PlayerCard playerCard) {
        Campaign library = getOrCreateLibraryCampaign(user);
        
        log.info("[CharacterLibrary] Saving multiplayer character '{}' for user {}", 
                playerCard.getName(), user.getUsername());

        playerCard.setUser(user);
        playerCard.setCampaign(library);
        playerCard.setIsMultiplayerCharacter(true);
        playerCard.setCampaignOnly(false); // Multiplayer chars are NOT campaign-only

        return playerCardRepository.save(playerCard);
    }

    /**
     * Update an existing multiplayer character.
     *
     * @param user The user (for authorization)
     * @param characterId The character ID
     * @param updates The updated character data
     * @return The updated character
     */
    @Transactional
    public Optional<PlayerCard> updateMultiplayerCharacter(User user, Long characterId, PlayerCard updates) {
        Optional<PlayerCard> existingOpt = getMultiplayerCharacter(user, characterId);
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }

        PlayerCard existing = existingOpt.get();
        
        // Update fields (preserve id, user, campaign, multiplayer flag)
        existing.setName(updates.getName());
        existing.setRace(updates.getRace());
        existing.setPlayerClass(updates.getPlayerClass());
        existing.setBackground(updates.getBackground());
        existing.setLevel(updates.getLevel());
        existing.setExp(updates.getExp());
        existing.setHp(updates.getHp());
        existing.setTempHP(updates.getTempHP());
        existing.setCurrency(updates.getCurrency());
        existing.setAbilities(updates.getAbilities());
        existing.setSkills(updates.getSkills());
        existing.setSavingThrows(updates.getSavingThrows());
        existing.setDefensesManual(updates.getDefensesManual());
        existing.setSpells(updates.getSpells());
        existing.setHpLog(updates.getHpLog());
        existing.setCurrencyLog(updates.getCurrencyLog());
        existing.setExpLog(updates.getExpLog());
        existing.setChargesLog(updates.getChargesLog());
        existing.setConsumablesLog(updates.getConsumablesLog());

        log.info("[CharacterLibrary] Updated multiplayer character '{}' (ID: {}) for user {}", 
                existing.getName(), existing.getId(), user.getUsername());

        return Optional.of(playerCardRepository.save(existing));
    }

    /**
     * Delete a multiplayer character.
     *
     * @param user The user (for authorization)
     * @param characterId The character ID
     * @return true if deleted, false if not found
     */
    @Transactional
    public boolean deleteMultiplayerCharacter(User user, Long characterId) {
        Optional<PlayerCard> cardOpt = getMultiplayerCharacter(user, characterId);
        if (cardOpt.isEmpty()) {
            return false;
        }

        log.info("[CharacterLibrary] Deleting multiplayer character ID {} for user {}", 
                characterId, user.getUsername());
        
        playerCardRepository.delete(cardOpt.get());
        return true;
    }

    /**
     * Copy a campaign character to the multiplayer library.
     * Used when a player wants to make their campaign character available for multiplayer.
     *
     * @param user The user
     * @param sourceCharacterId The source character ID
     * @return The new multiplayer character
     */
    @Transactional
    public PlayerCard copyToLibrary(User user, Long sourceCharacterId) {
        Optional<PlayerCard> sourceOpt = playerCardRepository.findById(sourceCharacterId);
        if (sourceOpt.isEmpty()) {
            throw new IllegalArgumentException("Source character not found");
        }

        PlayerCard source = sourceOpt.get();
        if (!source.getUser().getId().equals(user.getId())) {
            throw new IllegalArgumentException("Cannot copy another user's character");
        }

        // Check for duplicate in library before creating a copy
        String sourceFingerprint = computeContentFingerprint(source);
        List<PlayerCard> existingChars = listMultiplayerCharacters(user);
        for (PlayerCard existing : existingChars) {
            if (sourceFingerprint.equals(computeContentFingerprint(existing))) {
                log.info("[CharacterLibrary] Duplicate detected for '{}' - returning existing character ID {} for user {}",
                        source.getName(), existing.getId(), user.getUsername());
                return existing;
            }
        }

        Campaign library = getOrCreateLibraryCampaign(user);

        // Create a copy
        PlayerCard copy = new PlayerCard();
        copy.setUser(user);
        copy.setCampaign(library);
        copy.setIsMultiplayerCharacter(true);
        copy.setCampaignOnly(false);
        
        // Copy all character data
        copy.setName(source.getName());
        copy.setRace(source.getRace());
        copy.setPlayerClass(source.getPlayerClass());
        copy.setBackground(source.getBackground());
        copy.setLevel(source.getLevel());
        copy.setExp(source.getExp());
        copy.setHp(source.getHp());
        copy.setTempHP(source.getTempHP());
        copy.setCurrency(source.getCurrency());
        copy.setAbilities(source.getAbilities());
        copy.setSkills(source.getSkills());
        copy.setSavingThrows(source.getSavingThrows());
        copy.setDefensesManual(source.getDefensesManual());
        copy.setSpells(source.getSpells());
        copy.setHpLog(source.getHpLog());
        copy.setCurrencyLog(source.getCurrencyLog());
        copy.setExpLog(source.getExpLog());
        copy.setChargesLog(source.getChargesLog());
        copy.setConsumablesLog(source.getConsumablesLog());

        log.info("[CharacterLibrary] Copied character '{}' to library for user {}", 
                source.getName(), user.getUsername());

        return playerCardRepository.save(copy);
    }

    /**
     * Update character after playing in a multiplayer game.
     * Records the last game played and timestamp.
     *
     * @param characterId Character ID
     * @param gameId The game they played in
     */
    @Transactional
    public void recordGamePlayed(Long characterId, Long gameId) {
        Optional<PlayerCard> cardOpt = playerCardRepository.findById(characterId);
        if (cardOpt.isEmpty()) {
            return;
        }

        PlayerCard card = cardOpt.get();
        card.setLastPlayedGameId(gameId);
        card.setLastPlayedAt(LocalDateTime.now());
        playerCardRepository.save(card);
    }

    /**
     * Update a multiplayer character's scalar/JSONB fields from a player card JSON snapshot.
     * Used by the guest auto-save path and backend turn persistence.
     * Does not handle loot (InventorySlot/Item) changes — only scalar, embedded, and JSONB fields.
     */
    @Transactional
    public Optional<PlayerCard> updateMultiplayerCharacterFromJson(PlayerCard card, String playerCardJson) {
        try {
            JsonNode root = objectMapper.readTree(playerCardJson);

            if (root.has("name") && !root.get("name").isNull()) { String v = root.get("name").asText(); if (!v.isBlank()) card.setName(v); }
            if (root.has("race") && !root.get("race").isNull()) { String v = root.get("race").asText(); if (!v.isBlank()) card.setRace(v); }
            if (root.has("class") && !root.get("class").isNull()) { String v = root.get("class").asText(); if (!v.isBlank()) card.setPlayerClass(v); }
            if (root.has("background") && !root.get("background").isNull()) { String v = root.get("background").asText(); if (!v.isBlank()) card.setBackground(v); }
            if (root.has("level") && root.get("level").canConvertToInt()) card.setLevel(root.get("level").asInt());
            if (root.has("exp") && root.get("exp").canConvertToInt()) card.setExp(root.get("exp").asInt());
            if (root.has("expLog") && !root.get("expLog").isNull()) card.setExpLog(root.get("expLog").asText());
            if (root.has("currency") && root.get("currency").canConvertToInt()) card.setCurrency(root.get("currency").asInt());
            if (root.has("currencyLog") && !root.get("currencyLog").isNull()) card.setCurrencyLog(root.get("currencyLog").asText());
            if (root.has("chargesLog") && !root.get("chargesLog").isNull()) card.setChargesLog(root.get("chargesLog").asText());
            if (root.has("consumablesLog") && !root.get("consumablesLog").isNull()) card.setConsumablesLog(root.get("consumablesLog").asText());
            if (root.has("hpLog") && !root.get("hpLog").isNull()) card.setHpLog(root.get("hpLog").asText());
            if (root.has("tempHP") && root.get("tempHP").canConvertToInt()) card.setTempHP(root.get("tempHP").asInt());

            if (root.has("hp") && root.get("hp").isObject()) {
                card.setHp(objectMapper.treeToValue(root.get("hp"), com.dndwithai.model.game.HP.class));
            }
            if (root.has("abilities") && root.get("abilities").isObject()) {
                card.setAbilities(objectMapper.treeToValue(root.get("abilities"), com.dndwithai.model.game.Abilities.class));
            }
            if (root.has("skills") && root.get("skills").isObject()) {
                var t = objectMapper.getTypeFactory().constructMapType(java.util.Map.class, String.class, com.dndwithai.model.game.Skill.class);
                card.setSkills(objectMapper.convertValue(root.get("skills"), t));
            }
            if (root.has("savingThrows") && root.get("savingThrows").isObject()) {
                var t = objectMapper.getTypeFactory().constructMapType(java.util.Map.class, String.class, com.dndwithai.model.game.Skill.class);
                card.setSavingThrows(objectMapper.convertValue(root.get("savingThrows"), t));
            }
            if (root.has("defensesManual") && root.get("defensesManual").isObject()) {
                var t = objectMapper.getTypeFactory().constructMapType(java.util.Map.class, String.class, String.class);
                card.setDefensesManual(objectMapper.convertValue(root.get("defensesManual"), t));
            }
            if (root.has("spells") && root.get("spells").isArray() && root.get("spells").size() > 0) {
                var lt = objectMapper.getTypeFactory().constructCollectionType(java.util.List.class, com.dndwithai.model.game.Spell.class);
                card.setSpells(objectMapper.convertValue(root.get("spells"), lt));
            }

            card.setLastPlayedAt(LocalDateTime.now());
            PlayerCard saved = playerCardRepository.save(card);
            log.info("[CharacterLibrary] Updated multiplayer character from JSON: id={}, name='{}'", saved.getId(), saved.getName());
            return Optional.of(saved);
        } catch (Exception e) {
            log.warn("[CharacterLibrary] Failed to update multiplayer character {} from JSON: {}", card.getId(), e.getMessage(), e);
            return Optional.empty();
        }
    }

    /**
     * Compute a content-based fingerprint (SHA-256) of a character's key fields.
     * Used to detect duplicate imports — two characters with identical content produce the same hash.
     */
    String computeContentFingerprint(PlayerCard card) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(card.getName() != null ? card.getName() : "").append("|");
            sb.append(card.getRace() != null ? card.getRace() : "").append("|");
            sb.append(card.getPlayerClass() != null ? card.getPlayerClass() : "").append("|");
            sb.append(card.getBackground() != null ? card.getBackground() : "").append("|");
            sb.append(card.getLevel() != null ? card.getLevel() : 0).append("|");
            sb.append(card.getExp() != null ? card.getExp() : 0).append("|");
            sb.append(card.getCurrency() != null ? card.getCurrency() : 0).append("|");
            if (card.getHp() != null) {
                sb.append(card.getHp().getCurrent() != null ? card.getHp().getCurrent() : 0).append(",");
                sb.append(card.getHp().getMaximum() != null ? card.getHp().getMaximum() : 0);
            }
            sb.append("|");
            if (card.getAbilities() != null) {
                sb.append(objectMapper.writeValueAsString(card.getAbilities()));
            }

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            log.warn("[CharacterLibrary] Failed to compute fingerprint for card {}: {}", card.getId(), e.getMessage());
            return UUID.randomUUID().toString();
        }
    }
}
