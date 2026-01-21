package com.dndwithai.websocket;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.model.multiplayer.ParticipantStatus;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.UserRepository;
import com.dndwithai.security.JwtUtil;
import com.dndwithai.service.ChatJobService;
import com.dndwithai.service.MultiplayerBroadcastService;
import com.dndwithai.service.MultiplayerService;
import com.dndwithai.service.MultiplayerTurnService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * WebSocket handler for real-time chat job updates and multiplayer game events.
 * 
 * Connection URL: /ws/chat?sessionId=xxx&token=jwt[&gameId=yyy]
 * 
 * Server -> Client messages (single-player):
 * - { type: "editorResult", jobId, data: {...} }
 * - { type: "creatorResult", jobId, data: {...} }
 * - { type: "stageFailed", jobId, stage, error, canRetry }
 * - { type: "jobCancelled", jobId }
 * - { type: "connected", sessionId, gameId? }
 * - { type: "error", message }
 * 
 * Server -> Client messages (multiplayer):
 * - { type: "playerReady", odPlayerId, playerName, isReady }
 * - { type: "allReady", gameId }
 * - { type: "messageQueued", message: {...} }
 * - { type: "messageEdited", message: {...} }
 * - { type: "messageDeleted", messageId }
 * - { type: "turnProcessing", gameId }
 * - { type: "turnComplete", gameId, response: {...} }
 * - { type: "gameStateSync", players: [...], queuedMessages: [...] }
 * - { type: "playerJoined", odPlayerId, playerName, characterName }
 * - { type: "playerLeft", odPlayerId, playerName }
 * 
 * Client -> Server messages:
 * - { type: "retryStage", jobId, stage: "creator" }
 * - { type: "cancel", jobId }
 * - { type: "ping" }
 * - { type: "queueMessage", text, diceRoll?: {type, result, description} }
 * - { type: "editMessage", messageId, text }
 * - { type: "deleteMessage", messageId }
 * - { type: "setReady", ready: boolean }
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private final WebSocketSessionRegistry registry;
    private final JwtUtil jwtUtil;
    private final ChatJobService chatJobService;
    private final ObjectMapper objectMapper;
    private final MultiplayerService multiplayerService;
    private final MultiplayerBroadcastService broadcastService;
    private final MultiplayerTurnService turnService;
    private final CampaignRepository campaignRepository;
    private final UserRepository userRepository;

    private static final String ATTR_SESSION_ID = "sessionId";
    private static final String ATTR_USERNAME = "username";
    private static final String ATTR_GAME_ID = "gameId";
    private static final String ATTR_USER_ID = "userId";

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String sessionId = extractSessionId(session);
        String token = extractToken(session);

        // Validate JWT
        if (token == null || !jwtUtil.validateToken(token)) {
            log.warn("[WS] Connection rejected: invalid or missing token, wsId={}", session.getId());
            sendError(session, "Authentication failed");
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }

        String tokenType = jwtUtil.getTokenType(token);
        if (!"access".equals(tokenType)) {
            log.warn("[WS] Connection rejected: not an access token, wsId={}", session.getId());
            sendError(session, "Invalid token type");
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }

        if (sessionId == null || sessionId.isBlank()) {
            log.warn("[WS] Connection rejected: missing sessionId, wsId={}", session.getId());
            sendError(session, "Missing sessionId");
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }

        String username = jwtUtil.getUsernameFromToken(token);
        Long userId = jwtUtil.getUserIdFromToken(token);
        String gameId = extractGameId(session);
        
        session.getAttributes().put(ATTR_SESSION_ID, sessionId);
        session.getAttributes().put(ATTR_USERNAME, username);
        if (userId != null) {
            session.getAttributes().put(ATTR_USER_ID, userId);
        }
        if (gameId != null) {
            session.getAttributes().put(ATTR_GAME_ID, gameId);
        }

        registry.register(sessionId, session);
        
        // If joining a multiplayer game, register with game registry and handle reconnect
        if (gameId != null && userId != null) {
            Long gameIdLong = Long.parseLong(gameId);
            registry.joinGame(gameId, sessionId, userId);
            log.info("[WS] Connection established: sessionId={}, username={}, userId={}, gameId={}, wsId={}", 
                    sessionId, username, userId, gameId, session.getId());
            
            // Check if this is a reconnect (player was DISCONNECTED)
            MultiplayerParticipant participant = multiplayerService.handlePlayerReconnect(gameIdLong, userId);
            if (participant != null) {
                // Broadcast reconnect to other players
                broadcastService.broadcastPlayerReconnected(
                        gameIdLong,
                        participant.getId(),
                        participant.getDisplayName() != null ? participant.getDisplayName() : username,
                        Boolean.TRUE.equals(participant.getIsHost())
                );
            }
            
            // Send game state sync to this player
            sendGameStateSyncOnConnect(sessionId, gameIdLong);
        } else if (gameId != null) {
            registry.joinGame(gameId, sessionId, userId);
            log.info("[WS] Connection established: sessionId={}, username={}, userId={}, gameId={}, wsId={}", 
                    sessionId, username, userId, gameId, session.getId());
            sendGameStateSyncOnConnect(sessionId, Long.parseLong(gameId));
        } else {
            log.info("[WS] Connection established: sessionId={}, username={}, userId={}, wsId={}", 
                    sessionId, username, userId, session.getId());
        }

        // Send confirmation
        sendConnected(session, sessionId, gameId);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        String sessionId = getSessionId(session);
        String gameId = getGameId(session);
        Long userId = getUserId(session);
        
        if (sessionId != null) {
            // Handle multiplayer disconnect
            if (gameId != null && userId != null) {
                Long gameIdLong = Long.parseLong(gameId);
                
                // Update participant status and save character
                MultiplayerParticipant participant = multiplayerService.handlePlayerDisconnect(gameIdLong, userId);
                
                if (participant != null) {
                    // Broadcast disconnect to other players
                    String playerName = participant.getDisplayName() != null 
                            ? participant.getDisplayName() 
                            : (String) session.getAttributes().get(ATTR_USERNAME);
                    broadcastService.broadcastPlayerDisconnected(
                            gameIdLong,
                            participant.getId(),
                            playerName,
                            Boolean.TRUE.equals(participant.getIsHost())
                    );
                }
                
                registry.leaveGame(gameId, sessionId);
            } else if (gameId != null) {
                registry.leaveGame(gameId, sessionId);
            } else {
                // Also check via registry in case gameId wasn't in session attrs
                registry.leaveCurrentGame(sessionId);
            }
            registry.unregister(sessionId, session);
        }
        log.info("[WS] Connection closed: sessionId={}, gameId={}, userId={}, wsId={}, status={}", 
                sessionId, gameId, userId, session.getId(), status);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        String sessionId = getSessionId(session);
        if (sessionId == null) {
            sendError(session, "Not authenticated");
            return;
        }

        String payload = message.getPayload();
        log.debug("[WS] Received message from sessionId={}: {}", sessionId, payload);

        try {
            JsonNode json = objectMapper.readTree(payload);
            String type = json.path("type").asText("");

            switch (type) {
                case "ping" -> sendPong(session);
                case "cancel" -> handleCancel(session, sessionId, json);
                case "retryStage" -> handleRetryStage(session, sessionId, json);
                // Multiplayer message types
                case "queueMessage" -> handleQueueMessage(session, json);
                case "editMessage" -> handleEditMessage(session, json);
                case "deleteMessage" -> handleDeleteMessage(session, json);
                case "setReady" -> handleSetReady(session, json);
                default -> {
                    log.debug("[WS] Unknown message type: {}", type);
                    sendError(session, "Unknown message type: " + type);
                }
            }
        } catch (Exception e) {
            log.warn("[WS] Failed to parse message from sessionId={}: {}", sessionId, e.getMessage());
            sendError(session, "Invalid message format");
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        String sessionId = getSessionId(session);
        log.warn("[WS] Transport error for sessionId={}, wsId={}: {}", sessionId, session.getId(), exception.getMessage());
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }

    // --- Message handlers ---

    private void handleCancel(WebSocketSession session, String sessionId, JsonNode json) {
        String jobId = json.path("jobId").asText(null);
        boolean cancelled = chatJobService.cancel(sessionId, jobId);
        log.info("[WS] Cancel request from sessionId={}, jobId={}, success={}", sessionId, jobId, cancelled);
        
        if (cancelled) {
            sendJobCancelled(session, jobId);
        }
    }

    private void handleRetryStage(WebSocketSession session, String sessionId, JsonNode json) {
        String jobId = json.path("jobId").asText(null);
        String stage = json.path("stage").asText(null);
        
        log.info("[WS] RetryStage request from sessionId={}, jobId={}, stage={}", sessionId, jobId, stage);
        
        if (!"creator".equals(stage)) {
            sendError(session, "Only 'creator' stage retry is supported");
            return;
        }

        // This will be implemented in ChatJobService
        boolean started = chatJobService.retryCreatorStage(sessionId, jobId);
        if (!started) {
            sendError(session, "Cannot retry: no saved editor state or job not found");
        }
    }

    // --- Helper methods ---

    private String extractSessionId(WebSocketSession session) {
        try {
            if (session.getUri() == null) return null;
            Map<String, String> params = UriComponentsBuilder.fromUri(session.getUri())
                .build()
                .getQueryParams()
                .toSingleValueMap();
            return params.get("sessionId");
        } catch (Exception e) {
            return null;
        }
    }

    private String extractToken(WebSocketSession session) {
        try {
            if (session.getUri() == null) return null;
            Map<String, String> params = UriComponentsBuilder.fromUri(session.getUri())
                .build()
                .getQueryParams()
                .toSingleValueMap();
            return params.get("token");
        } catch (Exception e) {
            return null;
        }
    }

    private String extractGameId(WebSocketSession session) {
        try {
            if (session.getUri() == null) return null;
            Map<String, String> params = UriComponentsBuilder.fromUri(session.getUri())
                .build()
                .getQueryParams()
                .toSingleValueMap();
            return params.get("gameId");
        } catch (Exception e) {
            return null;
        }
    }

    private String getSessionId(WebSocketSession session) {
        Object attr = session.getAttributes().get(ATTR_SESSION_ID);
        return attr instanceof String s ? s : null;
    }

    private String getGameId(WebSocketSession session) {
        Object attr = session.getAttributes().get(ATTR_GAME_ID);
        return attr instanceof String s ? s : null;
    }

    // --- Message sending helpers ---

    private void sendJson(WebSocketSession session, ObjectNode json) {
        try {
            if (session.isOpen()) {
                synchronized (session) {
                    session.sendMessage(new TextMessage(objectMapper.writeValueAsString(json)));
                }
            }
        } catch (IOException e) {
            log.warn("[WS] Failed to send message: {}", e.getMessage());
        }
    }

    private void sendConnected(WebSocketSession session, String sessionId, String gameId) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "connected");
        msg.put("sessionId", sessionId);
        if (gameId != null) {
            msg.put("gameId", gameId);
        }
        sendJson(session, msg);
    }

    private void sendPong(WebSocketSession session) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "pong");
        sendJson(session, msg);
    }

    private void sendError(WebSocketSession session, String message) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "error");
        msg.put("message", message);
        sendJson(session, msg);
    }

    private void sendJobCancelled(WebSocketSession session, String jobId) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "jobCancelled");
        msg.put("jobId", jobId);
        sendJson(session, msg);
    }

    // --- Multiplayer message handlers ---

    private void handleQueueMessage(WebSocketSession session, JsonNode json) {
        Long gameId = getGameIdLong(session);
        Long userId = getUserId(session);
        
        if (gameId == null || userId == null) {
            sendError(session, "Not in a multiplayer game");
            return;
        }

        String text = json.path("text").asText(null);
        JsonNode diceRollNode = json.path("diceRoll");
        
        try {
            Optional<Campaign> campaignOpt = campaignRepository.findById(gameId);
            Optional<User> userOpt = userRepository.findById(userId);
            
            if (campaignOpt.isEmpty() || userOpt.isEmpty()) {
                sendError(session, "Game or user not found");
                return;
            }

            MultiplayerService.DiceRoll diceRoll = null;
            if (!diceRollNode.isMissingNode() && !diceRollNode.isNull()) {
                diceRoll = new MultiplayerService.DiceRoll(
                        diceRollNode.path("type").asText(""),
                        diceRollNode.path("result").asInt(0),
                        diceRollNode.path("description").asText(null)
                );
            }

            MultiplayerService.QueuedMessage message = multiplayerService.queueMessage(
                    campaignOpt.get(), userOpt.get(), text, diceRoll
            );

            // Broadcast to all players
            broadcastService.broadcastMessageQueued(gameId, message);
            
            log.info("[WS] Message queued by userId={} in game={}", userId, gameId);
        } catch (Exception e) {
            log.error("[WS] Failed to queue message: {}", e.getMessage());
            sendError(session, e.getMessage());
        }
    }

    private void handleEditMessage(WebSocketSession session, JsonNode json) {
        Long gameId = getGameIdLong(session);
        Long userId = getUserId(session);
        
        if (gameId == null || userId == null) {
            sendError(session, "Not in a multiplayer game");
            return;
        }

        String messageId = json.path("messageId").asText(null);
        String text = json.path("text").asText(null);
        
        if (messageId == null || text == null) {
            sendError(session, "messageId and text are required");
            return;
        }

        try {
            Optional<Campaign> campaignOpt = campaignRepository.findById(gameId);
            Optional<User> userOpt = userRepository.findById(userId);
            
            if (campaignOpt.isEmpty() || userOpt.isEmpty()) {
                sendError(session, "Game or user not found");
                return;
            }

            MultiplayerService.QueuedMessage message = multiplayerService.editQueuedMessage(
                    campaignOpt.get(), userOpt.get(), messageId, text
            );

            // Broadcast to all players
            broadcastService.broadcastMessageEdited(gameId, message);
            
            log.info("[WS] Message {} edited by userId={} in game={}", messageId, userId, gameId);
        } catch (Exception e) {
            log.error("[WS] Failed to edit message: {}", e.getMessage());
            sendError(session, e.getMessage());
        }
    }

    private void handleDeleteMessage(WebSocketSession session, JsonNode json) {
        Long gameId = getGameIdLong(session);
        Long userId = getUserId(session);
        
        if (gameId == null || userId == null) {
            sendError(session, "Not in a multiplayer game");
            return;
        }

        String messageId = json.path("messageId").asText(null);
        
        if (messageId == null) {
            sendError(session, "messageId is required");
            return;
        }

        try {
            Optional<Campaign> campaignOpt = campaignRepository.findById(gameId);
            Optional<User> userOpt = userRepository.findById(userId);
            
            if (campaignOpt.isEmpty() || userOpt.isEmpty()) {
                sendError(session, "Game or user not found");
                return;
            }

            multiplayerService.deleteQueuedMessage(campaignOpt.get(), userOpt.get(), messageId);

            // Broadcast to all players
            broadcastService.broadcastMessageDeleted(gameId, messageId);
            
            log.info("[WS] Message {} deleted by userId={} in game={}", messageId, userId, gameId);
        } catch (Exception e) {
            log.error("[WS] Failed to delete message: {}", e.getMessage());
            sendError(session, e.getMessage());
        }
    }

    private void handleSetReady(WebSocketSession session, JsonNode json) {
        Long gameId = getGameIdLong(session);
        Long userId = getUserId(session);
        
        if (gameId == null || userId == null) {
            sendError(session, "Not in a multiplayer game");
            return;
        }

        boolean ready = json.path("ready").asBoolean(false);

        try {
            Optional<Campaign> campaignOpt = campaignRepository.findById(gameId);
            Optional<User> userOpt = userRepository.findById(userId);
            
            if (campaignOpt.isEmpty() || userOpt.isEmpty()) {
                sendError(session, "Game or user not found");
                return;
            }

            Campaign campaign = campaignOpt.get();
            User user = userOpt.get();

            // Get participant info for broadcast
            List<MultiplayerParticipant> participants = multiplayerService.getParticipants(gameId);
            MultiplayerParticipant participant = participants.stream()
                    .filter(p -> p.getUser().getId().equals(userId))
                    .findFirst()
                    .orElse(null);

            if (participant == null) {
                sendError(session, "Not a participant in this game");
                return;
            }

            boolean allReady = multiplayerService.setReady(campaign, user, ready);

            // Broadcast player ready status
            broadcastService.broadcastPlayerReady(
                    gameId, 
                    participant.getId(), 
                    participant.getDisplayName() != null ? participant.getDisplayName() : user.getUsername(),
                    ready
            );

            // If all ready and this is the host, process the turn
            if (allReady && ready && Boolean.TRUE.equals(participant.getIsHost())) {
                log.info("[WS] All ready and host triggered - processing turn for game {}", gameId);
                broadcastService.broadcastAllReady(gameId);
                
                // Process the turn (this will broadcast turnProcessing and turnComplete)
                turnService.processTurn(campaign, participant);
            } else if (allReady && ready) {
                // All ready but not host - just broadcast allReady, host will trigger
                broadcastService.broadcastAllReady(gameId);
            }
            
            log.info("[WS] User {} set ready={} in game {}, allReady={}, isHost={}", 
                    userId, ready, gameId, allReady, participant.getIsHost());
        } catch (Exception e) {
            log.error("[WS] Failed to set ready: {}", e.getMessage());
            sendError(session, e.getMessage());
        }
    }

    /**
     * Send game state sync to a player when they connect with a gameId.
     */
    private void sendGameStateSyncOnConnect(String sessionId, Long gameId) {
        try {
            List<MultiplayerParticipant> participants = multiplayerService.getParticipants(gameId);
            List<Map<String, Object>> playerMaps = participants.stream()
                    .filter(p -> p.getStatus() != ParticipantStatus.LEFT)
                    .map(this::participantToMap)
                    .toList();

            List<MultiplayerService.QueuedMessage> messages = multiplayerService.getAllQueuedMessages(gameId);
            
            boolean hostConnected = participants.stream()
                    .anyMatch(p -> Boolean.TRUE.equals(p.getIsHost()) && p.getStatus() == ParticipantStatus.CONNECTED);

            broadcastService.sendGameStateSyncToSession(sessionId, gameId, playerMaps, messages, hostConnected);
        } catch (Exception e) {
            log.error("[WS] Failed to send game state sync on connect: {}", e.getMessage());
        }
    }

    private Map<String, Object> participantToMap(MultiplayerParticipant p) {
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

    private Long getGameIdLong(WebSocketSession session) {
        String gameId = getGameId(session);
        if (gameId == null) return null;
        try {
            return Long.parseLong(gameId);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Long getUserId(WebSocketSession session) {
        Object attr = session.getAttributes().get(ATTR_USER_ID);
        return attr instanceof Long l ? l : null;
    }
}

