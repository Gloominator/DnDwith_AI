package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.ChatMessageEntity;
import com.dndwithai.model.User;
import com.dndwithai.model.game.*;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.ChatMessageRepository;
import com.dndwithai.repository.InventorySlotRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.dndwithai.repository.SpellSlotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional
public class CampaignServiceImpl implements CampaignService {

    private final CampaignRepository campaignRepository;
    private final PlayerCardRepository playerCardRepository;
    private final InventorySlotRepository inventorySlotRepository;
    private final SpellSlotRepository spellSlotRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ItemService itemService;

    @Override
    public Campaign createCampaign(User user, Campaign campaign) {
        log.info("Creating new campaign '{}' for user: {}", campaign.getName(), user.getUsername());

        // Validate user
        if (user == null) {
            throw new IllegalArgumentException("User is required");
        }

        // Set default values
        if (campaign.getSessionId() == null || campaign.getSessionId().isBlank()) {
            campaign.setSessionId(UUID.randomUUID().toString());
        }

        // Check for duplicate sessionId
        if (existsBySessionId(campaign.getSessionId())) {
            throw new IllegalArgumentException("Campaign with sessionId already exists: " + campaign.getSessionId());
        }

        // Check for duplicate name for this user: generate a unique name instead of updating existing
        if (campaign.getName() != null && existsByNameAndUser(campaign.getName(), user)) {
            // Different sessionId = different campaign, so create with a unique name
            String baseName = campaign.getName();
            int counter = 2;
            String uniqueName = baseName + " (" + counter + ")";
            while (existsByNameAndUser(uniqueName, user)) {
                counter++;
                uniqueName = baseName + " (" + counter + ")";
            }
            campaign.setName(uniqueName);
            log.info("Duplicate name detected, renamed campaign to: '{}'", uniqueName);
        }

        campaign.setUser(user);
        campaign.setCreatedAt(LocalDateTime.now());
        campaign.setLastPlayed(LocalDateTime.now());

        return campaignRepository.save(campaign);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Campaign> getCampaignById(Long id) {
        return campaignRepository.findById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Campaign> getCampaignBySessionId(String sessionId) {
        return campaignRepository.findBySessionId(sessionId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Campaign> getCampaignBySessionIdAndUser(String sessionId, User user) {
        return campaignRepository.findBySessionIdAndUser(sessionId, user);
    }

    @Override
    public Campaign updateCampaign(Campaign campaign) {
        log.info("Updating campaign: {}", campaign.getId());
        campaign.setLastPlayed(LocalDateTime.now());
        return campaignRepository.save(campaign);
    }

    @Override
    public void deleteCampaign(Long id) {
        log.info("Deleting campaign: {}", id);

        // Load campaign and related player cards explicitly to control delete order
        Optional<Campaign> campaignOpt = campaignRepository.findById(id);
        if (campaignOpt.isEmpty()) {
            log.warn("Delete skipped: campaign {} not found", id);
            return;
        }

        Campaign campaign = campaignOpt.get();

        // Break active player card reference to avoid constraint issues during deletion
        if (campaign.getActivePlayerCard() != null) {
            Long activePcId = null;
            try { activePcId = campaign.getActivePlayerCard().getId(); } catch (Exception ignore) {}
            log.debug("Clearing active player card reference (id={}) for campaign {}", activePcId, id);
            campaign.setActivePlayerCard(null);
            campaignRepository.save(campaign);
        }

        // Gather player cards for this campaign
        List<PlayerCard> playerCards = playerCardRepository.findByCampaignId(id);
        log.info("Found {} player card(s) to delete for campaign {}", playerCards.size(), id);

        // For each player card, delete dependent slots first to avoid FK nulling on not-null columns
        for (PlayerCard pc : playerCards) {
            Long pcId = pc.getId();
            int invCount = 0;
            int spellCount = 0;
            try { invCount = inventorySlotRepository.findByPlayerCardId(pcId).size(); } catch (Exception ignore) {}
            try { spellCount = spellSlotRepository.findByPlayerCardId(pcId).size(); } catch (Exception ignore) {}
            log.debug("Deleting dependencies for playerCard {}: inventorySlots={}, spellSlots={}", pcId, invCount, spellCount);

            // Delete spell slots first
            try { spellSlotRepository.deleteByPlayerCard(pc); } catch (Exception e) {
                log.warn("Failed deleting spell slots for playerCard {}: {}", pcId, e.getMessage());
            }

            // Then delete inventory slots (they reference items; must go before any custom item delete via player card cascade)
            try { inventorySlotRepository.deleteByPlayerCard(pc); } catch (Exception e) {
                log.warn("Failed deleting inventory slots for playerCard {}: {}", pcId, e.getMessage());
            }
        }

        // Now delete player cards themselves (their custom items will cascade)
        if (!playerCards.isEmpty()) {
            log.debug("Deleting {} player card(s) for campaign {}", playerCards.size(), id);
            playerCardRepository.deleteAll(playerCards);
        }

        // Finally, delete the campaign
        campaignRepository.deleteById(id);
        log.info("Deleted campaign {} successfully", id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Campaign> getUserCampaigns(User user) {
        return campaignRepository.findByUserOrderByLastPlayedDesc(user);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Campaign> getUserCampaignsWithDetails(User user) {
        log.info("[CampaignService] getUserCampaignsWithDetails for user: {}", user.getUsername());
        List<Campaign> campaigns = campaignRepository.findByUserOrderByLastPlayedDesc(user);
        // Eagerly fetch lazy collections needed for export
        for (Campaign c : campaigns) {
            Hibernate.initialize(c.getChatMessages());
            int msgCount = c.getChatMessages() == null ? -1 : c.getChatMessages().size();
            log.info("[CampaignService] Initialized campaign {} with {} messages", c.getId(), msgCount);

            Hibernate.initialize(c.getActivePlayerCard());
            if (c.getActivePlayerCard() != null) {
                Hibernate.initialize(c.getActivePlayerCard().getLoot());
                Hibernate.initialize(c.getActivePlayerCard().getSpells());
            }
        }
        return campaigns;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Campaign> getRecentUserCampaigns(User user, int limit) {
        return campaignRepository.findRecentCampaigns(user, PageRequest.of(0, limit));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Campaign> getActiveCampaigns(User user, int daysBack) {
        LocalDateTime since = LocalDateTime.now().minusDays(daysBack);
        return campaignRepository.findActiveCampaigns(user, since);
    }

    @Override
    public Campaign setActivePlayerCard(Long campaignId, Long playerCardId, User user) {
        log.info("Setting active player card {} for campaign: {}", playerCardId, campaignId);

        Campaign campaign = campaignRepository.findById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found"));

        // Verify ownership
        if (!campaign.getUser().getId().equals(user.getId())) {
            throw new IllegalArgumentException("Campaign does not belong to user");
        }

        PlayerCard playerCard = playerCardRepository.findById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("PlayerCard not found"));

        // Verify player card belongs to this campaign and user
        if (!playerCard.getUser().getId().equals(user.getId()) ||
            !playerCard.getCampaign().getId().equals(campaignId)) {
            throw new IllegalArgumentException("PlayerCard does not belong to this campaign/user");
        }

        campaign.setActivePlayerCard(playerCard);
        campaign.updateLastPlayed();
        return campaignRepository.save(campaign);
    }

    @Override
    public Campaign updateLastPlayed(String sessionId) {
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isPresent()) {
            Campaign campaign = campaignOpt.get();
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
    }

    @Override
    public Campaign updatePreferences(String sessionId, String preferences) {
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isPresent()) {
            Campaign campaign = campaignOpt.get();
            campaign.setPreferences(preferences);
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
    }

    @Override
    public Campaign updateSynopsis(String sessionId, String synopsis) {
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isPresent()) {
            Campaign campaign = campaignOpt.get();
            String existing = campaign.getSynopsis();
            String incoming = synopsis != null ? synopsis.trim() : "";
            
            // PROTECTION: Never overwrite non-empty synopsis with empty string
            // Synopsis is set at campaign start and should only change via explicit user edits
            if (incoming.isEmpty() && existing != null && !existing.trim().isEmpty()) {
                log.warn("[Synopsis] BLOCKED attempt to overwrite non-empty synopsis with empty string for sessionId={}, existingLen={}", 
                        sessionId, existing.length());
                return campaign; // Return unchanged
            }
            
            campaign.setSynopsis(synopsis);
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
    }

    @Override
    public Campaign updatePlayerNotes(String sessionId, String playerNotes) {
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isPresent()) {
            Campaign campaign = campaignOpt.get();
            campaign.setPlayerNotes(playerNotes);
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
    }

    @Override
    public Campaign updateStoryNotes(String sessionId, String storyNotes) {
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isPresent()) {
            Campaign campaign = campaignOpt.get();
            campaign.setStoryNotes(storyNotes);
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
    }

    @Override
    public Campaign updateChatMessages(String sessionId, List<ChatMessage> messages) {
        log.info("[ChatMessages] Updating chat messages for sessionId={}, count={}", sessionId, messages != null ? messages.size() : 0);
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isEmpty()) {
            log.warn("[ChatMessages] Campaign not found for sessionId={}", sessionId);
            return null;
        }
        
        Campaign campaign = campaignOpt.get();
        
        // Delete existing messages for this campaign
        chatMessageRepository.deleteByCampaign(campaign);
        log.debug("[ChatMessages] Deleted existing messages for campaign={}", campaign.getId());
        
        // Insert new messages with indices
        if (messages != null && !messages.isEmpty()) {
            for (int i = 0; i < messages.size(); i++) {
                ChatMessage msg = messages.get(i);
                ChatMessageEntity entity = ChatMessageEntity.fromDto(msg, campaign, i);
                chatMessageRepository.save(entity);
            }
            log.info("[ChatMessages] Saved {} messages for campaign={}", messages.size(), campaign.getId());
        }
        
        campaign.updateLastPlayed();
        return campaignRepository.save(campaign);
    }

    @Override
    public Campaign markSessionZeroCompleted(String sessionId) {
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isPresent()) {
            Campaign campaign = campaignOpt.get();
            campaign.setSessionZeroCompleted(true);
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
    }

    @Override
    public Campaign markOnboardingCompleted(String sessionId) {
        Optional<Campaign> campaignOpt = getCampaignBySessionId(sessionId);
        if (campaignOpt.isPresent()) {
            Campaign campaign = campaignOpt.get();
            campaign.setOnboardingCompleted(true);
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsBySessionId(String sessionId) {
        return campaignRepository.existsBySessionId(sessionId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsByNameAndUser(String name, User user) {
        return campaignRepository.existsByNameAndUser(name, user);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCampaignOwnedByUser(Long campaignId, User user) {
        Optional<Campaign> campaign = getCampaignById(campaignId);
        return campaign.isPresent() && campaign.get().getUser().getId().equals(user.getId());
    }

    @Override
    public Campaign migrateFromLegacySessionId(String sessionId, User user, String name) {
        log.info("Migrating legacy sessionId '{}' to campaign for user: {}", sessionId, user.getUsername());

        // Check if campaign already exists
        if (existsBySessionId(sessionId)) {
            return getCampaignBySessionId(sessionId).orElse(null);
        }

        // Create new campaign from legacy sessionId
        Campaign campaign = new Campaign();
        campaign.setSessionId(sessionId);
        campaign.setName(name != null ? name : "Legacy Campaign - " + sessionId.substring(0, 8));
        campaign.setAdventureSlug("legacy");
        campaign.setDescription("Migrated from legacy session");
        campaign.setUser(user);

        return createCampaign(user, campaign);
    }

    // ==== Shadow Campaign Methods ====

    @Override
    public Optional<Campaign> createShadowCopy(String sourceSessionId, boolean replaceOldest, boolean ignoreNameLimit) {
        log.info("[ShadowCopy] Starting shadow copy creation - sessionId: {}, replaceOldest: {}, ignoreNameLimit={}", 
                sourceSessionId, replaceOldest, ignoreNameLimit);
        
        log.debug("[ShadowCopy] Fetching source campaign for sessionId: {}", sourceSessionId);
        Campaign sourceCampaign = getCampaignBySessionId(sourceSessionId)
                .orElseThrow(() -> {
                    log.error("[ShadowCopy] Source campaign not found for sessionId: {}", sourceSessionId);
                    return new IllegalArgumentException("Source campaign not found");
                });
        
        log.info("[ShadowCopy] Source campaign found - id: {}, name: {}, userId: {}", 
                sourceCampaign.getId(), sourceCampaign.getName(), 
                sourceCampaign.getUser() != null ? sourceCampaign.getUser().getId() : "null");
        
        User user = sourceCampaign.getUser();
        if (user == null) {
            log.error("[ShadowCopy] Source campaign has no user");
            throw new IllegalStateException("Source campaign has no user");
        }
        
        log.debug("[ShadowCopy] Fetching active player card from source campaign");
        PlayerCard sourceCard = sourceCampaign.getActivePlayerCard();
        if (sourceCard == null) {
            log.error("[ShadowCopy] No active player card found in source campaign id: {}", sourceCampaign.getId());
            throw new IllegalStateException("No active player card to shadow copy");
        }
        
        log.info("[ShadowCopy] Source player card found - id: {}, name: {}, class: {}, level: {}", 
                sourceCard.getId(), sourceCard.getName(), sourceCard.getPlayerClass(), sourceCard.getLevel());

        // Duplicate guard – skip creation if a shadow character with the same name already exists
        if (!ignoreNameLimit) {
            String normalizedName = sourceCard.getName() != null ? sourceCard.getName().trim() : null;
            if (normalizedName != null && !normalizedName.isBlank()) {
                boolean duplicateShadow = playerCardRepository
                        .existsLibraryCharacterByNameIgnoreCase(user, normalizedName);
                if (duplicateShadow) {
                    log.info("[ShadowCopy] Duplicate shadow character '{}' detected for user {}. Skipping save.",
                            normalizedName, user.getUsername());
                    return Optional.empty();
                }
            }
        }

        // Check limit only when we plan to create a new shadow campaign
        log.debug("[ShadowCopy] Checking shadow campaign limit for user: {}", user.getUsername());
        long count = countShadows(user);
        log.info("[ShadowCopy] Current shadow count: {} (limit: 5)", count);
        
        if (count >= 5) {
            if (replaceOldest) {
                log.info("[ShadowCopy] Limit reached, deleting oldest shadow campaign");
                deleteOldestShadow(user);
                log.info("[ShadowCopy] Oldest shadow deleted, proceeding with creation");
            } else {
                log.warn("[ShadowCopy] Shadow campaign limit reached (5) and replaceOldest=false");
                throw new IllegalStateException("Shadow campaign limit reached");
            }
        }

        // Create Shadow Campaign
        log.debug("[ShadowCopy] Creating new shadow campaign entity");
        Campaign shadow = new Campaign();
        shadow.setUser(user);
        String shadowSessionId = "shadow_" + UUID.randomUUID().toString();
        shadow.setSessionId(shadowSessionId);
        String shadowName = (sourceCard.getName() != null ? sourceCard.getName() : "Unnamed") + " (Saved)";
        shadow.setName(shadowName);
        shadow.setIsHiddenCampaign(true);
        shadow.setAdventureSlug(sourceCampaign.getAdventureSlug());
        shadow.setDescription("Saved from " + sourceCampaign.getName());
        shadow.setCreatedAt(LocalDateTime.now());
        shadow.setLastPlayed(LocalDateTime.now());
        
        log.info("[ShadowCopy] Saving shadow campaign - sessionId: {}, name: {}", shadowSessionId, shadowName);
        try {
            shadow = campaignRepository.save(shadow);
            log.info("[ShadowCopy] Shadow campaign saved - id: {}", shadow.getId());
        } catch (Exception e) {
            log.error("[ShadowCopy] Failed to save shadow campaign", e);
            throw e;
        }

        // Clone Character
        log.debug("[ShadowCopy] Starting player card clone");
        PlayerCard shadowCard;
        try {
            shadowCard = clonePlayerCard(sourceCard, shadow);
            log.info("[ShadowCopy] Player card cloned successfully - newCardId: {}", shadowCard.getId());
        } catch (Exception e) {
            log.error("[ShadowCopy] Failed to clone player card", e);
            throw e;
        }
        
        // Set Active
        log.debug("[ShadowCopy] Setting cloned card as active for shadow campaign");
        shadow.setActivePlayerCard(shadowCard);
        try {
            Campaign saved = campaignRepository.save(shadow);
            log.info("[ShadowCopy] Shadow copy creation completed successfully - shadowId: {}, shadowCardId: {}", 
                    saved.getId(), shadowCard.getId());
            return Optional.of(saved);
        } catch (Exception e) {
            log.error("[ShadowCopy] Failed to save shadow campaign with active player card", e);
            throw e;
        }
    }

    private void deleteOldestShadow(User user) {
        log.debug("[ShadowCopy] Finding oldest shadow campaign for user: {}", user.getUsername());
        List<Campaign> oldest = campaignRepository.findOldestShadows(user, PageRequest.of(0, 1));
        if (!oldest.isEmpty()) {
            Campaign oldestShadow = oldest.get(0);
            log.info("[ShadowCopy] Deleting oldest shadow campaign - id: {}, name: {}, createdAt: {}", 
                    oldestShadow.getId(), oldestShadow.getName(), oldestShadow.getCreatedAt());
            deleteShadow(oldestShadow.getId());
            log.info("[ShadowCopy] Oldest shadow campaign deleted successfully");
        } else {
            log.warn("[ShadowCopy] No shadow campaigns found to delete (unexpected - count should be >= 5)");
        }
    }

    @Override
    public void deleteShadow(Long campaignId) {
        log.info("Deleting shadow campaign: {}", campaignId);
        Optional<Campaign> c = campaignRepository.findById(campaignId);
        if (c.isPresent() && Boolean.TRUE.equals(c.get().getIsHiddenCampaign())) {
            deleteCampaign(campaignId);
        } else {
            log.warn("Attempted to delete non-shadow campaign via deleteShadow: {}", campaignId);
            throw new IllegalArgumentException("Target is not a shadow campaign");
        }
    }

    @Override
    public long countShadows(User user) {
        log.debug("[ShadowCount] Counting shadow campaigns for user: {}", user.getUsername());
        try {
            long count = campaignRepository.countShadowCampaigns(user);
            log.info("[ShadowCount] Found {} shadow campaigns for user: {}", count, user.getUsername());
            return count;
        } catch (Exception e) {
            log.error("[ShadowCount] Error counting shadow campaigns for user: {}", user.getUsername(), e);
            throw e;
        }
    }

    @Override
    public Campaign cloneCharacterToSession(Long shadowCampaignId, String targetSessionId) {
        log.info("[ShadowCloneService] Cloning shadow campaign {} to session {}", shadowCampaignId, targetSessionId);
        
        Campaign shadow = campaignRepository.findById(shadowCampaignId)
                .orElseThrow(() -> new IllegalArgumentException("Shadow campaign not found"));
        log.info("[ShadowCloneService] Loaded shadow campaign id={} sessionId={} name={} userId={}",
                shadow.getId(), shadow.getSessionId(), shadow.getName(),
                shadow.getUser() != null ? shadow.getUser().getId() : null);

        Campaign target = getCampaignBySessionId(targetSessionId).orElse(null);
        if (target == null) {
            log.info("[ShadowCloneService] Target campaign not found for sessionId={}, creating new campaign", 
                    targetSessionId);
            Campaign newCampaign = new Campaign();
            newCampaign.setSessionId(targetSessionId);
            // Use shadow campaign's name/adventure metadata as a template
            String baseName = shadow.getName() != null ? shadow.getName() : "New Campaign";
            newCampaign.setName(baseName);
            newCampaign.setAdventureSlug(shadow.getAdventureSlug());
            newCampaign.setDescription("Started from saved character in shadow campaign '" + baseName + "'");
            newCampaign.setPreferences(shadow.getPreferences());
            newCampaign.setSynopsis(shadow.getSynopsis());
            newCampaign.setAdventureSummary(shadow.getAdventureSummary());
            // Explicitly mark as a normal (non-shadow) campaign
            newCampaign.setIsHiddenCampaign(false);
            // Bypass name-based deduplication in createCampaign: this must always
            // be a brand-new campaign, even if another campaign shares the name.
            newCampaign.setUser(shadow.getUser());
            newCampaign.setCreatedAt(LocalDateTime.now());
            newCampaign.setLastPlayed(LocalDateTime.now());

            target = campaignRepository.save(newCampaign);
            log.info("[ShadowCloneService] Created new target campaign id={} sessionId={} for userId={}",
                    target.getId(), target.getSessionId(),
                    target.getUser() != null ? target.getUser().getId() : null);
        } else {
            log.info("[ShadowCloneService] Loaded target campaign id={} sessionId={} name={} userId={}",
                    target.getId(), target.getSessionId(), target.getName(),
                    target.getUser() != null ? target.getUser().getId() : null);
        }

        if (!shadow.getUser().getId().equals(target.getUser().getId())) {
            log.warn("[ShadowCloneService] User mismatch: shadowUserId={} targetUserId={}",
                    shadow.getUser().getId(),
                    target.getUser() != null ? target.getUser().getId() : null);
            throw new SecurityException("User mismatch");
        }

        PlayerCard shadowCard = shadow.getActivePlayerCard();
        if (shadowCard == null) {
            log.error("[ShadowCloneService] Shadow campaign {} has no active player card", shadow.getId());
            throw new IllegalStateException("Shadow campaign has no active card");
        }
        log.info("[ShadowCloneService] Using shadow playerCardId={} name='{}' lvl={}",
                shadowCard.getId(), shadowCard.getName(), shadowCard.getLevel());

        PlayerCard newCard = clonePlayerCard(shadowCard, target);
        log.info("[ShadowCloneService] clonePlayerCard returned newCardId={}", newCard != null ? newCard.getId() : null);

        // Set as active in target
        Campaign updatedTarget = setActivePlayerCard(target.getId(), newCard.getId(), target.getUser());
        log.info("[ShadowCloneService] Set newCardId={} as active for targetCampaignId={}", 
                newCard.getId(), updatedTarget.getId());
        return updatedTarget;
    }

    private PlayerCard clonePlayerCard(PlayerCard source, Campaign targetCampaign) {
        log.debug("[ShadowCopy] Cloning player card - sourceId: {}, targetCampaignId: {}", 
                source.getId(), targetCampaign.getId());
        
        // 1. Clone PlayerCard entity (Scalars)
        PlayerCard newCard = new PlayerCard();
        newCard.setCampaign(targetCampaign);
        newCard.setUser(targetCampaign.getUser());
        newCard.setCampaignOnly(true);
        
        newCard.setName(source.getName());
        newCard.setPlayerClass(source.getPlayerClass());
        newCard.setRace(source.getRace());
        newCard.setBackground(source.getBackground());
        newCard.setLevel(source.getLevel());
        newCard.setExp(source.getExp());
        newCard.setHp(source.getHp()); // Embeddable
        if (source.getHp() != null) {
             newCard.setHp(new HP(source.getHp().getCurrent(), source.getHp().getMaximum()));
        }
        
        if (source.getAbilities() != null) {
            Abilities a = source.getAbilities();
            newCard.setAbilities(new Abilities(a.getStr(), a.getDex(), a.getCon(), a.getIntelligence(), a.getWis(), a.getCha()));
        }

        newCard.setSkills(source.getSkills() != null ? new java.util.HashMap<>(source.getSkills()) : null);
        newCard.setSavingThrows(source.getSavingThrows() != null ? new java.util.HashMap<>(source.getSavingThrows()) : null);
        newCard.setDefensesManual(source.getDefensesManual() != null ? new java.util.HashMap<>(source.getDefensesManual()) : null);
        
        newCard.setCurrency(source.getCurrency());
        newCard.setCurrencyLog(source.getCurrencyLog());
        newCard.setExpLog(source.getExpLog());
        newCard.setHpLog(source.getHpLog());
        newCard.setChargesLog(source.getChargesLog());
        newCard.setConsumablesLog(source.getConsumablesLog());
        newCard.setIsUpdated(source.getIsUpdated());
        newCard.setTempHP(source.getTempHP());

        // Spells (JSONB list) - Deep copy list
        if (source.getSpells() != null) {
            newCard.setSpells(new java.util.ArrayList<>(source.getSpells()));
        }

        log.debug("[ShadowCopy] Saving base player card entity");
        newCard = playerCardRepository.save(newCard);
        log.info("[ShadowCopy] Base player card saved - newId: {}", newCard.getId());

        // 2. Clone Custom Items (if any)
        java.util.Map<Long, CustomItem> customItemMap = new java.util.HashMap<>();
        
        // 3. Clone Inventory Slots
        log.debug("[ShadowCopy] Fetching inventory slots for source player card");
        List<InventorySlot> slots = inventorySlotRepository.findByPlayerCardId(source.getId());
        log.info("[ShadowCopy] Found {} inventory slots to clone", slots.size());
        for (InventorySlot oldSlot : slots) {
            InventorySlot newSlot = new InventorySlot();
            newSlot.setPlayerCard(newCard);
            newSlot.setQuantity(oldSlot.getQuantity());
            newSlot.setIsEquipped(oldSlot.getIsEquipped());
            newSlot.setIsAttuned(oldSlot.getIsAttuned());
            
            Item item = oldSlot.getItem();
            if (item instanceof CustomItem) {
                CustomItem ci = (CustomItem) item;
                // Check if this custom item belongs to the source player card
                if (ci.getPlayerCard() != null && ci.getPlayerCard().getId().equals(source.getId())) {
                    // It's a personal custom item, we must clone it
                    if (!customItemMap.containsKey(ci.getId())) {
                        CustomItem newCi = new CustomItem();
                        newCi.setPlayerCard(newCard);
                        newCi.setName(ci.getName());
                        newCi.setDescription(ci.getDescription());
                        newCi.setType(ci.getType());
                        newCi.setTemplate(ci.getTemplate());
                        newCi.setItemIdSuggestion(ci.getItemIdSuggestion());
                        newCi.setProperties(ci.getProperties() != null ? new java.util.HashMap<>(ci.getProperties()) : null);
                        try {
                            newCi = itemService.createCustomItem(newCi);
                            customItemMap.put(ci.getId(), newCi);
                        } catch (Exception e) {
                            log.error("Failed to clone custom item {}", ci.getId(), e);
                            continue;
                        }
                    }
                    newSlot.setItem(customItemMap.get(ci.getId()));
                } else {
                    // Shared custom item or belongs to another, keep ref
                    newSlot.setItem(item);
                }
            } else {
                // System or Campaign item, keep ref
                newSlot.setItem(item);
            }
            inventorySlotRepository.save(newSlot);
        }

        // 4. Clone Spell Slots
        log.debug("[ShadowCopy] Fetching spell slots for source player card");
        List<com.dndwithai.model.game.SpellSlot> spellSlots = spellSlotRepository.findByPlayerCardId(source.getId());
        log.info("[ShadowCopy] Found {} spell slots to clone", spellSlots.size());
        for (com.dndwithai.model.game.SpellSlot oldSs : spellSlots) {
            com.dndwithai.model.game.SpellSlot newSs = new com.dndwithai.model.game.SpellSlot();
            newSs.setPlayerCard(newCard);
            newSs.setItem(oldSs.getItem());
            newSs.setPrepared(oldSs.getPrepared());
            newSs.setArmorAsMainEquipped(oldSs.getArmorAsMainEquipped());
            newSs.setDefensesEquipped(oldSs.getDefensesEquipped());
            newSs.setFavorite(oldSs.getFavorite());
            spellSlotRepository.save(newSs);
        }
        
        log.info("[ShadowCopy] Player card clone completed - newCardId: {}, inventorySlots: {}, spellSlots: {}", 
                newCard.getId(), slots.size(), spellSlots.size());
        return newCard;
    }
}
