package com.dndwithai.controller;

import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.UserRepository;
import com.dndwithai.service.CharacterLibraryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * REST controller for managing the "My Characters" library.
 * These are multiplayer-portable characters that can join any game.
 */
@RestController
@RequestMapping("/characters/multiplayer")
@RequiredArgsConstructor
@Slf4j
@Transactional
public class CharacterLibraryController {

    private final CharacterLibraryService characterLibraryService;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    /**
     * List all multiplayer characters for the current user.
     * GET /api/characters/multiplayer
     */
    @GetMapping
    public ResponseEntity<?> listCharacters(Authentication auth) {
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        List<PlayerCard> characters = characterLibraryService.listMultiplayerCharacters(user);
        
        List<Map<String, Object>> response = characters.stream()
                .map(this::mapCharacterToResponse)
                .toList();

        return ResponseEntity.ok(response);
    }

    /**
     * Get a specific multiplayer character.
     * GET /api/characters/multiplayer/{id}
     */
    @GetMapping("/{id}")
    public ResponseEntity<?> getCharacter(
            @PathVariable Long id,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<PlayerCard> characterOpt = characterLibraryService.getMultiplayerCharacter(user, id);
        if (characterOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(mapCharacterToDetailResponse(characterOpt.get()));
    }

    /**
     * Save a new multiplayer character.
     * POST /api/characters/multiplayer
     */
    @PostMapping
    public ResponseEntity<?> createCharacter(
            @RequestBody CreateCharacterRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        try {
            PlayerCard playerCard;
            if (request.playerCardJson != null) {
                playerCard = objectMapper.readValue(request.playerCardJson, PlayerCard.class);
            } else {
                playerCard = new PlayerCard();
                playerCard.setName(request.name);
                playerCard.setRace(request.race);
                playerCard.setPlayerClass(request.playerClass);
                playerCard.setBackground(request.background);
                playerCard.setLevel(request.level != null ? request.level : 1);
            }

            PlayerCard saved = characterLibraryService.saveMultiplayerCharacter(user, playerCard);
            
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "id", saved.getId(),
                    "character", mapCharacterToResponse(saved)
            ));
        } catch (Exception e) {
            log.error("[CharacterLibrary] Failed to create character", e);
            return ResponseEntity.badRequest().body(Map.of("error", "Failed to create character: " + e.getMessage()));
        }
    }

    /**
     * Update a multiplayer character.
     * PUT /api/characters/multiplayer/{id}
     */
    @PutMapping("/{id}")
    public ResponseEntity<?> updateCharacter(
            @PathVariable Long id,
            @RequestBody UpdateCharacterRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        try {
            PlayerCard updates;
            if (request.playerCardJson != null) {
                updates = objectMapper.readValue(request.playerCardJson, PlayerCard.class);
            } else {
                updates = new PlayerCard();
                updates.setName(request.name);
                updates.setRace(request.race);
                updates.setPlayerClass(request.playerClass);
                updates.setBackground(request.background);
                updates.setLevel(request.level);
            }

            Optional<PlayerCard> savedOpt = characterLibraryService.updateMultiplayerCharacter(user, id, updates);
            if (savedOpt.isEmpty()) {
                return ResponseEntity.notFound().build();
            }

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "character", mapCharacterToResponse(savedOpt.get())
            ));
        } catch (Exception e) {
            log.error("[CharacterLibrary] Failed to update character", e);
            return ResponseEntity.badRequest().body(Map.of("error", "Failed to update character: " + e.getMessage()));
        }
    }

    /**
     * Delete a multiplayer character.
     * DELETE /api/characters/multiplayer/{id}
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteCharacter(
            @PathVariable Long id,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        boolean deleted = characterLibraryService.deleteMultiplayerCharacter(user, id);
        if (!deleted) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(Map.of("success", true));
    }

    /**
     * Copy a campaign character to the multiplayer library.
     * POST /api/characters/multiplayer/copy
     */
    @PostMapping("/copy")
    public ResponseEntity<?> copyToLibrary(
            @RequestBody CopyCharacterRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        try {
            PlayerCard copy = characterLibraryService.copyToLibrary(user, request.sourceCharacterId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "id", copy.getId(),
                    "character", mapCharacterToResponse(copy)
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[CharacterLibrary] Failed to copy character", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to copy character"));
        }
    }

    // ==================== HELPERS ====================

    private User getUser(Authentication auth) {
        if (auth == null || auth.getPrincipal() == null) {
            return null;
        }
        try {
            // Get user ID from principal, then fetch fresh from DB to avoid lazy loading issues
            User principal = (User) auth.getPrincipal();
            return userRepository.findById(principal.getId()).orElse(null);
        } catch (ClassCastException e) {
            return null;
        }
    }

    private Map<String, Object> mapCharacterToResponse(PlayerCard pc) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", pc.getId());
        map.put("name", pc.getName());
        map.put("race", pc.getRace());
        map.put("class", pc.getPlayerClass());
        map.put("background", pc.getBackground());
        map.put("level", pc.getLevel());
        map.put("lastPlayedGameId", pc.getLastPlayedGameId());
        map.put("lastPlayedAt", pc.getLastPlayedAt());
        return map;
    }

    private Map<String, Object> mapCharacterToDetailResponse(PlayerCard pc) {
        Map<String, Object> map = mapCharacterToResponse(pc);
        // Add more details for full character view
        map.put("hp", pc.getHp());
        map.put("tempHP", pc.getTempHP());
        map.put("currency", pc.getCurrency());
        map.put("exp", pc.getExp());
        map.put("abilities", pc.getAbilities());
        map.put("skills", pc.getSkills());
        map.put("savingThrows", pc.getSavingThrows());
        map.put("spells", pc.getSpells());
        return map;
    }

    // ==================== REQUEST CLASSES ====================

    public record CreateCharacterRequest(
            String playerCardJson,
            String name,
            String race,
            String playerClass,
            String background,
            Integer level
    ) {}

    public record UpdateCharacterRequest(
            String playerCardJson,
            String name,
            String race,
            String playerClass,
            String background,
            Integer level
    ) {}

    public record CopyCharacterRequest(Long sourceCharacterId) {}
}
