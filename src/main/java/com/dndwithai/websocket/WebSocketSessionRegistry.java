package com.dndwithai.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry that maps sessionId to active WebSocket connections.
 * Allows pushing messages to specific sessions from anywhere in the application.
 */
@Component
@Slf4j
public class WebSocketSessionRegistry {

    // sessionId -> WebSocketSession
    private final ConcurrentHashMap<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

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
}

