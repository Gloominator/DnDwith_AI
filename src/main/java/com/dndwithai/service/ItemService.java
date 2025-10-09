package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.game.*;

import java.util.List;
import java.util.Optional;

/**
 * Service for managing items (System, Campaign, and Custom).
 */
public interface ItemService {

    // ========== System Items ==========

    /**
     * Get all system items
     */
    List<SystemItem> getAllSystemItems();

    /**
     * Create a new system item
     */
    SystemItem createSystemItem(SystemItem item);

    /**
     * Find system item by itemIdSuggestion
     */
    Optional<SystemItem> findSystemItemByIdSuggestion(String itemIdSuggestion);

    // ========== Campaign Items ==========

    /**
     * Get all campaign items for a specific campaign
     */
    List<CampaignItem> getCampaignItems(Campaign campaign);

    /**
     * Create a new campaign item
     */
    CampaignItem createCampaignItem(CampaignItem item);

    /**
     * Find campaign item by itemIdSuggestion and campaign
     */
    Optional<CampaignItem> findCampaignItemByIdSuggestion(String itemIdSuggestion, Campaign campaign);

    // ========== Custom Items ==========

    /**
     * Get all custom items for a specific player card
     */
    List<CustomItem> getCustomItems(PlayerCard playerCard);

    /**
     * Create a new custom item (typically by AI)
     */
    CustomItem createCustomItem(CustomItem item);

    /**
     * Update a custom item (only custom items can be edited)
     */
    CustomItem updateCustomItem(Long id, CustomItem updatedItem);

    /** Update a system item (admin). */
    SystemItem updateSystemItem(Long id, SystemItem updatedItem);

    /** Update a campaign item (admin). */
    CampaignItem updateCampaignItem(Long id, CampaignItem updatedItem);

    /**
     * Find custom item by itemIdSuggestion and player card
     */
    Optional<CustomItem> findCustomItemByIdSuggestion(String itemIdSuggestion, PlayerCard playerCard);

    /**
     * Delete a custom item (only if not in any inventory slots)
     */
    void deleteCustomItem(Long id);

    // ========== Generic Item Operations ==========

    /**
     * Find any item by ID (polymorphic)
     */
    Optional<Item> findItemById(Long id);

    /**
     * Get all available items for a player (System + Campaign + Custom for this player)
     */
    List<Item> getAvailableItems(Campaign campaign, PlayerCard playerCard);

    /**
     * Find item by itemIdSuggestion (searches System, then Campaign, then Custom)
     * Used by AI to find items by their suggestion ID
     */
    Optional<Item> findItemByIdSuggestion(String itemIdSuggestion, Campaign campaign, PlayerCard playerCard);

    /**
     * Search items by name (full-text search, only available items for the player)
     */
    List<Item> searchItemsByName(String searchText, Campaign campaign, PlayerCard playerCard);

    /**
     * Search system items by name (full-text search)
     */
    List<Item> searchSystemItemsByName(String searchText);

    /**
     * Search items available in a campaign by name (full-text search, System + Campaign items)
     */
    List<Item> searchCampaignItemsByName(String searchText, Campaign campaign);

    /**
     * Get items by type (WEAPON, ARMOR, etc.)
     */
    List<Item> getItemsByType(String type);

    /**
     * Check if item can be deleted (not in any inventory slots)
     */
    boolean canDeleteItem(Long itemId);

    /** Delete any item (system/campaign/custom) if not referenced by slots. */
    void deleteItemAny(Long id);
}