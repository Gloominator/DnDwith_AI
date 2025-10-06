package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.model.game.InventorySlot;
import com.dndwithai.model.game.PlayerCard;

import java.util.List;
import java.util.Optional;

/**
 * Service for managing player inventory slots (ownership of items).
 */
public interface InventorySlotService {

    /**
     * Get all inventory slots for a player
     */
    List<InventorySlot> getPlayerInventory(Long playerCardId);

    /**
     * Get a specific inventory slot by ID
     */
    Optional<InventorySlot> getSlotById(Long id);

    /**
     * Add an item to player's inventory
     */
    InventorySlot addItemToPlayer(Long playerCardId, Long itemId, Integer quantity, Boolean equipped, Boolean attuned);

    /**
     * Update an inventory slot (quantity, equipped status, attuned status)
     */
    InventorySlot updateSlot(Long slotId, Integer quantity, Boolean equipped, Boolean attuned);

    /**
     * Remove an item from player's inventory
     */
    void removeSlot(Long slotId);

    /**
     * Equip an item (set equipped = true)
     */
    InventorySlot equipItem(Long slotId);

    /**
     * Unequip an item (set equipped = false)
     */
    InventorySlot unequipItem(Long slotId);

    /**
     * Check if player owns this slot
     */
    boolean isSlotOwnedByPlayer(Long slotId, Long playerCardId);

    /**
     * Check if user has access to this slot (via player card ownership)
     */
    boolean hasUserAccessToSlot(Long slotId, User user);

    /**
     * Transfer item from one player to another
     */
    InventorySlot transferItem(Long fromPlayerCardId, Long toPlayerCardId, Long itemId, Integer quantity);

    /**
     * Get all slots containing a specific item
     */
    List<InventorySlot> getSlotsWithItem(Long itemId);

    /**
     * Attune to an item (set attuned = true).
     * D&D rule: max 3 attuned items per player.
     */
    InventorySlot attuneItem(Long slotId);

    /**
     * Break attunement to an item (set attuned = false)
     */
    InventorySlot unattuneItem(Long slotId);

    /**
     * Get count of attuned items for a player
     */
    long getAttunedItemsCount(Long playerCardId);

    /**
     * Get all attuned items for a player
     */
    List<InventorySlot> getAttunedItems(Long playerCardId);
}