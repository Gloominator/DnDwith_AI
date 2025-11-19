package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.dndwithai.repository.InventorySlotRepository;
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

        // Check for duplicate name for this user: if exists, convert to an update instead of throwing
        if (campaign.getName() != null && existsByNameAndUser(campaign.getName(), user)) {
            return campaignRepository.findTopByUserAndNameOrderByIdDesc(user, campaign.getName())
                    .map(existing -> {
                        existing.setAdventureSlug(campaign.getAdventureSlug());
                        existing.setPreferences(campaign.getPreferences());
                        existing.setSynopsis(campaign.getSynopsis());
                        existing.setAdventureSummary(campaign.getAdventureSummary());
                        existing.setLastPlayed(LocalDateTime.now());
                        return campaignRepository.save(existing);
                    })
                    .orElseThrow(() -> new IllegalArgumentException("Campaign with this name already exists for user"));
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
            campaign.setSynopsis(synopsis);
            campaign.updateLastPlayed();
            return campaignRepository.save(campaign);
        }
        return null;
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
}