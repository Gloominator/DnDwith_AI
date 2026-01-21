package com.dndwithai.repository;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.model.multiplayer.ParticipantStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MultiplayerParticipantRepository extends JpaRepository<MultiplayerParticipant, Long> {

    /**
     * Find all participants in a game.
     */
    List<MultiplayerParticipant> findByCampaignId(Long campaignId);

    /**
     * Find all participants in a game by campaign.
     */
    List<MultiplayerParticipant> findByCampaign(Campaign campaign);

    /**
     * Find connected participants in a game (for turn processing).
     */
    List<MultiplayerParticipant> findByCampaignIdAndStatus(Long campaignId, ParticipantStatus status);

    /**
     * Find a specific user's participation in a game.
     */
    Optional<MultiplayerParticipant> findByCampaignIdAndUserId(Long campaignId, Long userId);

    /**
     * Find a specific user's participation in a game by entities.
     */
    Optional<MultiplayerParticipant> findByCampaignAndUser(Campaign campaign, User user);

    /**
     * Find the host of a game.
     */
    Optional<MultiplayerParticipant> findByCampaignIdAndIsHostTrue(Long campaignId);

    /**
     * Count connected participants in a game.
     */
    long countByCampaignIdAndStatus(Long campaignId, ParticipantStatus status);

    /**
     * Count all non-left participants in a game.
     */
    @Query("SELECT COUNT(p) FROM MultiplayerParticipant p WHERE p.campaign.id = :campaignId AND p.status != 'LEFT'")
    long countActiveParticipants(@Param("campaignId") Long campaignId);

    /**
     * Check if all connected participants are ready.
     */
    @Query("SELECT CASE WHEN COUNT(p) = 0 THEN true " +
           "ELSE (COUNT(CASE WHEN p.isReady = true THEN 1 END) = COUNT(p)) END " +
           "FROM MultiplayerParticipant p " +
           "WHERE p.campaign.id = :campaignId AND p.status = 'CONNECTED'")
    boolean areAllConnectedPlayersReady(@Param("campaignId") Long campaignId);

    /**
     * Find all games a user is currently participating in (connected or disconnected).
     */
    @Query("SELECT p FROM MultiplayerParticipant p WHERE p.user.id = :userId AND p.status != 'LEFT'")
    List<MultiplayerParticipant> findActiveParticipationsByUserId(@Param("userId") Long userId);

    /**
     * Check if user is already in a game (to prevent joining multiple games).
     */
    @Query("SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END " +
           "FROM MultiplayerParticipant p " +
           "WHERE p.user.id = :userId AND p.status != 'LEFT'")
    boolean isUserInAnyGame(@Param("userId") Long userId);

    /**
     * Delete all participants from a game (when closing multiplayer).
     */
    void deleteByCampaignId(Long campaignId);

    /**
     * Reset ready status for all participants in a game (after turn processes).
     */
    @Modifying
    @Query("UPDATE MultiplayerParticipant p SET p.isReady = false WHERE p.campaign.id = :campaignId")
    void resetReadyStatusForGame(@Param("campaignId") Long campaignId);
}
