package com.dndwithai.repository;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.game.CampaignItem;
import com.dndwithai.model.game.CustomItem;
import com.dndwithai.model.game.Item;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.game.SystemItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Base repository for all Item types (polymorphic queries).
 */
@Repository
public interface ItemRepository extends JpaRepository<Item, Long> {

    /**
     * Find all system items
     */
    @Query("SELECT i FROM SystemItem i")
    List<SystemItem> findAllSystemItems();

    /**
     * Find system item by itemIdSuggestion
     */
    @Query("SELECT i FROM SystemItem i WHERE i.itemIdSuggestion = :suggestion")
    Optional<SystemItem> findSystemItemByIdSuggestion(@Param("suggestion") String itemIdSuggestion);

    /**
     * Find campaign items for a specific campaign
     */
    @Query("SELECT i FROM CampaignItem i WHERE i.campaign = :campaign")
    List<CampaignItem> findCampaignItemsByCampaign(@Param("campaign") Campaign campaign);

    /**
     * Find campaign item by itemIdSuggestion and campaign
     */
    @Query("SELECT i FROM CampaignItem i WHERE i.itemIdSuggestion = :suggestion AND i.campaign = :campaign")
    Optional<CampaignItem> findCampaignItemByIdSuggestionAndCampaign(
            @Param("suggestion") String itemIdSuggestion,
            @Param("campaign") Campaign campaign);

    /**
     * Find custom items for a specific player card
     */
    @Query("SELECT i FROM CustomItem i WHERE i.playerCard = :playerCard")
    List<CustomItem> findCustomItemsByPlayerCard(@Param("playerCard") PlayerCard playerCard);

    /**
     * Find custom item by itemIdSuggestion and player card
     */
    @Query("SELECT i FROM CustomItem i WHERE i.itemIdSuggestion = :suggestion AND i.playerCard = :playerCard")
    Optional<CustomItem> findCustomItemByIdSuggestionAndPlayerCard(
            @Param("suggestion") String itemIdSuggestion,
            @Param("playerCard") PlayerCard playerCard);

    /**
     * Check if system item with this itemIdSuggestion exists
     */
    @Query("SELECT CASE WHEN COUNT(i) > 0 THEN true ELSE false END FROM SystemItem i WHERE i.itemIdSuggestion = :suggestion")
    boolean existsSystemItemByIdSuggestion(@Param("suggestion") String itemIdSuggestion);

    /**
     * Check if campaign item with this itemIdSuggestion exists in campaign
     */
    @Query("SELECT CASE WHEN COUNT(i) > 0 THEN true ELSE false END FROM CampaignItem i WHERE i.itemIdSuggestion = :suggestion AND i.campaign = :campaign")
    boolean existsCampaignItemByIdSuggestionAndCampaign(
            @Param("suggestion") String itemIdSuggestion,
            @Param("campaign") Campaign campaign);

    /**
     * Check if custom item with this itemIdSuggestion exists for player
     */
    @Query("SELECT CASE WHEN COUNT(i) > 0 THEN true ELSE false END FROM CustomItem i WHERE i.itemIdSuggestion = :suggestion AND i.playerCard = :playerCard")
    boolean existsCustomItemByIdSuggestionAndPlayerCard(
            @Param("suggestion") String itemIdSuggestion,
            @Param("playerCard") PlayerCard playerCard);

    /**
     * Search items by name (case-insensitive, partial match)
     */
    @Query("SELECT i FROM Item i WHERE LOWER(i.name) LIKE LOWER(CONCAT('%', :searchText, '%'))")
    List<Item> searchByName(@Param("searchText") String searchText);

    /**
     * Get all items of a specific type
     */
    @Query("SELECT i FROM Item i WHERE i.type = :type")
    List<Item> findByType(@Param("type") String type);

    /**
     * Get all available items for a player (System + Campaign + Custom for this player)
     * Uses UNION to combine System items (global), Campaign items (campaign-scoped), and Custom items (player-scoped)
     */
    @Query("""
        SELECT i FROM SystemItem i
        UNION
        SELECT i FROM CampaignItem i WHERE i.campaign = :campaign
        UNION
        SELECT i FROM CustomItem i WHERE i.playerCard = :playerCard
        """)
    List<Item> findAllAvailableItems(
            @Param("campaign") Campaign campaign,
            @Param("playerCard") PlayerCard playerCard);
}