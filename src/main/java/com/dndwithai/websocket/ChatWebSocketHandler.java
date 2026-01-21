package com.dndwithai.websocket;

import com.dndwithai.security.JwtUtil;
import com.dndwithai.service.ChatJobService;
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
import java.util.Map;

/**
 * WebSocket handler for real-time chat job updates.
 * 
 * Connection URL: /ws/chat?sessionId=xxx&token=jwt
 * 
 * Server -> Client messages:
 * - { type: "editorResult", jobId, data: {...} }
 * - { type: "creatorResult", jobId, data: {...} }
 * - { type: "stageFailed", jobId, stage, error, canRetry }
 * - { type: "jobCancelled", jobId }
 * - { type: "connected", sessionId }
 * - { type: "error", message }
 * 
 * Client -> Server messages:
 * - { type: "retryStage", jobId, stage: "creator" }
 * - { type: "cancel", jobId }
 * - { type: "ping" }
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private final WebSocketSessionRegistry registry;
    private final JwtUtil jwtUtil;
    private final ChatJobService chatJobService;
    private final ObjectMapper objectMapper;

    private static final String ATTR_SESSION_ID = "sessionId";
    private static final String ATTR_USERNAME = "username";
    private static final String ATTR_GAME_ID = "gameId";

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
        String gameId = extractGameId(session);
        
        session.getAttributes().put(ATTR_SESSION_ID, sessionId);
        session.getAttributes().put(ATTR_USERNAME, username);
        if (gameId != null) {
            session.getAttributes().put(ATTR_GAME_ID, gameId);
        }

        registry.register(sessionId, session);
        
        // If joining a multiplayer game, register with game registry
        if (gameId != null) {
            registry.joinGame(gameId, sessionId);
            log.info("[WS] Connection established: sessionId={}, username={}, gameId={}, wsId={}", 
                    sessionId, username, gameId, session.getId());
        } else {
            log.info("[WS] Connection established: sessionId={}, username={}, wsId={}", 
                    sessionId, username, session.getId());
        }

        // Send confirmation
        sendConnected(session, sessionId, gameId);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        String sessionId = getSessionId(session);
        String gameId = getGameId(session);
        
        if (sessionId != null) {
            // Leave game if in one
            if (gameId != null) {
                registry.leaveGame(gameId, sessionId);
            } else {
                // Also check via registry in case gameId wasn't in session attrs
                registry.leaveCurrentGame(sessionId);
            }
            registry.unregister(sessionId, session);
        }
        log.info("[WS] Connection closed: sessionId={}, gameId={}, wsId={}, status={}", 
                sessionId, gameId, session.getId(), status);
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
}

