package com.dndwithai.repository;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CampaignRepository extends JpaRepository<Campaign, Long> {

    // Find campaigns for a specific user (excluding hidden/shadow campaigns)
    @Query("SELECT c FROM Campaign c WHERE c.user = :user AND (c.isHiddenCampaign = false OR c.isHiddenCampaign IS NULL) ORDER BY c.lastPlayed DESC")
    List<Campaign> findByUserOrderByLastPlayedDesc(@Param("user") User user);

    // Find campaigns for a specific user with pagination (excluding hidden/shadow campaigns)
    @Query("SELECT c FROM Campaign c WHERE c.user = :user AND (c.isHiddenCampaign = false OR c.isHiddenCampaign IS NULL) ORDER BY c.lastPlayed DESC")
    List<Campaign> findByUserOrderByLastPlayedDesc(@Param("user") User user, Pageable pageable);

    // Find campaign by sessionId (legacy compatibility)
    Optional<Campaign> findBySessionId(String sessionId);

    // Find campaign by sessionId and user
    Optional<Campaign> findBySessionIdAndUser(String sessionId, User user);

    // Find campaigns by adventure slug
    List<Campaign> findByAdventureSlugAndUserOrderByLastPlayedDesc(String adventureSlug, User user);

    // Find recent campaigns for user (excluding hidden)
    @Query("SELECT c FROM Campaign c WHERE c.user = :user AND (c.isHiddenCampaign = false OR c.isHiddenCampaign IS NULL) ORDER BY c.lastPlayed DESC")
    List<Campaign> findRecentCampaigns(@Param("user") User user, Pageable pageable);

    // Check if campaign exists by sessionId
    boolean existsBySessionId(String sessionId);

    // Check if campaign name exists for user
    boolean existsByNameAndUser(String name, User user);

    // Find most recent campaign by name for user
    Optional<Campaign> findTopByUserAndNameOrderByIdDesc(User user, String name);

    // Find active campaigns (played recently) (excluding hidden)
    @Query("SELECT c FROM Campaign c WHERE c.user = :user AND c.lastPlayed >= :since AND (c.isHiddenCampaign = false OR c.isHiddenCampaign IS NULL) ORDER BY c.lastPlayed DESC")
    List<Campaign> findActiveCampaigns(@Param("user") User user, @Param("since") java.time.LocalDateTime since);

    // SHADOW CAMPAIGN METHODS

    // Find shadow campaigns (Your Characters library)
    @Query("SELECT c FROM Campaign c WHERE c.user = :user AND c.isHiddenCampaign = true ORDER BY c.createdAt DESC")
    List<Campaign> findShadowCampaigns(@Param("user") User user);

    // Count shadow campaigns
    @Query("SELECT count(c) FROM Campaign c WHERE c.user = :user AND c.isHiddenCampaign = true")
    long countShadowCampaigns(@Param("user") User user);

    // Find oldest shadow campaign (for deletion when limit reached)
    @Query("SELECT c FROM Campaign c WHERE c.user = :user AND c.isHiddenCampaign = true ORDER BY c.createdAt ASC")
    List<Campaign> findOldestShadows(@Param("user") User user, Pageable pageable);

    // MULTIPLAYER METHODS

    /**
     * Find all open multiplayer games (for game browser).
     * Returns games that are open for multiplayer and not hidden.
     */
    @Query("SELECT c FROM Campaign c WHERE c.isMultiplayer = true " +
           "AND (c.isHiddenCampaign = false OR c.isHiddenCampaign IS NULL) " +
           "ORDER BY c.lastPlayed DESC")
    List<Campaign> findOpenMultiplayerGames();

    /**
     * Find open multiplayer games with available slots.
     * Excludes games that are full (participant count >= maxPlayers).
     */
    @Query("SELECT c FROM Campaign c WHERE c.isMultiplayer = true " +
           "AND (c.isHiddenCampaign = false OR c.isHiddenCampaign IS NULL) " +
           "AND (SELECT COUNT(p) FROM MultiplayerParticipant p WHERE p.campaign = c AND p.status != 'LEFT') < c.maxPlayers " +
           "ORDER BY c.lastPlayed DESC")
    List<Campaign> findJoinableMultiplayerGames();

    /**
     * Find a multiplayer game by ID (for join screen details).
     */
    @Query("SELECT c FROM Campaign c WHERE c.id = :id AND c.isMultiplayer = true")
    Optional<Campaign> findMultiplayerGameById(@Param("id") Long id);

    /**
     * Search multiplayer games by name (partial match, case-insensitive).
     */
    @Query("SELECT c FROM Campaign c WHERE c.isMultiplayer = true " +
           "AND (c.isHiddenCampaign = false OR c.isHiddenCampaign IS NULL) " +
           "AND LOWER(c.multiplayerName) LIKE LOWER(CONCAT('%', :search, '%')) " +
           "ORDER BY c.lastPlayed DESC")
    List<Campaign> searchMultiplayerGamesByName(@Param("search") String search);
}
