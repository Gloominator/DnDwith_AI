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
     * Full-text search in item names using PostgreSQL's tsvector.
     * Searches for items where ALL words from the query appear in the name (in any order).
     * Only returns items available to the player:
     *   - All SYSTEM items
     *   - CAMPAIGN items for the specified campaign
     *   - CUSTOM items for the specified player card
     *
     * Examples:
     *   - "Black Dragon" finds "Black Dragon Scalemail", "Dragon Black Armor"
     *   - "Dragon Scalemail" finds "Black Dragon Scalemail", "Gold Dragon Scalemail"
     *   - "Scalemail Black" finds "Black Dragon Scalemail"
     */
    @Query(value = """
        SELECT i.*, si.srd, ci.campaign_id, cu.player_card_id, cu.updated_at
        FROM items i
        LEFT JOIN system_items si ON i.id = si.id
        LEFT JOIN campaign_items ci ON i.id = ci.id
        LEFT JOIN custom_items cu ON i.id = cu.id
        WHERE to_tsvector('english', i.name) @@ plainto_tsquery('english', :searchText)
          AND (
              i.item_type = 'SYSTEM'
              OR (i.item_type = 'CAMPAIGN' AND ci.campaign_id = :campaignId)
              OR (i.item_type = 'CUSTOM' AND cu.player_card_id = :playerCardId)
          )
        """, nativeQuery = true)
    List<Item> searchByName(
            @Param("searchText") String searchText,
            @Param("campaignId") Long campaignId,
            @Param("playerCardId") Long playerCardId);

    /**
     * Full-text search for system items only.
     * Searches for items where ALL words from the query appear in the name (in any order).
     */
    @Query(value = """
        SELECT i.*, si.srd, NULL as campaign_id, NULL as player_card_id, NULL as updated_at
        FROM items i
        LEFT JOIN system_items si ON i.id = si.id
        WHERE to_tsvector('english', i.name) @@ plainto_tsquery('english', :searchText)
          AND i.item_type = 'SYSTEM'
        """, nativeQuery = true)
    List<Item> searchSystemItemsByName(@Param("searchText") String searchText);

    /**
     * Full-text search for items available in a campaign (System + Campaign items).
     * Searches for items where ALL words from the query appear in the name (in any order).
     */
    @Query(value = """
        SELECT i.*, si.srd, ci.campaign_id, NULL as player_card_id, NULL as updated_at
        FROM items i
        LEFT JOIN system_items si ON i.id = si.id
        LEFT JOIN campaign_items ci ON i.id = ci.id
        WHERE to_tsvector('english', i.name) @@ plainto_tsquery('english', :searchText)
          AND (
              i.item_type = 'SYSTEM'
              OR (i.item_type = 'CAMPAIGN' AND ci.campaign_id = :campaignId)
          )
        """, nativeQuery = true)
    List<Item> searchCampaignItemsByName(
            @Param("searchText") String searchText,
            @Param("campaignId") Long campaignId);

    /**
     * Get all items of a specific type
     */
    @Query("SELECT i FROM Item i WHERE i.type = :type")
    List<Item> findByType(@Param("type") String type);

    /**
     * Get all available items for a player (System + Campaign + Custom for this player).
     * Uses native SQL query to combine items from different inheritance tables.
     */
    @Query(value = """
        SELECT i.*, si.srd, ci.campaign_id, cu.player_card_id, cu.updated_at
        FROM items i
        LEFT JOIN system_items si ON i.id = si.id
        LEFT JOIN campaign_items ci ON i.id = ci.id
        LEFT JOIN custom_items cu ON i.id = cu.id
        WHERE i.item_type = 'SYSTEM'
           OR (i.item_type = 'CAMPAIGN' AND ci.campaign_id = :campaignId)
           OR (i.item_type = 'CUSTOM' AND cu.player_card_id = :playerCardId)
        """, nativeQuery = true)
    List<Item> findAllAvailableItems(
            @Param("campaignId") Long campaignId,
            @Param("playerCardId") Long playerCardId);
}