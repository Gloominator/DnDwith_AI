package com.dndwithai.repository;

import com.dndwithai.model.game.InventorySlot;
import com.dndwithai.model.game.Item;
import com.dndwithai.model.game.PlayerCard;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Repository for managing InventorySlot entities (player item ownership).
 */
@Repository
public interface InventorySlotRepository extends JpaRepository<InventorySlot, Long> {

    /**
     * Find all inventory slots for a specific player
     */
    List<InventorySlot> findByPlayerCard(PlayerCard playerCard);

    /**
     * Find all inventory slots for a player by player card ID
     */
    List<InventorySlot> findByPlayerCardId(Long playerCardId);

    /**
     * Delete all inventory slots for a specific player
     */
    void deleteByPlayerCard(PlayerCard playerCard);

    /**
     * Find all slots containing a specific item
     */
    @Query("SELECT s FROM InventorySlot s WHERE s.item = :item")
    List<InventorySlot> findByItem(@Param("item") Item item);

    /**
     * Find all slots containing a specific item by item ID
     */
    @Query("SELECT s FROM InventorySlot s WHERE s.item.id = :itemId")
    List<InventorySlot> findByItemId(@Param("itemId") Long itemId);

    /**
     * Count attuned items for a player (D&D rule: max 3)
     */
    @Query("SELECT COUNT(s) FROM InventorySlot s WHERE s.playerCard.id = :playerCardId AND s.isAttuned = true")
    long countAttunedItemsByPlayerCardId(@Param("playerCardId") Long playerCardId);

    /**
     * Find all attuned items for a player
     */
    @Query("SELECT s FROM InventorySlot s WHERE s.playerCard.id = :playerCardId AND s.isAttuned = true")
    List<InventorySlot> findAttunedItemsByPlayerCardId(@Param("playerCardId") Long playerCardId);

    /**
     * Find all equipped items for a player
     */
    @Query("SELECT s FROM InventorySlot s WHERE s.playerCard.id = :playerCardId AND s.isEquipped = true")
    List<InventorySlot> findEquippedItemsByPlayerCardId(@Param("playerCardId") Long playerCardId);
}