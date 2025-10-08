package com.dndwithai.controller;

import com.dndwithai.model.User;
import com.dndwithai.model.game.SpellSlot;
import com.dndwithai.service.SpellSlotService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/spell-slots")
@RequiredArgsConstructor
@Slf4j
public class SpellSlotController {

    private final SpellSlotService spellSlotService;

    @GetMapping("/player/{playerCardId}")
    public ResponseEntity<List<SpellSlot>> getSpells(@PathVariable Long playerCardId) {
        log.info("Getting spell slots for player card: {}", playerCardId);
        return ResponseEntity.ok(spellSlotService.getSpellsByPlayerCardId(playerCardId));
    }

    @PostMapping("/player/{playerCardId}")
    public ResponseEntity<SpellSlot> addSpell(@PathVariable Long playerCardId,
                                              @RequestBody AddSpellRequest request,
                                              Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Adding spell {} to player {} (user: {})", request.itemId, playerCardId, user.getUsername());
        try {
            SpellSlot slot = spellSlotService.addSpellToPlayer(
                    playerCardId,
                    request.itemId,
                    request.armorAsMainEquipped,
                    request.defensesEquipped,
                    request.prepared,
                    request.favorite
            );
            return ResponseEntity.status(HttpStatus.CREATED).body(slot);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to add spell: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @PutMapping("/slot/{id}")
    public ResponseEntity<SpellSlot> updateSlot(@PathVariable Long id,
                                                @RequestBody UpdateSlotRequest request,
                                                Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Updating spell slot {} (user: {})", id, user.getUsername());
        try {
            SpellSlot updated = spellSlotService.updateSlot(
                    id,
                    request.armorAsMainEquipped,
                    request.defensesEquipped,
                    request.prepared,
                    request.favorite
            );
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException e) {
            log.warn("Failed to update spell slot: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/slot/{id}")
    public ResponseEntity<Void> removeSlot(@PathVariable Long id) {
        log.info("Removing spell slot: {}", id);
        try {
            spellSlotService.removeSlot(id);
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException e) {
            log.warn("Failed to remove spell slot: {}", e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/migrate/{playerCardId}")
    public ResponseEntity<Integer> migrate(@PathVariable Long playerCardId,
                                           @RequestParam(defaultValue = "true") boolean clearJsonAfter,
                                           Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Migrating JSON spells to slots for player {} (user: {})", playerCardId, user.getUsername());
        try {
            int migrated = spellSlotService.migrateJsonSpellsToSlots(playerCardId, clearJsonAfter);
            return ResponseEntity.ok(migrated);
        } catch (IllegalArgumentException e) {
            log.warn("Migration failed: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    public record AddSpellRequest(Long itemId, Boolean armorAsMainEquipped, Boolean defensesEquipped, Boolean prepared, Boolean favorite) {}
    public record UpdateSlotRequest(Boolean armorAsMainEquipped, Boolean defensesEquipped, Boolean prepared, Boolean favorite) {}
}


