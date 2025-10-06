package com.dndwithai.controller;

import com.dndwithai.model.User;
import com.dndwithai.model.game.InventorySlot;
import com.dndwithai.service.InventorySlotService;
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
 * Controller for managing player inventory slots (item ownership).
 */
@RestController
@RequestMapping("/api/inventory")
@RequiredArgsConstructor
@Slf4j
public class InventorySlotController {

    private final InventorySlotService inventorySlotService;

    @GetMapping("/player/{playerCardId}")
    public ResponseEntity<List<InventorySlot>> getPlayerInventory(@PathVariable Long playerCardId,
                                                                  Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting inventory for player card {} (user: {})", playerCardId, user.getUsername());

        List<InventorySlot> inventory = inventorySlotService.getPlayerInventory(playerCardId);
        return ResponseEntity.ok(inventory);
    }

    @GetMapping("/slot/{id}")
    public ResponseEntity<InventorySlot> getSlot(@PathVariable Long id,
                                                 Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting inventory slot {} (user: {})", id, user.getUsername());

        Optional<InventorySlot> slotOpt = inventorySlotService.getSlotById(id);
        if (slotOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        InventorySlot slot = slotOpt.get();

        // Check access
        if (!inventorySlotService.hasUserAccessToSlot(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        return ResponseEntity.ok(slot);
    }

    @PostMapping("/player/{playerCardId}/add")
    public ResponseEntity<InventorySlot> addItemToPlayer(@PathVariable Long playerCardId,
                                                         @RequestBody AddItemRequest request,
                                                         Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Adding item {} to player {} (user: {})", request.itemId, playerCardId, user.getUsername());

        try {
            InventorySlot slot = inventorySlotService.addItemToPlayer(
                playerCardId,
                request.itemId,
                request.quantity,
                request.equipped,
                request.attuned
            );
            return ResponseEntity.status(HttpStatus.CREATED).body(slot);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to add item: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        } catch (IllegalStateException e) {
            log.warn("Attunement limit reached: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
    }

    @PutMapping("/slot/{id}")
    public ResponseEntity<InventorySlot> updateSlot(@PathVariable Long id,
                                                    @RequestBody UpdateSlotRequest request,
                                                    Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Updating inventory slot {} (user: {})", id, user.getUsername());

        // Check access
        if (!inventorySlotService.hasUserAccessToSlot(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            InventorySlot updated = inventorySlotService.updateSlot(
                id, request.quantity, request.equipped, request.attuned);
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to update slot: {}", e.getMessage());
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            log.warn("Attunement limit reached: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
    }

    @DeleteMapping("/slot/{id}")
    public ResponseEntity<Map<String, Object>> removeSlot(@PathVariable Long id,
                                                          Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Removing inventory slot {} (user: {})", id, user.getUsername());

        // Check access
        if (!inventorySlotService.hasUserAccessToSlot(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            inventorySlotService.removeSlot(id);
            return ResponseEntity.ok(Map.of("success", true, "message", "Item removed from inventory"));
        } catch (IllegalArgumentException e) {
            log.warn("Failed to remove slot: {}", e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    @PutMapping("/slot/{id}/equip")
    public ResponseEntity<InventorySlot> equipItem(@PathVariable Long id,
                                                   Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Equipping item in slot {} (user: {})", id, user.getUsername());

        // Check access
        if (!inventorySlotService.hasUserAccessToSlot(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            InventorySlot slot = inventorySlotService.equipItem(id);
            return ResponseEntity.ok(slot);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PutMapping("/slot/{id}/unequip")
    public ResponseEntity<InventorySlot> unequipItem(@PathVariable Long id,
                                                     Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Unequipping item in slot {} (user: {})", id, user.getUsername());

        // Check access
        if (!inventorySlotService.hasUserAccessToSlot(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            InventorySlot slot = inventorySlotService.unequipItem(id);
            return ResponseEntity.ok(slot);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PutMapping("/slot/{id}/attune")
    public ResponseEntity<InventorySlot> attuneItem(@PathVariable Long id,
                                                    Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Attuning to item in slot {} (user: {})", id, user.getUsername());

        // Check access
        if (!inventorySlotService.hasUserAccessToSlot(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            InventorySlot slot = inventorySlotService.attuneItem(id);
            return ResponseEntity.ok(slot);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            log.warn("Attunement limit reached: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
    }

    @PutMapping("/slot/{id}/unattune")
    public ResponseEntity<InventorySlot> unattuneItem(@PathVariable Long id,
                                                      Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Breaking attunement to item in slot {} (user: {})", id, user.getUsername());

        // Check access
        if (!inventorySlotService.hasUserAccessToSlot(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            InventorySlot slot = inventorySlotService.unattuneItem(id);
            return ResponseEntity.ok(slot);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/player/{playerCardId}/attuned")
    public ResponseEntity<List<InventorySlot>> getAttunedItems(@PathVariable Long playerCardId,
                                                               Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting attuned items for player card {} (user: {})", playerCardId, user.getUsername());

        List<InventorySlot> attunedItems = inventorySlotService.getAttunedItems(playerCardId);
        return ResponseEntity.ok(attunedItems);
    }

    @PostMapping("/transfer")
    public ResponseEntity<InventorySlot> transferItem(@RequestBody TransferItemRequest request,
                                                      Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Transferring item {} from player {} to {} (user: {})",
                request.itemId, request.fromPlayerCardId, request.toPlayerCardId, user.getUsername());

        try {
            InventorySlot newSlot = inventorySlotService.transferItem(
                request.fromPlayerCardId,
                request.toPlayerCardId,
                request.itemId,
                request.quantity
            );
            return ResponseEntity.status(HttpStatus.CREATED).body(newSlot);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to transfer item: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    // Request DTOs
    public record AddItemRequest(Long itemId, Integer quantity, Boolean equipped, Boolean attuned) {}
    public record UpdateSlotRequest(Integer quantity, Boolean equipped, Boolean attuned) {}
    public record TransferItemRequest(Long fromPlayerCardId, Long toPlayerCardId, Long itemId, Integer quantity) {}
}