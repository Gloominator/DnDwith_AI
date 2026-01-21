package com.dndwithai.service;

import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.websocket.WebSocketSessionRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Service for broadcasting multiplayer game events via WebSocket.
 * All multiplayer-related broadcasts should go through this service.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MultiplayerBroadcastService {

    private final WebSocketSessionRegistry wsRegistry;
    private final ObjectMapper objectMapper;

    /**
     * Broadcast when a player changes their ready status.
     */
    public void broadcastPlayerReady(Long gameId, Long odPlayerId, String playerName, boolean isReady) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "playerReady");
        msg.put("odPlayerId", odPlayerId);
        msg.put("playerName", playerName);
        msg.put("isReady", isReady);
        
        broadcast(gameId, msg);
        log.debug("[Broadcast] playerReady: {} is {} in game {}", playerName, isReady ? "ready" : "not ready", gameId);
    }

    /**
     * Broadcast when all players are ready (triggers turn for host).
     */
    public void broadcastAllReady(Long gameId) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "allReady");
        msg.put("gameId", gameId);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] allReady for game {}", gameId);
    }

    /**
     * Broadcast when a message is queued.
     */
    public void broadcastMessageQueued(Long gameId, MultiplayerService.QueuedMessage message) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "messageQueued");
        msg.set("message", messageToJson(message));
        
        broadcast(gameId, msg);
        log.debug("[Broadcast] messageQueued from {} in game {}", message.playerName(), gameId);
    }

    /**
     * Broadcast when a message is edited.
     */
    public void broadcastMessageEdited(Long gameId, MultiplayerService.QueuedMessage message) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "messageEdited");
        msg.set("message", messageToJson(message));
        
        broadcast(gameId, msg);
        log.debug("[Broadcast] messageEdited {} in game {}", message.id(), gameId);
    }

    /**
     * Broadcast when a message is deleted.
     */
    public void broadcastMessageDeleted(Long gameId, String messageId) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "messageDeleted");
        msg.put("messageId", messageId);
        
        broadcast(gameId, msg);
        log.debug("[Broadcast] messageDeleted {} in game {}", messageId, gameId);
    }

    /**
     * Broadcast when turn processing starts.
     */
    public void broadcastTurnProcessing(Long gameId) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "turnProcessing");
        msg.put("gameId", gameId);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] turnProcessing for game {}", gameId);
    }

    /**
     * Broadcast when turn processing completes.
     */
    public void broadcastTurnComplete(Long gameId, String responseMessage, List<MultiplayerService.QueuedMessage> processedMessages) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "turnComplete");
        msg.put("gameId", gameId);
        
        ObjectNode response = objectMapper.createObjectNode();
        response.put("message", responseMessage);
        msg.set("response", response);
        
        // Include processed messages for reference
        ArrayNode messagesArray = objectMapper.createArrayNode();
        for (MultiplayerService.QueuedMessage m : processedMessages) {
            messagesArray.add(messageToJson(m));
        }
        msg.set("processedMessages", messagesArray);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] turnComplete for game {} with {} messages", gameId, processedMessages.size());
    }

    /**
     * Broadcast full game state sync (for reconnection or initial join).
     */
    public void broadcastGameStateSync(Long gameId, List<Map<String, Object>> players, List<MultiplayerService.QueuedMessage> queuedMessages, boolean hostConnected) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "gameStateSync");
        msg.put("gameId", gameId);
        msg.put("hostConnected", hostConnected);
        
        // Players array
        ArrayNode playersArray = objectMapper.createArrayNode();
        for (Map<String, Object> player : players) {
            ObjectNode playerNode = objectMapper.createObjectNode();
            playerNode.put("odPlayerId", ((Number) player.get("odPlayerId")).longValue());
            playerNode.put("userId", ((Number) player.get("userId")).longValue());
            playerNode.put("playerName", (String) player.get("playerName"));
            playerNode.put("characterName", (String) player.get("characterName"));
            playerNode.put("isHost", (Boolean) player.get("isHost"));
            playerNode.put("isReady", (Boolean) player.get("isReady"));
            playerNode.put("status", (String) player.get("status"));
            playersArray.add(playerNode);
        }
        msg.set("players", playersArray);
        
        // Queued messages array
        ArrayNode messagesArray = objectMapper.createArrayNode();
        for (MultiplayerService.QueuedMessage m : queuedMessages) {
            messagesArray.add(messageToJson(m));
        }
        msg.set("queuedMessages", messagesArray);
        
        broadcast(gameId, msg);
        log.debug("[Broadcast] gameStateSync for game {} with {} players, {} messages", 
                gameId, players.size(), queuedMessages.size());
    }

    /**
     * Send game state sync to a specific session (for single player on connect).
     */
    public void sendGameStateSyncToSession(String sessionId, Long gameId, List<Map<String, Object>> players, 
            List<MultiplayerService.QueuedMessage> queuedMessages, boolean hostConnected) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "gameStateSync");
        msg.put("gameId", gameId);
        msg.put("hostConnected", hostConnected);
        
        ArrayNode playersArray = objectMapper.createArrayNode();
        for (Map<String, Object> player : players) {
            ObjectNode playerNode = objectMapper.createObjectNode();
            playerNode.put("odPlayerId", ((Number) player.get("odPlayerId")).longValue());
            playerNode.put("userId", ((Number) player.get("userId")).longValue());
            playerNode.put("playerName", (String) player.get("playerName"));
            playerNode.put("characterName", (String) player.get("characterName"));
            playerNode.put("isHost", (Boolean) player.get("isHost"));
            playerNode.put("isReady", (Boolean) player.get("isReady"));
            playerNode.put("status", (String) player.get("status"));
            playersArray.add(playerNode);
        }
        msg.set("players", playersArray);
        
        ArrayNode messagesArray = objectMapper.createArrayNode();
        for (MultiplayerService.QueuedMessage m : queuedMessages) {
            messagesArray.add(messageToJson(m));
        }
        msg.set("queuedMessages", messagesArray);
        
        try {
            wsRegistry.sendMessage(sessionId, objectMapper.writeValueAsString(msg));
            log.debug("[Broadcast] Sent gameStateSync to session {}", sessionId);
        } catch (Exception e) {
            log.warn("[Broadcast] Failed to send gameStateSync to session {}: {}", sessionId, e.getMessage());
        }
    }

    /**
     * Broadcast when a player joins the game.
     */
    public void broadcastPlayerJoined(Long gameId, Long odPlayerId, String playerName, String characterName) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "playerJoined");
        msg.put("odPlayerId", odPlayerId);
        msg.put("playerName", playerName);
        msg.put("characterName", characterName);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] playerJoined: {} ({}) in game {}", playerName, characterName, gameId);
    }

    /**
     * Broadcast when a player leaves the game.
     */
    public void broadcastPlayerLeft(Long gameId, Long odPlayerId, String playerName) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "playerLeft");
        msg.put("odPlayerId", odPlayerId);
        msg.put("playerName", playerName);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] playerLeft: {} from game {}", playerName, gameId);
    }

    /**
     * Broadcast when a player disconnects (WebSocket closed unexpectedly).
     */
    public void broadcastPlayerDisconnected(Long gameId, Long odPlayerId, String playerName, boolean isHost) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", isHost ? "hostDisconnected" : "playerDisconnected");
        msg.put("odPlayerId", odPlayerId);
        msg.put("playerName", playerName);
        msg.put("gameId", gameId);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] {} disconnected: {} from game {}", isHost ? "Host" : "Player", playerName, gameId);
    }

    /**
     * Broadcast when a player reconnects after disconnecting.
     */
    public void broadcastPlayerReconnected(Long gameId, Long odPlayerId, String playerName, boolean isHost) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", isHost ? "hostReconnected" : "playerReconnected");
        msg.put("odPlayerId", odPlayerId);
        msg.put("playerName", playerName);
        msg.put("gameId", gameId);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] {} reconnected: {} to game {}", isHost ? "Host" : "Player", playerName, gameId);
    }

    // ==================== INDIVIDUAL PLAYER MESSAGES ====================

    /**
     * Send editor result to a specific player in the game.
     * Used during multiplayer turn processing to push each player's editor results.
     */
    public void sendEditorResultToPlayer(Long gameId, Long userId, String jobId, String resultJson) {
        try {
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "editorResult");
            msg.put("jobId", jobId);
            msg.set("data", objectMapper.readTree(resultJson));
            
            boolean sent = wsRegistry.sendMessageToUserInGame(gameId.toString(), userId, objectMapper.writeValueAsString(msg));
            if (sent) {
                log.debug("[Broadcast] Sent editorResult to userId {} in game {}", userId, gameId);
            } else {
                log.warn("[Broadcast] Failed to send editorResult to userId {} in game {} - not connected", userId, gameId);
            }
        } catch (Exception e) {
            log.error("[Broadcast] Failed to send editorResult to userId {}: {}", userId, e.getMessage());
        }
    }

    /**
     * Send creator result to a specific player in the game.
     */
    public void sendCreatorResultToPlayer(Long gameId, Long userId, String jobId, String resultJson) {
        try {
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "creatorResult");
            msg.put("jobId", jobId);
            msg.set("data", objectMapper.readTree(resultJson));
            
            boolean sent = wsRegistry.sendMessageToUserInGame(gameId.toString(), userId, objectMapper.writeValueAsString(msg));
            if (sent) {
                log.debug("[Broadcast] Sent creatorResult to userId {} in game {}", userId, gameId);
            } else {
                log.warn("[Broadcast] Failed to send creatorResult to userId {} in game {} - not connected", userId, gameId);
            }
        } catch (Exception e) {
            log.error("[Broadcast] Failed to send creatorResult to userId {}: {}", userId, e.getMessage());
        }
    }

    /**
     * Send stage failure to a specific player in the game.
     */
    public void sendStageFailedToPlayer(Long gameId, Long userId, String jobId, String stage, String error, boolean canRetry) {
        try {
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "stageFailed");
            msg.put("jobId", jobId);
            msg.put("stage", stage);
            msg.put("error", error);
            msg.put("canRetry", canRetry);
            
            boolean sent = wsRegistry.sendMessageToUserInGame(gameId.toString(), userId, objectMapper.writeValueAsString(msg));
            if (sent) {
                log.debug("[Broadcast] Sent stageFailed to userId {} in game {}", userId, gameId);
            } else {
                log.warn("[Broadcast] Failed to send stageFailed to userId {} in game {} - not connected", userId, gameId);
            }
        } catch (Exception e) {
            log.error("[Broadcast] Failed to send stageFailed to userId {}: {}", userId, e.getMessage());
        }
    }

    /**
     * Broadcast that all editor chains are complete.
     * This is sent when all players' edit requests have been processed (successfully or failed).
     */
    public void broadcastAllEditorChainsComplete(Long gameId) {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("type", "allEditorChainsComplete");
        msg.put("gameId", gameId);
        
        broadcast(gameId, msg);
        log.info("[Broadcast] allEditorChainsComplete for game {}", gameId);
    }

    // ==================== HELPERS ====================

    private void broadcast(Long gameId, ObjectNode msg) {
        try {
            String json = objectMapper.writeValueAsString(msg);
            wsRegistry.broadcastToGame(gameId.toString(), json);
        } catch (Exception e) {
            log.error("[Broadcast] Failed to broadcast to game {}: {}", gameId, e.getMessage());
        }
    }

    private ObjectNode messageToJson(MultiplayerService.QueuedMessage msg) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("id", msg.id());
        node.put("odPlayerId", msg.odPlayerId());
        node.put("userId", msg.userId());
        node.put("playerName", msg.playerName());
        node.put("characterName", msg.characterName());
        node.put("text", msg.text());
        node.put("timestamp", msg.timestamp().toString());
        
        if (msg.diceRoll() != null) {
            ObjectNode rollNode = objectMapper.createObjectNode();
            rollNode.put("type", msg.diceRoll().type());
            rollNode.put("result", msg.diceRoll().result());
            rollNode.put("description", msg.diceRoll().description() != null ? msg.diceRoll().description() : "");
            node.set("diceRoll", rollNode);
        }
        
        return node;
    }
}
