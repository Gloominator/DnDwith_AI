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

    // Find campaigns for a specific user
    List<Campaign> findByUserOrderByLastPlayedDesc(User user);

    // Find campaigns for a specific user with pagination
    List<Campaign> findByUserOrderByLastPlayedDesc(User user, Pageable pageable);

    // Find campaign by sessionId (legacy compatibility)
    Optional<Campaign> findBySessionId(String sessionId);

    // Find campaign by sessionId and user
    Optional<Campaign> findBySessionIdAndUser(String sessionId, User user);

    // Find campaigns by adventure slug
    List<Campaign> findByAdventureSlugAndUserOrderByLastPlayedDesc(String adventureSlug, User user);

    // Find recent campaigns for user
    @Query("SELECT c FROM Campaign c WHERE c.user = :user ORDER BY c.lastPlayed DESC")
    List<Campaign> findRecentCampaigns(@Param("user") User user, Pageable pageable);

    // Check if campaign exists by sessionId
    boolean existsBySessionId(String sessionId);

    // Check if campaign name exists for user
    boolean existsByNameAndUser(String name, User user);

    // Find most recent campaign by name for user
    Optional<Campaign> findTopByUserAndNameOrderByIdDesc(User user, String name);

    // Find active campaigns (played recently)
    @Query("SELECT c FROM Campaign c WHERE c.user = :user AND c.lastPlayed >= :since ORDER BY c.lastPlayed DESC")
    List<Campaign> findActiveCampaigns(@Param("user") User user, @Param("since") java.time.LocalDateTime since);
}