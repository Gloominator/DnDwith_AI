package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.model.multiplayer.ParticipantStatus;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.dndwithai.repository.UserRepository;
import com.dndwithai.service.AIService;
import com.dndwithai.service.CharacterLibraryService;
import com.dndwithai.service.LightPlayerCardService;
import com.dndwithai.service.MultiplayerService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * REST controller for multiplayer game management.
 */
@RestController
@RequestMapping("/multiplayer")
@RequiredArgsConstructor
@Slf4j
@Transactional
public class MultiplayerController {

    private final MultiplayerService multiplayerService;
    private final CharacterLibraryService characterLibraryService;
    private final CampaignRepository campaignRepository;
    private final UserRepository userRepository;
    private final PlayerCardRepository playerCardRepository;
    private final AIService aiService;
    private final LightPlayerCardService lightPlayerCardService;
    private final ObjectMapper objectMapper;

    // ==================== GAME MANAGEMENT ====================

    /**
     * Open a campaign for multiplayer play.
     * POST /api/multiplayer/open
     */
    @PostMapping("/open")
    public ResponseEntity<?> openGame(
            @RequestBody OpenGameRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> campaignOpt = campaignRepository.findById(request.gameId);
        if (campaignOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Campaign not found"));
        }

        Campaign campaign = campaignOpt.get();
        
        // Verify ownership
        if (!campaign.getUser().getId().equals(user.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "Not your campaign"));
        }

        try {
            Campaign updated = multiplayerService.openForMultiplayer(
                    campaign, 
                    request.multiplayerName, 
                    request.password
            );
            
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "gameId", updated.getId(),
                    "gameCode", updated.getId().toString()
            ));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to open game", e);
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Close a campaign for multiplayer (kick all guests).
     * POST /api/multiplayer/close
     */
    @PostMapping("/close")
    public ResponseEntity<?> closeGame(
            @RequestBody GameIdRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> campaignOpt = campaignRepository.findById(request.gameId);
        if (campaignOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Campaign not found"));
        }

        Campaign campaign = campaignOpt.get();
        
        // Verify ownership
        if (!campaign.getUser().getId().equals(user.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "Not your campaign"));
        }

        try {
            multiplayerService.closeMultiplayer(campaign);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to close game", e);
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * List joinable multiplayer games.
     * GET /api/multiplayer/games
     */
    @GetMapping("/games")
    public ResponseEntity<?> listGames(
            @RequestParam(required = false) String search,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        List<Campaign> games;
        if (search != null && !search.isBlank()) {
            games = multiplayerService.searchGames(search);
        } else {
            games = multiplayerService.listJoinableGames();
        }

        List<Map<String, Object>> response = games.stream()
                .map(this::mapGameToResponse)
                .toList();

        return ResponseEntity.ok(response);
    }

    /**
     * Get game details for join screen.
     * GET /api/multiplayer/game/{gameId}
     */
    @GetMapping("/game/{gameId}")
    public ResponseEntity<?> getGameDetails(
            @PathVariable Long gameId,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = multiplayerService.getGameDetails(gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        Campaign game = gameOpt.get();
        List<MultiplayerParticipant> participants = multiplayerService.getParticipants(gameId);

        Map<String, Object> response = new HashMap<>(mapGameToResponse(game));
        response.put("players", participants.stream()
                .filter(p -> p.getStatus() != ParticipantStatus.LEFT)
                .map(this::mapParticipantToResponse)
                .toList());
        response.put("synopsis", game.getSynopsis()); // For session 0 context

        return ResponseEntity.ok(response);
    }

    /**
     * Get host context for guest Session 0.
     * Returns synopsis, preferences, and adventure summary that guests need to adapt their character.
     * GET /api/multiplayer/game/{gameId}/context
     */
    @GetMapping("/game/{gameId}/context")
    public ResponseEntity<?> getGameContextForSession0(
            @PathVariable Long gameId,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = multiplayerService.getGameDetails(gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        Campaign game = gameOpt.get();

        // Return host's context for guest Session 0
        Map<String, Object> context = new HashMap<>();
        context.put("gameId", game.getId());
        context.put("gameName", game.getMultiplayerName() != null ? game.getMultiplayerName() : game.getName());
        context.put("hostName", game.getUser().getUsername());
        context.put("synopsis", game.getSynopsis() != null ? game.getSynopsis() : "");
        context.put("preferences", game.getPreferences() != null ? game.getPreferences() : "");

        // Build readable adventure summary from structured data
        String summaryStr = "";
        if (game.getAdventureSummary() != null) {
            StringBuilder sb = new StringBuilder();
            String history = game.getAdventureSummary().getAdventureHistory();
            String relationships = game.getAdventureSummary().getKeyRelationships();
            if (history != null && !history.isBlank()) {
                sb.append(history);
            }
            if (relationships != null && !relationships.isBlank()) {
                if (sb.length() > 0) sb.append("\n\n");
                sb.append("Key Relationships:\n").append(relationships);
            }
            summaryStr = sb.toString();
        }
        context.put("adventureSummary", summaryStr);
        context.put("adventureSlug", game.getAdventureSlug());

        return ResponseEntity.ok(context);
    }

    /**
     * Guest Session 0 chat endpoint.
     * Allows guests to chat with the DM to adapt their character to the host's adventure.
     * POST /api/multiplayer/game/{gameId}/session0/chat
     */
    @PostMapping("/game/{gameId}/session0/chat")
    public ResponseEntity<?> guestSession0Chat(
            @PathVariable Long gameId,
            @RequestBody GuestSession0ChatRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        // Get the game
        Optional<Campaign> gameOpt = multiplayerService.getGameDetails(gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        Campaign game = gameOpt.get();

        // Verify user is a participant
        Optional<MultiplayerParticipant> participantOpt = multiplayerService.getParticipant(gameId, user.getId());
        if (participantOpt.isEmpty()) {
            return ResponseEntity.status(403).body(Map.of("error", "Not a participant in this game"));
        }
        MultiplayerParticipant participant = participantOpt.get();

        // Get the guest's character
        PlayerCard playerCard = participant.getPlayerCard();
        if (playerCard == null) {
            log.warn("[Multiplayer] Session0 chat: participant {} has no playerCard", participant.getId());
            return ResponseEntity.badRequest().body(Map.of("error", "No character selected"));
        }

        log.info("[Multiplayer] Session0 chat: game={}, user={}, character='{}' (id={})", 
                gameId, user.getUsername(), playerCard.getName(), playerCard.getId());

        try {
            // Build light player card JSON (safe serialization to avoid Hibernate proxy issues)
            String playerCardJson = safeSerializePlayerCard(playerCard);
            log.debug("[Multiplayer] Session0: serialized playerCard length={}", playerCardJson.length());
            JsonNode lightNode = lightPlayerCardService.buildLightNode(playerCardJson);
            String lightPlayerCardJson = lightPlayerCardService.toMinified(lightNode);

            // Get host context
            String hostSynopsis = game.getSynopsis() != null ? game.getSynopsis() : "";
            String hostPreferences = game.getPreferences() != null ? game.getPreferences() : "";
            String hostSummary = "";
            if (game.getAdventureSummary() != null) {
                try {
                    hostSummary = objectMapper.writeValueAsString(game.getAdventureSummary());
                } catch (Exception e) {
                    log.warn("[Multiplayer] Failed to serialize adventure summary", e);
                }
            }

            // Convert request messages to ChatMessage list
            List<ChatMessage> messages = new ArrayList<>();
            if (request.messages != null) {
                for (var msg : request.messages) {
                    messages.add(new ChatMessage(msg.role(), msg.content()));
                }
            }

            // Create a unique session ID for this guest's Session 0
            String sessionId = "mp-s0-" + gameId + "-" + user.getId();

            log.debug("[Multiplayer] Session0: calling AI with sessionId={}, messageCount={}", sessionId, messages.size());

            // Call the multiplayer Session 0 AI
            String aiResponseJson = aiService.callMultiplayerSession0AI(
                    sessionId, messages, hostSynopsis, hostPreferences, hostSummary, lightPlayerCardJson
            );

            log.debug("[Multiplayer] Session0: AI response length={}", aiResponseJson != null ? aiResponseJson.length() : "null");

            // Parse response
            String narrativeFixed = attemptJsonFix(aiResponseJson);
            JsonNode responseNode = objectMapper.readTree(narrativeFixed);
            String message = responseNode.path("message").asText("");
            String editRequest = responseNode.has("editRequest") && !responseNode.get("editRequest").isNull()
                    ? responseNode.get("editRequest").asText("")
                    : "";

            // Build response
            Map<String, Object> response = new HashMap<>();
            response.put("message", message);
            response.put("editRequest", editRequest);
            response.put("hasEditRequest", editRequest != null && !editRequest.isBlank() && !"none".equalsIgnoreCase(editRequest.trim()));

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("[Multiplayer] Guest Session 0 chat error for game {} user {}: {}", gameId, user.getId(), e.getMessage(), e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to process chat: " + e.getMessage()));
        }
    }

    /**
     * Apply edit request to guest's character during Session 0.
     * POST /api/multiplayer/game/{gameId}/session0/apply-edit
     */
    @PostMapping("/game/{gameId}/session0/apply-edit")
    public ResponseEntity<?> applyGuestSession0Edit(
            @PathVariable Long gameId,
            @RequestBody ApplyEditRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        // Verify user is a participant
        Optional<MultiplayerParticipant> participantOpt = multiplayerService.getParticipant(gameId, user.getId());
        if (participantOpt.isEmpty()) {
            return ResponseEntity.status(403).body(Map.of("error", "Not a participant in this game"));
        }
        MultiplayerParticipant participant = participantOpt.get();

        // Get the guest's character
        PlayerCard playerCard = participant.getPlayerCard();
        if (playerCard == null) {
            log.warn("[Multiplayer] Session0 apply-edit: participant {} has no playerCard", participant.getId());
            return ResponseEntity.badRequest().body(Map.of("error", "No character selected"));
        }

        log.info("[Multiplayer] Session0 apply-edit: game={}, user={}, character='{}'", 
                gameId, user.getUsername(), playerCard.getName());

        try {
            // Build light player card for editor context (safe serialization)
            String playerCardJson = safeSerializePlayerCard(playerCard);
            JsonNode lightNode = lightPlayerCardService.buildLightNode(playerCardJson);
            String lightPlayerCardJson = lightPlayerCardService.toMinified(lightNode);

            // Create a unique session ID
            String sessionId = "mp-s0-" + gameId + "-" + user.getId();

            // Call the editor AI
            String editorResponseJson = aiService.callCharacterEditorAI(
                    sessionId, lightPlayerCardJson, request.editRequest, "Multiplayer Session 0 character adaptation"
            );

            // Parse editor response
            String editorFixed = attemptJsonFix(editorResponseJson);
            JsonNode editorResult = objectMapper.readTree(editorFixed);

            // Build response
            Map<String, Object> response = new HashMap<>();
            if (editorResult.has("playerCard")) {
                response.put("playerCard", editorResult.get("playerCard"));
            }
            if (editorResult.has("playerCardDelta")) {
                response.put("playerCardDelta", editorResult.get("playerCardDelta"));
            }
            response.put("success", true);

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("[Multiplayer] Guest Session 0 apply edit error for game {} user {}: {}", gameId, user.getId(), e.getMessage(), e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to apply edit: " + e.getMessage()));
        }
    }

    /**
     * Safely serialize a PlayerCard to JSON, avoiding Hibernate proxy serialization issues.
     * PlayerCard has lazy ManyToOne (user, campaign) and OneToMany (loot, customItems, spellSlots)
     * relationships that cause infinite recursion or LazyInitializationException with direct Jackson serialization.
     */
    private String safeSerializePlayerCard(PlayerCard card) {
        if (card == null) return "{}";
        try {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("id", card.getId());
            node.put("name", card.getName());
            node.put("race", card.getRace());
            node.put("class", card.getPlayerClass());
            node.put("background", card.getBackground());
            node.put("level", card.getLevel());
            node.put("exp", card.getExp());
            node.put("currency", card.getCurrency());
            node.put("tempHP", card.getTempHP());

            if (card.getHp() != null) {
                node.set("hp", objectMapper.valueToTree(card.getHp()));
            }
            if (card.getAbilities() != null) {
                node.set("abilities", objectMapper.valueToTree(card.getAbilities()));
            }
            if (card.getSkills() != null) {
                node.set("skills", objectMapper.valueToTree(card.getSkills()));
            }
            if (card.getSavingThrows() != null) {
                node.set("savingThrows", objectMapper.valueToTree(card.getSavingThrows()));
            }
            if (card.getDefensesManual() != null) {
                node.set("defensesManual", objectMapper.valueToTree(card.getDefensesManual()));
            }
            if (card.getSpells() != null) {
                node.set("spells", objectMapper.valueToTree(card.getSpells()));
            }

            // Safely initialize and serialize lazy collections
            try {
                if (card.getLoot() != null) {
                    card.getLoot().size();
                    node.set("loot", objectMapper.valueToTree(card.getLoot()));
                }
            } catch (Exception e) {
                log.debug("[Multiplayer] Could not serialize loot: {}", e.getMessage());
            }
            try {
                if (card.getCustomItems() != null) {
                    card.getCustomItems().size();
                    node.set("customItems", objectMapper.valueToTree(card.getCustomItems()));
                }
            } catch (Exception e) {
                log.debug("[Multiplayer] Could not serialize customItems: {}", e.getMessage());
            }
            try {
                if (card.getSpellSlots() != null) {
                    card.getSpellSlots().size();
                    node.set("spellSlots", objectMapper.valueToTree(card.getSpellSlots()));
                }
            } catch (Exception e) {
                log.debug("[Multiplayer] Could not serialize spellSlots: {}", e.getMessage());
            }

            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            log.error("[Multiplayer] safeSerializePlayerCard failed for card id={}: {}", card.getId(), e.getMessage(), e);
            return "{}";
        }
    }

    /**
     * Attempt to fix common JSON issues (markdown fences, etc).
     */
    private String attemptJsonFix(String json) {
        if (json == null) return "{}";
        String s = json.strip();
        if (s.startsWith("```json")) {
            s = s.substring(7);
        } else if (s.startsWith("```")) {
            s = s.substring(3);
        }
        if (s.endsWith("```")) {
            s = s.substring(0, s.length() - 3);
        }
        return s.strip();
    }

    // ==================== JOIN / LEAVE ====================

    /**
     * Join a multiplayer game.
     * POST /api/multiplayer/join
     */
    @PostMapping("/join")
    public ResponseEntity<?> joinGame(
            @RequestBody JoinGameRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(request.gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        // Get character
        Optional<PlayerCard> characterOpt = characterLibraryService.getMultiplayerCharacter(user, request.characterId);
        if (characterOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Character not found"));
        }

        try {
            MultiplayerParticipant participant = multiplayerService.joinGame(
                    gameOpt.get(),
                    user,
                    characterOpt.get(),
                    request.password
            );

            Campaign game = gameOpt.get();
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "participantId", participant.getId(),
                    "gameState", Map.of(
                            "gameId", game.getId(),
                            "synopsis", game.getSynopsis() != null ? game.getSynopsis() : "",
                            "preferences", game.getPreferences() != null ? game.getPreferences() : ""
                    )
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to join game", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to join game"));
        }
    }

    /**
     * Leave a multiplayer game.
     * POST /api/multiplayer/leave
     */
    @PostMapping("/leave")
    public ResponseEntity<?> leaveGame(
            @RequestBody GameIdRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(request.gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        try {
            multiplayerService.leaveGame(gameOpt.get(), user);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to leave game", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to leave game"));
        }
    }

    /**
     * Kick a player from a game (host only).
     * POST /api/multiplayer/kick
     */
    @PostMapping("/kick")
    public ResponseEntity<?> kickPlayer(
            @RequestBody KickPlayerRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(request.gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        try {
            multiplayerService.kickPlayer(gameOpt.get(), user, request.userId);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to kick player", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to kick player"));
        }
    }

    // ==================== CHARACTER PERSISTENCE ====================

    /**
     * Update the current user's multiplayer character in a game.
     * Used by the frontend auto-save for guests (who can't use the campaign save endpoint).
     * PATCH /api/multiplayer/game/{gameId}/my-character
     */
    @PatchMapping("/game/{gameId}/my-character")
    public ResponseEntity<?> updateMyCharacter(
            @PathVariable Long gameId,
            @RequestBody Map<String, String> payload,
            Authentication auth) {

        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        String playerCardJson = payload.get("playerCardJson");
        if (playerCardJson == null || playerCardJson.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "playerCardJson is required"));
        }

        Optional<MultiplayerParticipant> participantOpt = multiplayerService.getParticipant(gameId, user.getId());
        if (participantOpt.isEmpty()) {
            return ResponseEntity.status(403).body(Map.of("error", "Not a participant in this game"));
        }

        MultiplayerParticipant participant = participantOpt.get();
        PlayerCard playerCard = participant.getPlayerCard();
        if (playerCard == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "No character linked to participant"));
        }

        log.info("[Multiplayer] Updating character for user {} in game {}, pcId={}, jsonLen={}",
                user.getUsername(), gameId, playerCard.getId(), playerCardJson.length());

        Optional<PlayerCard> updated = characterLibraryService.updateMultiplayerCharacterFromJson(playerCard, playerCardJson);
        if (updated.isPresent()) {
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "playerCardId", updated.get().getId()
            ));
        } else {
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to update character"));
        }
    }

    // ==================== GAME STATE ====================

    /**
     * Get current game state (for reconnection sync).
     * GET /api/multiplayer/state/{gameId}
     */
    @GetMapping("/state/{gameId}")
    public ResponseEntity<?> getGameState(
            @PathVariable Long gameId,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        List<MultiplayerParticipant> participants = multiplayerService.getParticipants(gameId);
        
        // Check if user is in the game
        boolean isInGame = participants.stream()
                .anyMatch(p -> p.getUser().getId().equals(user.getId()) && p.getStatus() != ParticipantStatus.LEFT);
        
        if (!isInGame) {
            return ResponseEntity.status(403).body(Map.of("error", "Not in this game"));
        }

        List<Map<String, Object>> playerList = participants.stream()
                .filter(p -> p.getStatus() != ParticipantStatus.LEFT)
                .map(this::mapParticipantToResponse)
                .toList();

        // Find host connection status
        boolean hostConnected = participants.stream()
                .anyMatch(p -> Boolean.TRUE.equals(p.getIsHost()) && p.getStatus() == ParticipantStatus.CONNECTED);

        return ResponseEntity.ok(Map.of(
                "players", playerList,
                "hostConnected", hostConnected
        ));
    }

    /**
     * Set ready status.
     * POST /api/multiplayer/ready
     */
    @PostMapping("/ready")
    public ResponseEntity<?> setReady(
            @RequestBody ReadyRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(request.gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        try {
            boolean allReady = multiplayerService.setReady(gameOpt.get(), user, request.ready);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "allReady", allReady
            ));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to set ready", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to set ready"));
        }
    }

    // ==================== MESSAGE QUEUE ====================

    /**
     * Queue a message for the current turn.
     * POST /api/multiplayer/message
     */
    @PostMapping("/message")
    public ResponseEntity<?> queueMessage(
            @RequestBody QueueMessageRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(request.gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        Campaign game = gameOpt.get();
        if (!Boolean.TRUE.equals(game.getIsMultiplayer())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game is not in multiplayer mode"));
        }

        try {
            MultiplayerService.DiceRoll diceRoll = null;
            if (request.diceRoll != null) {
                diceRoll = new MultiplayerService.DiceRoll(
                        request.diceRoll.type(),
                        request.diceRoll.result(),
                        request.diceRoll.description()
                );
            }

            MultiplayerService.QueuedMessage message = multiplayerService.queueMessage(
                    game, user, request.text, diceRoll
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", mapQueuedMessageToResponse(message)
            ));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to queue message", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to queue message"));
        }
    }

    /**
     * Edit a queued message.
     * PUT /api/multiplayer/message
     */
    @PutMapping("/message")
    public ResponseEntity<?> editMessage(
            @RequestBody EditMessageRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(request.gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        try {
            MultiplayerService.QueuedMessage message = multiplayerService.editQueuedMessage(
                    gameOpt.get(), user, request.messageId, request.text
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", mapQueuedMessageToResponse(message)
            ));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to edit message", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to edit message"));
        }
    }

    /**
     * Delete a queued message.
     * DELETE /api/multiplayer/message
     */
    @DeleteMapping("/message")
    public ResponseEntity<?> deleteMessage(
            @RequestBody DeleteMessageRequest request,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(request.gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        try {
            multiplayerService.deleteQueuedMessage(gameOpt.get(), user, request.messageId);
            return ResponseEntity.ok(Map.of("success", true, "messageId", request.messageId));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Multiplayer] Failed to delete message", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to delete message"));
        }
    }

    /**
     * Get all queued messages for a game.
     * GET /api/multiplayer/messages?gameId=X
     */
    @GetMapping("/messages")
    public ResponseEntity<?> getQueuedMessages(
            @RequestParam Long gameId,
            Authentication auth) {
        
        User user = getUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        Optional<Campaign> gameOpt = campaignRepository.findById(gameId);
        if (gameOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Game not found"));
        }

        // Verify user is in the game
        List<MultiplayerParticipant> participants = multiplayerService.getParticipants(gameId);
        boolean isInGame = participants.stream()
                .anyMatch(p -> p.getUser().getId().equals(user.getId()) && p.getStatus() != ParticipantStatus.LEFT);

        if (!isInGame) {
            return ResponseEntity.status(403).body(Map.of("error", "Not in this game"));
        }

        List<MultiplayerService.QueuedMessage> messages = multiplayerService.getAllQueuedMessages(gameId);
        List<Map<String, Object>> response = messages.stream()
                .map(this::mapQueuedMessageToResponse)
                .toList();

        return ResponseEntity.ok(Map.of("messages", response));
    }

    // ==================== HELPERS ====================

    private Map<String, Object> mapQueuedMessageToResponse(MultiplayerService.QueuedMessage msg) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", msg.id());
        map.put("odPlayerId", msg.odPlayerId());
        map.put("userId", msg.userId());
        map.put("playerName", msg.playerName());
        map.put("characterName", msg.characterName());
        map.put("text", msg.text());
        map.put("timestamp", msg.timestamp().toString());
        if (msg.diceRoll() != null) {
            map.put("diceRoll", Map.of(
                    "type", msg.diceRoll().type(),
                    "result", msg.diceRoll().result(),
                    "description", msg.diceRoll().description() != null ? msg.diceRoll().description() : ""
            ));
        }
        return map;
    }

    private User getUser(Authentication auth) {
        if (auth == null || auth.getPrincipal() == null) {
            return null;
        }
        try {
            // Get user ID from principal, then fetch fresh from DB to avoid lazy loading issues
            User principal = (User) auth.getPrincipal();
            return userRepository.findById(principal.getId()).orElse(null);
        } catch (ClassCastException e) {
            log.warn("[Multiplayer] Failed to cast principal to User: {}", auth.getPrincipal().getClass());
            return null;
        }
    }

    private Map<String, Object> mapGameToResponse(Campaign game) {
        Map<String, Object> map = new HashMap<>();
        map.put("gameId", game.getId());
        map.put("name", game.getMultiplayerName() != null ? game.getMultiplayerName() : game.getName());
        map.put("hostName", game.getUser().getUsername());
        map.put("adventureSlug", game.getAdventureSlug());
        map.put("maxPlayers", game.getMaxPlayers());
        map.put("hasPassword", game.getMultiplayerPasswordHash() != null);
        
        // Count current players
        List<MultiplayerParticipant> participants = multiplayerService.getParticipants(game.getId());
        long playerCount = participants.stream()
                .filter(p -> p.getStatus() != ParticipantStatus.LEFT)
                .count();
        map.put("playerCount", playerCount);
        
        return map;
    }

    private Map<String, Object> mapParticipantToResponse(MultiplayerParticipant p) {
        Map<String, Object> map = new HashMap<>();
        map.put("odPlayerId", p.getId());
        map.put("userId", p.getUser().getId());
        map.put("playerName", p.getDisplayName() != null ? p.getDisplayName() : p.getUser().getUsername());
        map.put("characterName", p.getPlayerCard() != null ? p.getPlayerCard().getName() : null);
        map.put("isHost", p.getIsHost());
        map.put("isReady", p.getIsReady());
        map.put("status", p.getStatus().name());
        return map;
    }

    // ==================== REQUEST CLASSES ====================

    public record OpenGameRequest(Long gameId, String multiplayerName, String password) {}
    public record GameIdRequest(Long gameId) {}
    public record JoinGameRequest(Long gameId, Long characterId, String password) {}
    public record KickPlayerRequest(Long gameId, Long userId) {}
    public record ReadyRequest(Long gameId, boolean ready) {}
    
    // Message queue requests
    public record QueueMessageRequest(Long gameId, String text, DiceRollRequest diceRoll) {}
    public record EditMessageRequest(Long gameId, String messageId, String text) {}
    public record DeleteMessageRequest(Long gameId, String messageId) {}
    public record DiceRollRequest(String type, int result, String description) {}

    // Guest Session 0 requests
    public record GuestSession0ChatRequest(List<ChatMessageDto> messages) {}
    public record ChatMessageDto(String role, String content) {}
    public record ApplyEditRequest(String editRequest, String currentPlayerCard) {}
}
