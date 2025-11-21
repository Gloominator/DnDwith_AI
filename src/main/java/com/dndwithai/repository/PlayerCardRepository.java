package com.dndwithai.repository;

import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.Campaign;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PlayerCardRepository extends JpaRepository<PlayerCard, Long> {

    List<PlayerCard> findByUser(User user);

    List<PlayerCard> findByUserId(Long userId);

    Optional<PlayerCard> findByUserAndName(User user, String name);

    Optional<PlayerCard> findByUserIdAndName(Long userId, String name);

    @Query("SELECT pc FROM PlayerCard pc WHERE pc.user.id = :userId AND (pc.campaignOnly = FALSE OR pc.campaignOnly IS NULL) ORDER BY pc.id DESC")
    List<PlayerCard> findByUserIdOrderByIdDesc(@Param("userId") Long userId);

    @Query("SELECT pc FROM PlayerCard pc WHERE pc.user = :user AND (pc.campaignOnly = FALSE OR pc.campaignOnly IS NULL) ORDER BY pc.id DESC")
    List<PlayerCard> findByUserOrderByIdDesc(@Param("user") User user);

    void deleteByUserAndId(User user, Long id);

    void deleteByUserIdAndId(Long userId, Long id);

    boolean existsByUserAndName(User user, String name);

    boolean existsByUserIdAndName(Long userId, String name);

    boolean existsByUserAndNameIgnoreCaseAndCampaignOnlyTrue(User user, String name);

    // Campaign-scoped helpers
    List<PlayerCard> findByCampaignId(Long campaignId);

    Optional<PlayerCard> findTopByCampaignAndCampaignOnlyTrueOrderByIdDesc(Campaign campaign);
}