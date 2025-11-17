package com.dndwithai.controller;

import com.dndwithai.service.logging.AppLogService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/client-log")
@RequiredArgsConstructor
@Slf4j
public class ClientLogController {

    private final AppLogService appLogService;

    @PostMapping
    public ResponseEntity<Map<String, Object>> log(@RequestBody ClientLogRequest request, Authentication authentication) {
        String sessionId = request.getSessionId();
        String tag = request.getTag();
        if (tag == null || tag.isBlank()) {
            tag = "client_debug";
        }
        try {
            appLogService.logClientDebug(sessionId, authentication != null ? authentication.getName() : null, tag, request.getPayload(), request.getMessage());
            return ResponseEntity.ok(Map.of("status", "logged"));
        } catch (Exception e) {
            log.warn("[ClientLog] Failed to persist client log: {}", e.toString());
            return ResponseEntity.internalServerError().body(Map.of("status", "error", "message", e.getMessage()));
        }
    }

    @Data
    public static class ClientLogRequest {
        private String sessionId;
        private String tag;
        private String message;
        private Map<String, Object> payload;
    }
}

