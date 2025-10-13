package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.*;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.ItemService;
import com.dndwithai.service.PlayerCardService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Controller for managing items (System, Campaign, and Custom).
 */
@RestController
@RequestMapping("/api/items")
@RequiredArgsConstructor
@Slf4j
public class InventoryItemController {

    private final ItemService itemService;
    private final CampaignService campaignService;
    private final PlayerCardService playerCardService;

    // ========== System Items ==========

    @GetMapping("/system")
    public ResponseEntity<List<SystemItem>> getAllSystemItems() {
        log.info("Getting all system items");
        List<SystemItem> items = itemService.getAllSystemItems();
        return ResponseEntity.ok(items);
    }

    @PostMapping("/system")
    public ResponseEntity<SystemItem> createSystemItem(@Valid @RequestBody SystemItem item) {
        log.info("Creating system item: {}", item.getName());
        try {
            SystemItem created = itemService.createSystemItem(item);
            return ResponseEntity.status(HttpStatus.CREATED).body(created);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to create system item: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    // ========== Campaign Items ==========

    @GetMapping("/campaign/{campaignId}")
    public ResponseEntity<List<CampaignItem>> getCampaignItems(@PathVariable Long campaignId) {
        log.info("Getting campaign items for campaign: {}", campaignId);

        Campaign campaign = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));

        List<CampaignItem> items = itemService.getCampaignItems(campaign);
        return ResponseEntity.ok(items);
    }

    @PostMapping("/campaign")
    public ResponseEntity<CampaignItem> createCampaignItem(@Valid @RequestBody CampaignItem item,
                                                           @RequestParam Long campaignId) {
        log.info("Creating campaign item: {} for campaign: {}", item.getName(), campaignId);

        Campaign campaign = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));

        item.setCampaign(campaign);

        try {
            CampaignItem created = itemService.createCampaignItem(item);
            return ResponseEntity.status(HttpStatus.CREATED).body(created);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to create campaign item: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    // ========== Custom Items ==========

    @GetMapping("/custom/player/{playerCardId}")
    public ResponseEntity<List<CustomItem>> getCustomItems(@PathVariable Long playerCardId) {
        log.info("Getting custom items for player card: {}", playerCardId);

        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        List<CustomItem> items = itemService.getCustomItems(playerCard);
        return ResponseEntity.ok(items);
    }

    @PostMapping("/custom")
    public ResponseEntity<CustomItem> createCustomItem(@Valid @RequestBody CustomItem item,
                                                        @RequestParam Long playerCardId) {
        log.info("Creating custom item: {} for player: {}", item.getName(), playerCardId);

        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        item.setPlayerCard(playerCard);

        try {
            CustomItem created = itemService.createCustomItem(item);
            return ResponseEntity.status(HttpStatus.CREATED).body(created);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to create custom item: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @PutMapping("/custom/{id}")
    public ResponseEntity<CustomItem> updateCustomItem(@PathVariable Long id,
                                                        @Valid @RequestBody CustomItem item,
                                                        Authentication authentication) {
        log.info("Updating custom item: {}", id);

        try {
            CustomItem updated = itemService.updateCustomItem(id, item);
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException e) {
            log.warn("Custom item not found: {}", e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    @DeleteMapping("/custom/{id}")
    public ResponseEntity<Map<String, Object>> deleteCustomItem(@PathVariable Long id) {
        log.info("Deleting custom item: {}", id);

        try {
            itemService.deleteCustomItem(id);
            return ResponseEntity.ok(Map.of("success", true, "message", "Custom item deleted successfully"));
        } catch (IllegalArgumentException e) {
            log.warn("Item not found: {}", e.getMessage());
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            log.warn("Cannot delete item: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    // ========== Generic Item Operations ==========

    @GetMapping("/{id}")
    public ResponseEntity<Item> getItemById(@PathVariable Long id) {
        log.info("Getting item by ID: {}", id);

        Optional<Item> itemOpt = itemService.findItemById(id);
        itemOpt.ifPresent(it -> {
            try {
                String tpl = it.getTemplate();
                int tlen = tpl != null ? tpl.length() : 0;
                int effLen = 0;
                try {
                    Object eff = it.getProperties() != null ? it.getProperties().get("effects") : null;
                    if (eff instanceof java.util.List<?>) effLen = ((java.util.List<?>) eff).size();
                } catch (Exception ignore) {}
                log.debug("[API/items/{}/get] name='{}' type='{}' tplLen={} tplPreview='{}' effectsLen={}",
                        id, it.getName(), it.getType(), tlen,
                        tpl != null ? tpl.substring(0, Math.min(60, tpl.length())) : "",
                        effLen);
            } catch (Exception ignore) {}
        });
        return itemOpt.map(ResponseEntity::ok)
                      .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/dto")
    public ResponseEntity<Map<String, Object>> getItemByIdDto(@PathVariable Long id) {
        log.info("Getting item DTO by ID: {}", id);

        Optional<Item> itemOpt = itemService.findItemById(id);
        if (itemOpt.isEmpty()) return ResponseEntity.notFound().build();
        Item it = itemOpt.get();
        try {
            String tpl = it.getTemplate();
            int effLen = 0;
            Object eff = it.getProperties() != null ? it.getProperties().get("effects") : null;
            if (eff instanceof java.util.List<?>) effLen = ((java.util.List<?>) eff).size();
            log.debug("[API/items/{}/dto] name='{}' type='{}' tplLen={} tplPreview='{}' effectsLen={}",
                    id, it.getName(), it.getType(), tpl != null ? tpl.length() : 0,
                    tpl != null ? tpl.substring(0, Math.min(60, tpl.length())) : "",
                    effLen);
        } catch (Exception ignore) {}
        return ResponseEntity.ok(toDto(it));
    }

    @GetMapping("/by-suggestion/{itemIdSuggestion}")
    public ResponseEntity<Item> getItemByIdSuggestion(@PathVariable String itemIdSuggestion,
                                                       @RequestParam Long campaignId,
                                                       @RequestParam Long playerCardId) {
        log.info("Getting item by itemIdSuggestion: {} (campaign: {}, player: {})",
                itemIdSuggestion, campaignId, playerCardId);

        Campaign campaign = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));
        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        Optional<Item> itemOpt = itemService.findItemByIdSuggestion(itemIdSuggestion, campaign, playerCard);
        itemOpt.ifPresent(it -> {
            try {
                String tpl = it.getTemplate();
                int tlen = tpl != null ? tpl.length() : 0;
                int effLen = 0;
                try {
                    Object eff = it.getProperties() != null ? it.getProperties().get("effects") : null;
                    if (eff instanceof java.util.List<?>) effLen = ((java.util.List<?>) eff).size();
                } catch (Exception ignore) {}
                log.debug("[API/items/by-suggestion] sugg='{}' -> id={} name='{}' type='{}' tplLen={} tplPreview='{}' effectsLen={}",
                        itemIdSuggestion, it.getId(), it.getName(), it.getType(), tlen,
                        tpl != null ? tpl.substring(0, Math.min(60, tpl.length())) : "",
                        effLen);
            } catch (Exception ignore) {}
        });
        return itemOpt.map(ResponseEntity::ok)
                      .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/by-suggestion/{itemIdSuggestion}/dto")
    public ResponseEntity<Map<String, Object>> getItemByIdSuggestionDto(@PathVariable String itemIdSuggestion,
                                                       @RequestParam Long campaignId,
                                                       @RequestParam Long playerCardId) {
        log.info("Getting item DTO by itemIdSuggestion: {} (campaign: {}, player: {})",
                itemIdSuggestion, campaignId, playerCardId);

        Campaign campaign = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));
        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        Optional<Item> itemOpt = itemService.findItemByIdSuggestion(itemIdSuggestion, campaign, playerCard);
        if (itemOpt.isEmpty()) return ResponseEntity.notFound().build();
        Item it = itemOpt.get();
        try {
            String tpl = it.getTemplate();
            int effLen = 0;
            Object eff = it.getProperties() != null ? it.getProperties().get("effects") : null;
            if (eff instanceof java.util.List<?>) effLen = ((java.util.List<?>) eff).size();
            log.debug("[API/items/by-suggestion/dto] sugg='{}' -> id={} name='{}' type='{}' tplLen={} tplPreview='{}' effectsLen={}",
                    itemIdSuggestion, it.getId(), it.getName(), it.getType(), tpl != null ? tpl.length() : 0,
                    tpl != null ? tpl.substring(0, Math.min(60, tpl.length())) : "",
                    effLen);
        } catch (Exception ignore) {}
        return ResponseEntity.ok(toDto(it));
    }

    private Map<String, Object> toDto(Item it) {
        Map<String, Object> dto = new java.util.HashMap<>();
        dto.put("id", it.getId());
        dto.put("itemIdSuggestion", it.getItemIdSuggestion());
        dto.put("name", it.getName());
        dto.put("type", it.getType());
        if (it.getDescription() != null) dto.put("description", it.getDescription());
        if (it.getTemplate() != null) dto.put("template", it.getTemplate());
        dto.put("createdAt", it.getCreatedAt() != null ? it.getCreatedAt().toString() : null);
        // include properties as-is
        if (it.getProperties() != null) dto.put("properties", it.getProperties());
        // polymorphic hints
        try { dto.put("itemType", it.getItemType()); } catch (Exception ignore) {}
        try { dto.put("editable", it.isEditable()); } catch (Exception ignore) {}
        return dto;
    }

    @GetMapping("/search")
    public ResponseEntity<List<Item>> searchItems(@RequestParam String q,
                                                   @RequestParam Long campaignId,
                                                   @RequestParam Long playerCardId) {
        log.info("Searching items by name: {} (campaign: {}, player: {})", q, campaignId, playerCardId);

        if (q == null || q.isBlank()) {
            return ResponseEntity.badRequest().build();
        }

        Campaign campaign = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));
        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        List<Item> results = itemService.searchItemsByName(q, campaign, playerCard);
        return ResponseEntity.ok(results);
    }

    @GetMapping("/search/system")
    public ResponseEntity<List<Item>> searchSystemItems(@RequestParam String q) {
        log.info("Searching system items by name: {}", q);

        if (q == null || q.isBlank()) {
            return ResponseEntity.badRequest().build();
        }

        List<Item> results = itemService.searchSystemItemsByName(q);
        return ResponseEntity.ok(results);
    }

    @GetMapping("/search/campaign")
    public ResponseEntity<List<Item>> searchCampaignItems(@RequestParam String q,
                                                           @RequestParam Long campaignId) {
        log.info("Searching campaign items by name: {} (campaign: {})", q, campaignId);

        if (q == null || q.isBlank()) {
            return ResponseEntity.badRequest().build();
        }

        Campaign campaign = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));

        List<Item> results = itemService.searchCampaignItemsByName(q, campaign);
        return ResponseEntity.ok(results);
    }

    @GetMapping("/available")
    public ResponseEntity<List<Item>> getAvailableItems(@RequestParam Long campaignId,
                                                        @RequestParam Long playerCardId) {
        log.info("Getting available items for campaign {} and player {}", campaignId, playerCardId);

        Campaign campaign = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));
        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        List<Item> items = itemService.getAvailableItems(campaign, playerCard);
        return ResponseEntity.ok(items);
    }

    @GetMapping("/type/{type}")
    public ResponseEntity<List<Item>> getItemsByType(@PathVariable String type) {
        log.info("Getting items by type: {}", type);
        List<Item> items = itemService.getItemsByType(type);
        return ResponseEntity.ok(items);
    }
}