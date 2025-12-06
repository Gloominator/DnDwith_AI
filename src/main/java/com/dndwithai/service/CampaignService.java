package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;

import java.util.List;
import java.util.Optional;

public interface CampaignService {

    // Basic CRUD operations
    Campaign createCampaign(User user, Campaign campaign);
    Optional<Campaign> getCampaignById(Long id);
    Optional<Campaign> getCampaignBySessionId(String sessionId);
    Optional<Campaign> getCampaignBySessionIdAndUser(String sessionId, User user);
    Campaign updateCampaign(Campaign campaign);
    void deleteCampaign(Long id);

    // User-specific operations
    List<Campaign> getUserCampaigns(User user);
    List<Campaign> getUserCampaignsWithDetails(User user);
    List<Campaign> getRecentUserCampaigns(User user, int limit);
    List<Campaign> getActiveCampaigns(User user, int daysBack);

    // Campaign management
    Campaign setActivePlayerCard(Long campaignId, Long playerCardId, User user);
    Campaign updateLastPlayed(String sessionId);
    Campaign updatePreferences(String sessionId, String preferences);
    Campaign updateSynopsis(String sessionId, String synopsis);
    Campaign updatePlayerNotes(String sessionId, String playerNotes);
    Campaign updateStoryNotes(String sessionId, String storyNotes);
    Campaign updateChatMessages(String sessionId, java.util.List<com.dndwithai.model.ChatMessage> messages);
    Campaign markSessionZeroCompleted(String sessionId);
    Campaign markOnboardingCompleted(String sessionId);

    // Validation
    boolean existsBySessionId(String sessionId);
    boolean existsByNameAndUser(String name, User user);
    boolean isCampaignOwnedByUser(Long campaignId, User user);

    // Migration helpers (for legacy sessionId data)
    Campaign migrateFromLegacySessionId(String sessionId, User user, String name);

    // Shadow Campaign (Character Library) operations
    Optional<Campaign> createShadowCopy(String sourceSessionId, boolean replaceOldest, boolean ignoreNameLimit);
    void deleteShadow(Long campaignId);
    long countShadows(User user);
    Campaign cloneCharacterToSession(Long shadowCampaignId, String targetSessionId);
}
