package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.game.*;
import com.dndwithai.repository.ItemRepository;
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
public class ItemServiceImpl implements ItemService {

    private final ItemRepository itemRepository;
    private final InventorySlotService inventorySlotService;

    // ========== System Items ==========

    @Override
    @Transactional(readOnly = true)
    public List<SystemItem> getAllSystemItems() {
        log.debug("Getting all system items");
        return itemRepository.findAllSystemItems();
    }

    @Override
    public SystemItem createSystemItem(SystemItem item) {
        log.info("Creating system item: {}", item.getName());

        // Check uniqueness of itemIdSuggestion for system items
        if (itemRepository.existsSystemItemByIdSuggestion(item.getItemIdSuggestion())) {
            throw new IllegalArgumentException("System item with itemIdSuggestion '" +
                    item.getItemIdSuggestion() + "' already exists");
        }

        return itemRepository.save(item);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SystemItem> findSystemItemByIdSuggestion(String itemIdSuggestion) {
        String normalized = itemIdSuggestion != null ? itemIdSuggestion.trim().toLowerCase() : "";
        log.debug("Finding system item by itemIdSuggestion: {} -> {}", itemIdSuggestion, normalized);
        if (normalized.isEmpty()) return Optional.empty();
        return itemRepository.findSystemItemByIdSuggestion(normalized);
    }

    // ========== Campaign Items ==========

    @Override
    @Transactional(readOnly = true)
    public List<CampaignItem> getCampaignItems(Campaign campaign) {
        log.debug("Getting campaign items for campaign: {}", campaign.getId());
        return itemRepository.findCampaignItemsByCampaign(campaign);
    }

    @Override
    public CampaignItem createCampaignItem(CampaignItem item) {
        log.info("Creating campaign item: {} for campaign: {}",
                item.getName(), item.getCampaign().getId());

        // Check uniqueness of itemIdSuggestion within campaign
        if (itemRepository.existsCampaignItemByIdSuggestionAndCampaign(
                item.getItemIdSuggestion(), item.getCampaign())) {
            throw new IllegalArgumentException("Campaign item with itemIdSuggestion '" +
                    item.getItemIdSuggestion() + "' already exists in this campaign");
        }

        return itemRepository.save(item);
    }

    @Override
    public SystemItem updateSystemItem(Long id, SystemItem updatedItem) {
        log.info("[ADMIN] Updating system item: {}", id);
        SystemItem existing = itemRepository.findById(id)
                .filter(item -> item instanceof SystemItem)
                .map(item -> (SystemItem) item)
                .orElseThrow(() -> new IllegalArgumentException("System item not found: " + id));
        if (updatedItem.getName() != null) existing.setName(updatedItem.getName());
        if (updatedItem.getType() != null) existing.setType(updatedItem.getType());
        if (updatedItem.getDescription() != null) existing.setDescription(updatedItem.getDescription());
        if (updatedItem.getTemplate() != null) existing.setTemplate(updatedItem.getTemplate());
        if (updatedItem.getProperties() != null) existing.setProperties(updatedItem.getProperties());
        return itemRepository.save(existing);
    }

    @Override
    public CampaignItem updateCampaignItem(Long id, CampaignItem updatedItem) {
        log.info("[ADMIN] Updating campaign item: {}", id);
        CampaignItem existing = itemRepository.findById(id)
                .filter(item -> item instanceof CampaignItem)
                .map(item -> (CampaignItem) item)
                .orElseThrow(() -> new IllegalArgumentException("Campaign item not found: " + id));
        if (updatedItem.getName() != null) existing.setName(updatedItem.getName());
        if (updatedItem.getType() != null) existing.setType(updatedItem.getType());
        if (updatedItem.getDescription() != null) existing.setDescription(updatedItem.getDescription());
        if (updatedItem.getTemplate() != null) existing.setTemplate(updatedItem.getTemplate());
        if (updatedItem.getProperties() != null) existing.setProperties(updatedItem.getProperties());
        return itemRepository.save(existing);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CampaignItem> findCampaignItemByIdSuggestion(String itemIdSuggestion, Campaign campaign) {
        String normalized = itemIdSuggestion != null ? itemIdSuggestion.trim().toLowerCase() : "";
        log.debug("Finding campaign item by itemIdSuggestion: {} -> {} in campaign: {}",
                itemIdSuggestion, normalized, campaign.getId());
        if (normalized.isEmpty()) return Optional.empty();
        return itemRepository.findCampaignItemByIdSuggestionAndCampaign(normalized, campaign);
    }

    // ========== Custom Items ==========

    @Override
    @Transactional(readOnly = true)
    public List<CustomItem> getCustomItems(PlayerCard playerCard) {
        log.debug("Getting custom items for player card: {}", playerCard.getId());
        return itemRepository.findCustomItemsByPlayerCard(playerCard);
    }

    @Override
    public CustomItem createCustomItem(CustomItem item) {
        log.debug("Creating custom item: {} for player card: {}",
                item.getName(), item.getPlayerCard().getId());

        // Check uniqueness of itemIdSuggestion within player card
        if (itemRepository.existsCustomItemByIdSuggestionAndPlayerCard(
                item.getItemIdSuggestion(), item.getPlayerCard())) {
            throw new IllegalArgumentException("Custom item with itemIdSuggestion '" +
                    item.getItemIdSuggestion() + "' already exists for this player");
        }

        return itemRepository.save(item);
    }

    @Override
    public CustomItem updateCustomItem(Long id, CustomItem updatedItem) {
        log.debug("Updating custom item: {}", id);

        CustomItem existing = itemRepository.findById(id)
                .filter(item -> item instanceof CustomItem)
                .map(item -> (CustomItem) item)
                .orElseThrow(() -> new IllegalArgumentException("Custom item not found: " + id));

        // Update fields (itemIdSuggestion and playerCard are immutable)
        if (updatedItem.getName() != null) existing.setName(updatedItem.getName());
        if (updatedItem.getType() != null) existing.setType(updatedItem.getType());
        if (updatedItem.getDescription() != null) existing.setDescription(updatedItem.getDescription());
        if (updatedItem.getTemplate() != null) existing.setTemplate(updatedItem.getTemplate());
        if (updatedItem.getProperties() != null) existing.setProperties(updatedItem.getProperties());

        return itemRepository.save(existing);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CustomItem> findCustomItemByIdSuggestion(String itemIdSuggestion, PlayerCard playerCard) {
        String normalized = itemIdSuggestion != null ? itemIdSuggestion.trim().toLowerCase() : "";
        log.debug("Finding custom item by itemIdSuggestion: {} -> {} for player card: {}",
                itemIdSuggestion, normalized, playerCard.getId());
        if (normalized.isEmpty()) return Optional.empty();
        return itemRepository.findCustomItemByIdSuggestionAndPlayerCard(normalized, playerCard);
    }

    @Override
    public void deleteCustomItem(Long id) {
        log.info("Deleting custom item: {}", id);

        Item item = itemRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + id));

        if (!(item instanceof CustomItem)) {
            throw new IllegalStateException("Can only delete custom items. This is a " +
                    item.getClass().getSimpleName());
        }

        // Proactively remove any inventory slots referencing this item to satisfy DB FK constraints
        try {
            List<InventorySlot> slots = inventorySlotService.getSlotsWithItem(id);
            if (!slots.isEmpty()) {
                log.info("Deleting {} inventory slot(s) referencing item {} before item delete", slots.size(), id);
                for (InventorySlot slot : slots) {
                    inventorySlotService.removeSlot(slot.getId());
                }
            }
        } catch (Exception e) {
            log.warn("Failed cleaning up inventory slots for item {}: {}", id, e.getMessage());
        }

        itemRepository.deleteById(id);
    }

    @Override
    public void deleteItemAny(Long id) {
        log.info("[ADMIN] Deleting item (any type): {}", id);
        Item item = itemRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + id));
        // Proactively remove any inventory slots referencing this item to satisfy DB FK constraints
        try {
            List<InventorySlot> slots = inventorySlotService.getSlotsWithItem(id);
            if (!slots.isEmpty()) {
                log.info("[ADMIN] Deleting {} inventory slot(s) referencing item {} before item delete", slots.size(), id);
                for (InventorySlot slot : slots) {
                    inventorySlotService.removeSlot(slot.getId());
                }
            }
        } catch (Exception e) {
            log.warn("[ADMIN] Failed cleaning up inventory slots for item {}: {}", id, e.getMessage());
        }

        itemRepository.deleteById(id);
    }

    // ========== Generic Item Operations ==========

    @Override
    @Transactional(readOnly = true)
    public Optional<Item> findItemById(Long id) {
        log.debug("Finding item by ID: {}", id);
        return itemRepository.findById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> getAvailableItems(Campaign campaign, PlayerCard playerCard) {
        log.debug("Getting available items for player card: {} in campaign: {}",
                playerCard.getId(), campaign.getId());
        return itemRepository.findAllAvailableItems(campaign.getId(), playerCard.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Item> findItemByIdSuggestion(String itemIdSuggestion, Campaign campaign, PlayerCard playerCard) {
        // Normalize to lowercase for case-insensitive matching (DB stores lowercase suggestions)
        String normalizedSuggestion = itemIdSuggestion != null ? itemIdSuggestion.trim().toLowerCase() : "";
        log.debug("Finding item by itemIdSuggestion: {} -> normalized: {} (campaign: {}, player: {})",
                itemIdSuggestion, normalizedSuggestion, campaign.getId(), playerCard.getId());
        if (normalizedSuggestion.isEmpty()) return Optional.empty();

        // Search priority: System -> Campaign -> Custom
        Optional<Item> systemItem = itemRepository.findSystemItemByIdSuggestion(normalizedSuggestion)
                .map(item -> (Item) item);
        if (systemItem.isPresent()) {
            log.debug("[Service] Found system item '{}' with id {}", normalizedSuggestion, systemItem.get().getId());
            return systemItem;
        }

        Optional<Item> campaignItem = itemRepository.findCampaignItemByIdSuggestionAndCampaign(
                        normalizedSuggestion, campaign)
                .map(item -> (Item) item);
        if (campaignItem.isPresent()) {
            log.debug("[Service] Found campaign item '{}' with id {}", normalizedSuggestion, campaignItem.get().getId());
            return campaignItem;
        }

        return itemRepository.findCustomItemByIdSuggestionAndPlayerCard(normalizedSuggestion, playerCard)
                .map(item -> (Item) item);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> searchItemsByName(String searchText, Campaign campaign, PlayerCard playerCard) {
        log.debug("Searching items by name: {} (campaign: {}, player: {})",
                searchText, campaign.getId(), playerCard.getId());
        return itemRepository.searchByName(searchText, campaign.getId(), playerCard.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> searchSystemItemsByName(String searchText) {
        log.debug("Searching system items by name: {}", searchText);
        return itemRepository.searchSystemItemsByName(searchText);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> searchCampaignItemsByName(String searchText, Campaign campaign) {
        log.debug("Searching campaign items by name: {} (campaign: {})", searchText, campaign.getId());
        return itemRepository.searchCampaignItemsByName(searchText, campaign.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Item> getItemsByType(String type) {
        log.debug("Getting items by type: {}", type);
        return itemRepository.findByType(type);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean canDeleteItem(Long itemId) {
        log.debug("Checking if item {} can be deleted", itemId);
        List<InventorySlot> slots = inventorySlotService.getSlotsWithItem(itemId);
        return slots.isEmpty();
    }
}