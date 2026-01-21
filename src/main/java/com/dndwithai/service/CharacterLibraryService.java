package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.PlayerCardRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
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
}
