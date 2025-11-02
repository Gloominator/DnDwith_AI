package com.dndwithai.controller;

import com.dndwithai.model.User;
import com.dndwithai.service.logging.AppLogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/bug-report")
@RequiredArgsConstructor
@Slf4j
public class BugReportController {

    private final AppLogService appLogService;
    private final ObjectMapper objectMapper;

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody BugReportRequest req,
                                                      Authentication authentication) {
        try {
            log.info("[BugReport] Received POST /api/bug-report");
            if (req == null) {
                log.warn("[BugReport] Request body is null");
            } else {
                try {
                    String msg = req.getMessage();
                    int msgLen = msg == null ? 0 : msg.length();
                    int heroLen = req.getHero() == null ? 0 : req.getHero().toString().length();
                    int advLen = req.getAdventure() == null ? 0 : req.getAdventure().toString().length();
                    log.info("[BugReport] sessionId='{}' messageLen={} heroLen={} adventureLen={}",
                            req.getSessionId(), msgLen, heroLen, advLen);
                } catch (Exception e) {
                    log.warn("[BugReport] Failed to read request sizes: {}", e.toString());
                }
            }
            if (authentication == null || !(authentication.getPrincipal() instanceof User)) {
                log.warn("[BugReport] Authentication missing or invalid principal. Returning 401.");
                return ResponseEntity.status(401).body(Map.of("ok", false, "error", "not_logged_in"));
            }
            User user = (User) authentication.getPrincipal();
            log.info("[BugReport] Authenticated as username='{}'", user.getUsername());

            Map<String, Object> body = new HashMap<>();
            body.put("timestamp", ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            body.put("sessionId", req.getSessionId());
            body.put("message", req.getMessage() == null ? "" : req.getMessage());
            if (req.getClient() != null) body.put("client", req.getClient());
            if (req.getHero() != null) body.put("hero", req.getHero());
            if (req.getAdventure() != null) body.put("adventure", req.getAdventure());
            body.put("reportedBy", user.getUsername());

            String json = objectMapper.writeValueAsString(body);
            log.info("[BugReport] Built JSON payload length={} bytes", json == null ? 0 : json.length());
            appLogService.logBugReport(req.getSessionId(), user.getUsername(), json);
            log.info("[BugReport] Saved to storage and DB");
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (Exception e) {
            log.error("[BugReport] Failed to process bug report", e);
            return ResponseEntity.status(500).body(Map.of("ok", false));
        }
    }

    @Data
    public static class BugReportRequest {
        private String message;
        private String sessionId;
        private Map<String, Object> hero;
        private Map<String, Object> adventure;
        private Map<String, Object> client;
    }
}


