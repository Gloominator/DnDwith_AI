package com.dndwithai.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry that maps sessionId to active WebSocket connections.
 * Also supports multiplayer game broadcasts via gameId → sessionIds mapping.
 * Allows pushing messages to specific sessions or broadcast to all players in a game.
 */
@Component
@Slf4j
public class WebSocketSessionRegistry {

    // sessionId -> WebSocketSession (for personal messages)
    private final ConcurrentHashMap<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    // gameId -> Set<sessionId> (for game broadcasts)
    private final ConcurrentHashMap<String, Set<String>> gameParticipants = new ConcurrentHashMap<>();

    // sessionId -> gameId (reverse lookup for cleanup)
    private final ConcurrentHashMap<String, String> sessionToGame = new ConcurrentHashMap<>();

    /**
     * Register a WebSocket session for a given sessionId.
     * Replaces any existing session for that sessionId.
     */
    public void register(String sessionId, WebSocketSession wsSession) {
        if (sessionId == null || sessionId.isBlank() || wsSession == null) {
            return;
        }
        WebSocketSession previous = sessions.put(sessionId, wsSession);
        if (previous != null && previous.isOpen() && !previous.getId().equals(wsSession.getId())) {
            log.info("[WS Registry] Replaced session for sessionId={}, oldWsId={}, newWsId={}", 
                sessionId, previous.getId(), wsSession.getId());
            try {
                previous.close();
            } catch (IOException e) {
                log.debug("[WS Registry] Error closing previous session", e);
            }
        }
        log.info("[WS Registry] Registered sessionId={}, wsId={}", sessionId, wsSession.getId());
    }

    /**
     * Unregister a WebSocket session.
     */
    public void unregister(String sessionId, WebSocketSession wsSession) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        // Only remove if it's the same session (avoid race conditions)
        sessions.computeIfPresent(sessionId, (key, existing) -> {
            if (wsSession == null || existing.getId().equals(wsSession.getId())) {
                log.info("[WS Registry] Unregistered sessionId={}, wsId={}", sessionId, existing.getId());
                return null;
            }
            return existing;
        });
    }

    /**
     * Get the WebSocket session for a sessionId if connected.
     */
    public Optional<WebSocketSession> getSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        WebSocketSession ws = sessions.get(sessionId);
        if (ws != null && ws.isOpen()) {
            return Optional.of(ws);
        }
        // Clean up closed sessions
        if (ws != null) {
            sessions.remove(sessionId, ws);
        }
        return Optional.empty();
    }

    /**
     * Check if a session is connected.
     */
    public boolean isConnected(String sessionId) {
        return getSession(sessionId).isPresent();
    }

    /**
     * Send a text message to a specific sessionId.
     * Returns true if sent successfully, false otherwise.
     */
    public boolean sendMessage(String sessionId, String message) {
        Optional<WebSocketSession> wsOpt = getSession(sessionId);
        if (wsOpt.isEmpty()) {
            log.debug("[WS Registry] Cannot send message, no active session for sessionId={}", sessionId);
            return false;
        }
        WebSocketSession ws = wsOpt.get();
        try {
            synchronized (ws) {
                if (ws.isOpen()) {
                    ws.sendMessage(new TextMessage(message));
                    log.debug("[WS Registry] Sent message to sessionId={}, length={}", sessionId, message.length());
                    return true;
                }
            }
        } catch (IOException e) {
            log.warn("[WS Registry] Failed to send message to sessionId={}: {}", sessionId, e.getMessage());
            sessions.remove(sessionId, ws);
        }
        return false;
    }

    /**
     * Get count of active connections (for monitoring).
     */
    public int getActiveConnectionCount() {
        // Clean up and count
        int count = 0;
        for (Map.Entry<String, WebSocketSession> entry : sessions.entrySet()) {
            if (entry.getValue().isOpen()) {
                count++;
            } else {
                sessions.remove(entry.getKey(), entry.getValue());
            }
        }
        return count;
    }

    // ==================== MULTIPLAYER GAME REGISTRY ====================

    /**
     * Register a session as part of a multiplayer game.
     * Call this when a player joins a multiplayer game.
     *
     * @param gameId The multiplayer game ID (campaign ID as string)
     * @param sessionId The player's session ID
     */
    public void joinGame(String gameId, String sessionId) {
        if (gameId == null || gameId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return;
        }

        // Remove from any previous game
        String previousGame = sessionToGame.get(sessionId);
        if (previousGame != null && !previousGame.equals(gameId)) {
            leaveGame(previousGame, sessionId);
        }

        // Add to new game
        gameParticipants.computeIfAbsent(gameId, k -> ConcurrentHashMap.newKeySet()).add(sessionId);
        sessionToGame.put(sessionId, gameId);
        
        log.info("[WS Registry] Session {} joined game {}, total in game: {}", 
                sessionId, gameId, gameParticipants.get(gameId).size());
    }

    /**
     * Remove a session from a multiplayer game.
     * Call this when a player leaves a game or disconnects.
     *
     * @param gameId The multiplayer game ID
     * @param sessionId The player's session ID
     */
    public void leaveGame(String gameId, String sessionId) {
        if (gameId == null || gameId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return;
        }

        Set<String> participants = gameParticipants.get(gameId);
        if (participants != null) {
            participants.remove(sessionId);
            if (participants.isEmpty()) {
                gameParticipants.remove(gameId);
            }
            log.info("[WS Registry] Session {} left game {}", sessionId, gameId);
        }

        sessionToGame.remove(sessionId, gameId);
    }

    /**
     * Remove a session from its current game (if any).
     * Call this when a session disconnects.
     *
     * @param sessionId The player's session ID
     */
    public void leaveCurrentGame(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }

        String gameId = sessionToGame.remove(sessionId);
        if (gameId != null) {
            Set<String> participants = gameParticipants.get(gameId);
            if (participants != null) {
                participants.remove(sessionId);
                if (participants.isEmpty()) {
                    gameParticipants.remove(gameId);
                }
            }
            log.info("[WS Registry] Session {} left game {} on disconnect", sessionId, gameId);
        }
    }

    /**
     * Get all session IDs in a game.
     *
     * @param gameId The multiplayer game ID
     * @return Set of session IDs (may be empty, never null)
     */
    public Set<String> getGameParticipants(String gameId) {
        if (gameId == null || gameId.isBlank()) {
            return Collections.emptySet();
        }
        Set<String> participants = gameParticipants.get(gameId);
        return participants != null ? new HashSet<>(participants) : Collections.emptySet();
    }

    /**
     * Get the game ID for a session.
     *
     * @param sessionId The session ID
     * @return The game ID or null if not in a game
     */
    public String getGameForSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        return sessionToGame.get(sessionId);
    }

    /**
     * Broadcast a message to all players in a game.
     *
     * @param gameId The multiplayer game ID
     * @param message The message to send
     * @return Number of sessions message was sent to
     */
    public int broadcastToGame(String gameId, String message) {
        Set<String> participants = getGameParticipants(gameId);
        if (participants.isEmpty()) {
            log.debug("[WS Registry] No participants in game {} for broadcast", gameId);
            return 0;
        }

        int sent = 0;
        for (String sessionId : participants) {
            if (sendMessage(sessionId, message)) {
                sent++;
            }
        }
        
        log.debug("[WS Registry] Broadcast to game {}: sent to {}/{} participants", 
                gameId, sent, participants.size());
        return sent;
    }

    /**
     * Broadcast a message to all players in a game except one (e.g., the sender).
     *
     * @param gameId The multiplayer game ID
     * @param message The message to send
     * @param excludeSessionId Session ID to exclude
     * @return Number of sessions message was sent to
     */
    public int broadcastToGameExcept(String gameId, String message, String excludeSessionId) {
        Set<String> participants = getGameParticipants(gameId);
        if (participants.isEmpty()) {
            return 0;
        }

        int sent = 0;
        for (String sessionId : participants) {
            if (!sessionId.equals(excludeSessionId) && sendMessage(sessionId, message)) {
                sent++;
            }
        }
        return sent;
    }

    /**
     * Get count of players in a game.
     *
     * @param gameId The multiplayer game ID
     * @return Number of connected players
     */
    public int getGamePlayerCount(String gameId) {
        if (gameId == null || gameId.isBlank()) {
            return 0;
        }
        Set<String> participants = gameParticipants.get(gameId);
        return participants != null ? participants.size() : 0;
    }

    /**
     * Check if a session is in a game.
     *
     * @param sessionId The session ID
     * @return true if in a game
     */
    public boolean isInGame(String sessionId) {
        return sessionToGame.containsKey(sessionId);
    }
}

