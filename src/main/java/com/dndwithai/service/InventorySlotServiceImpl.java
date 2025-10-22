package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.model.game.Item;
import com.dndwithai.model.game.InventorySlot;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.ItemRepository;
import com.dndwithai.repository.InventorySlotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class InventorySlotServiceImpl implements InventorySlotService {

    private final InventorySlotRepository inventorySlotRepository;
    private final PlayerCardService playerCardService;
    private final ItemRepository itemRepository;

    @Override
    @Transactional(readOnly = true)
    public List<InventorySlot> getPlayerInventory(Long playerCardId) {
        log.debug("Getting inventory for player card: {}", playerCardId);
        return inventorySlotRepository.findByPlayerCardId(playerCardId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<InventorySlot> getSlotById(Long id) {
        log.debug("Getting inventory slot by ID: {}", id);
        return inventorySlotRepository.findById(id);
    }

    @Override
    public InventorySlot addItemToPlayer(Long playerCardId, Long itemId, Integer quantity, Boolean equipped, Boolean attuned) {
        log.info("Adding item {} to player {}", itemId, playerCardId);

        // Check attunement limit if attuning
        if (Boolean.TRUE.equals(attuned)) {
            long attunedCount = inventorySlotRepository.countAttunedItemsByPlayerCardId(playerCardId);
            if (attunedCount >= 3) {
                throw new IllegalStateException("Cannot attune: player already has 3 attuned items (D&D limit)");
            }
        }

        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));

        InventorySlot slot = new InventorySlot();
        slot.setPlayerCard(playerCard);
        slot.setItem(item);
        slot.setQuantity(quantity != null ? quantity : 1);
        slot.setIsEquipped(equipped != null ? equipped : false);
        slot.setIsAttuned(attuned != null ? attuned : false);

        return inventorySlotRepository.save(slot);
    }

    @Override
    public InventorySlot updateSlot(Long slotId, Integer quantity, Boolean equipped, Boolean attuned) {
        log.info("Updating inventory slot: {}", slotId);

        InventorySlot slot = inventorySlotRepository.findById(slotId)
                .orElseThrow(() -> new IllegalArgumentException("Inventory slot not found: " + slotId));

        if (quantity != null && quantity > 0) {
            slot.setQuantity(quantity);
        }
        if (equipped != null) {
            slot.setIsEquipped(equipped);
        }
        if (attuned != null) {
            // Check attunement limit when attuning
            if (Boolean.TRUE.equals(attuned) && !slot.getIsAttuned()) {
                long attunedCount = inventorySlotRepository.countAttunedItemsByPlayerCardId(
                        slot.getPlayerCard().getId());
                if (attunedCount >= 3) {
                    throw new IllegalStateException("Cannot attune: player already has 3 attuned items (D&D limit)");
                }
            }
            slot.setIsAttuned(attuned);
        }

        return inventorySlotRepository.save(slot);
    }

    @Override
    public void removeSlot(Long slotId) {
        log.info("Removing inventory slot: {}", slotId);

        if (!inventorySlotRepository.existsById(slotId)) {
            throw new IllegalArgumentException("Inventory slot not found: " + slotId);
        }

        inventorySlotRepository.deleteById(slotId);
    }

    @Override
    public InventorySlot equipItem(Long slotId) {
        log.info("Equipping item in slot: {}", slotId);
        return updateSlot(slotId, null, true, null);
    }

    @Override
    public InventorySlot unequipItem(Long slotId) {
        log.info("Unequipping item in slot: {}", slotId);
        return updateSlot(slotId, null, false, null);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isSlotOwnedByPlayer(Long slotId, Long playerCardId) {
        return inventorySlotRepository.findById(slotId)
                .map(slot -> slot.getPlayerCard().getId().equals(playerCardId))
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasUserAccessToSlot(Long slotId, User user) {
        return inventorySlotRepository.findById(slotId)
                .map(slot -> slot.getPlayerCard().getUser().getId().equals(user.getId()))
                .orElse(false);
    }

    @Override
    public InventorySlot transferItem(Long fromPlayerCardId, Long toPlayerCardId, Long itemId, Integer quantity) {
        log.info("Transferring item {} from player {} to player {}", itemId, fromPlayerCardId, toPlayerCardId);

        // Find source slot
        List<InventorySlot> fromSlots = inventorySlotRepository.findByPlayerCardId(fromPlayerCardId);
        InventorySlot fromSlot = fromSlots.stream()
                .filter(slot -> slot.getItem().getId().equals(itemId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                    "Player " + fromPlayerCardId + " does not have item " + itemId));

        int transferQuantity = quantity != null ? quantity : fromSlot.getQuantity();

        if (fromSlot.getQuantity() < transferQuantity) {
            throw new IllegalArgumentException("Not enough items to transfer");
        }

        // Reduce quantity in source or remove slot
        if (fromSlot.getQuantity() == transferQuantity) {
            inventorySlotRepository.delete(fromSlot);
        } else {
            fromSlot.setQuantity(fromSlot.getQuantity() - transferQuantity);
            inventorySlotRepository.save(fromSlot);
        }

        // Add to target player (not equipped, not attuned when transferred)
        return addItemToPlayer(toPlayerCardId, itemId, transferQuantity, false, false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InventorySlot> getSlotsWithItem(Long itemId) {
        log.debug("Getting all slots with item: {}", itemId);
        return inventorySlotRepository.findAll().stream()
                .filter(slot -> slot.getItem().getId().equals(itemId))
                .toList();
    }

    @Override
    public InventorySlot attuneItem(Long slotId) {
        log.info("Attuning to item in slot: {}", slotId);
        return updateSlot(slotId, null, null, true);
    }

    @Override
    public InventorySlot unattuneItem(Long slotId) {
        log.info("Breaking attunement to item in slot: {}", slotId);
        return updateSlot(slotId, null, null, false);
    }

    @Override
    @Transactional(readOnly = true)
    public long getAttunedItemsCount(Long playerCardId) {
        log.debug("Getting attuned items count for player: {}", playerCardId);
        return inventorySlotRepository.countAttunedItemsByPlayerCardId(playerCardId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InventorySlot> getAttunedItems(Long playerCardId) {
        log.debug("Getting attuned items for player: {}", playerCardId);
        return inventorySlotRepository.findAttunedItemsByPlayerCardId(playerCardId);
    }
}