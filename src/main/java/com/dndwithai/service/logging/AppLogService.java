package com.dndwithai.service.logging;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.LogFile;
import com.dndwithai.repository.LogFileRepository;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.TokenUsageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Service
@Slf4j
@RequiredArgsConstructor
public class AppLogService {

    private final LogStorage logStorage;
    private final LogFileRepository logFileRepository;
    private final CampaignService campaignService;
    private final ObjectMapper objectMapper;

    private String resolveUsername(String sessionId) {
        try {
            if (sessionId == null || sessionId.isBlank()) return null;
            Optional<Campaign> c = campaignService.getCampaignBySessionId(sessionId);
            return c.map(cp -> cp.getUser().getUsername()).orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private String currentDateFolder() {
        return java.time.LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
    }

    private String timestamp() {
        return ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
    }

    public void logAgentPrompts(String sessionId,
                                TokenUsageService.Agent agent,
                                TokenUsageService.CacheMode cacheMode,
                                String systemPrompt,
                                String userPrompt,
                                String cachedContentName) {
        try {
            String username = resolveUsername(sessionId);
            String safeAgent = agent == null ? "UNKNOWN" : agent.name().toLowerCase();
            String fileName = String.format("agent_prompts_%s_%s_%s.json", safeAgent, sessionId, timestamp());

            Map<String, Object> body = new HashMap<>();
            body.put("sessionId", sessionId);
            body.put("agent", agent == null ? "UNKNOWN" : agent.name());
            body.put("cacheMode", cacheMode == null ? null : cacheMode.name());
            if (cachedContentName != null) body.put("cachedContentName", cachedContentName);
            body.put("systemPromptLength", systemPrompt == null ? 0 : systemPrompt.length());
            body.put("userPromptLength", userPrompt == null ? 0 : userPrompt.length());
            body.put("timestamp", timestamp());
            body.put("systemPrompt", systemPrompt == null ? "" : systemPrompt);
            body.put("userPrompt", userPrompt == null ? "" : userPrompt);

            String content = objectMapper.writeValueAsString(body);
            String path = logStorage.write(username, currentDateFolder(), fileName, content);

            LogFile lf = new LogFile();
            lf.setUsername(username == null ? "_unknown_user" : username);
            lf.setSessionId(sessionId);
            lf.setCategory(LogFile.LogCategory.AGENT_PROMPTS);
            lf.setAgent(agent);
            lf.setCacheMode(cacheMode);
            lf.setPathOrKey(path);
            lf.setSizeBytes((long) content.length());
            logFileRepository.save(lf);
        } catch (Exception e) {
            log.warn("Failed to log agent prompts: {}", e.toString());
        }
    }

    public void logSanitizedResponse(String sessionId, String kind, String json) {
        logSanitizedResponse(sessionId, null, kind, json);
    }

    public void logSanitizedResponse(String sessionId, String username, String kind, String json) {
        try {
            String resolvedUsername = (username != null && !username.isBlank()) ? username : resolveUsername(sessionId);
            String safeKind = (kind == null || kind.isBlank()) ? "general" : kind.toLowerCase();
            String fileName = String.format("sanitized_response_%s_%s_%s.json", safeKind, sessionId, timestamp());
            String content = json == null ? "" : json;
            String path = logStorage.write(resolvedUsername, currentDateFolder(), fileName, content);

            LogFile lf = new LogFile();
            lf.setUsername(resolvedUsername == null ? "_unknown_user" : resolvedUsername);
            lf.setSessionId(sessionId);
            lf.setCategory(LogFile.LogCategory.SANITIZED_RESPONSE);
            lf.setPathOrKey(path);
            lf.setSizeBytes((long) content.length());
            Map<String, Object> extra = new HashMap<>();
            extra.put("kind", safeKind);
            lf.setExtra(extra);
            logFileRepository.save(lf);
        } catch (Exception e) {
            log.warn("Failed to log sanitized response: {}", e.toString());
        }
    }

    public void logGeminiRequest(String sessionId, String reasonTag, String requestBody) {
        try {
            String username = resolveUsername(sessionId);
            String fileName = String.format("gemini_request_%s_%s.json", reasonTag, timestamp());
            String content = requestBody == null ? "" : requestBody;
            String path = logStorage.write(username, currentDateFolder(), fileName, content);

            LogFile lf = new LogFile();
            lf.setUsername(username == null ? "_unknown_user" : username);
            lf.setSessionId(sessionId);
            lf.setCategory(LogFile.LogCategory.GEMINI_REQUEST);
            lf.setPathOrKey(path);
            lf.setSizeBytes((long) content.length());
            Map<String, Object> extra = new HashMap<>();
            extra.put("reasonTag", reasonTag);
            lf.setExtra(extra);
            logFileRepository.save(lf);
        } catch (Exception e) {
            log.warn("Failed to log Gemini request: {}", e.toString());
        }
    }

    public void logGeminiResponse(String sessionId, String reasonTag, String responseBody) {
        try {
            String username = resolveUsername(sessionId);
            String fileName = String.format("gemini_response_%s_%s.json", reasonTag, timestamp());
            String content = responseBody == null ? "" : responseBody;
            String path = logStorage.write(username, currentDateFolder(), fileName, content);

            LogFile lf = new LogFile();
            lf.setUsername(username == null ? "_unknown_user" : username);
            lf.setSessionId(sessionId);
            lf.setCategory(LogFile.LogCategory.GEMINI_RESPONSE);
            lf.setPathOrKey(path);
            lf.setSizeBytes((long) content.length());
            Map<String, Object> extra = new HashMap<>();
            extra.put("reasonTag", reasonTag);
            lf.setExtra(extra);
            logFileRepository.save(lf);
        } catch (Exception e) {
            log.warn("Failed to log Gemini response: {}", e.toString());
        }
    }

    public void logClientDebug(String sessionId, String authUsername, String tag, Map<String, Object> payload, String message) {
        try {
            String username = (authUsername == null || authUsername.isBlank()) ? resolveUsername(sessionId) : authUsername;
            Map<String, Object> content = new HashMap<>();
            content.put("tag", tag);
            content.put("sessionId", sessionId);
            content.put("message", message);
            content.put("payload", payload);
            String serialized = objectMapper.writeValueAsString(content);
            String safeTag = (tag == null || tag.isBlank()) ? "client_debug" : tag.replaceAll("[^a-zA-Z0-9_-]", "_");
            String fileName = String.format("client_debug_%s_%s.json", safeTag, timestamp());
            String path = logStorage.write(username, currentDateFolder(), fileName, serialized);

            LogFile lf = new LogFile();
            lf.setUsername(username == null ? "_unknown_user" : username);
            lf.setSessionId(sessionId);
            lf.setCategory(LogFile.LogCategory.CLIENT_DEBUG);
            lf.setPathOrKey(path);
            lf.setSizeBytes((long) serialized.length());
            Map<String, Object> extra = new HashMap<>();
            extra.put("tag", safeTag);
            lf.setExtra(extra);
            logFileRepository.save(lf);
        } catch (Exception e) {
            log.warn("[ClientDebugLog] Failed to log client debug data: {}", e.toString());
        }
    }

    @Transactional
    public void logBugReport(String sessionId, String authUsername, String jsonBody) {
        try {
            // Always attribute bug reports to the authenticated user for discoverability in /logging
            String username = (authUsername == null || authUsername.isBlank()) ? resolveUsername(sessionId) : authUsername;
            log.info("[BugReport] logBugReport start: username='{}' sessionId='{}' bodyLen={}",
                    username, sessionId, jsonBody == null ? 0 : jsonBody.length());
            String fileName = String.format("BUGREPORT_%s.json", timestamp());
            String content = jsonBody == null ? "" : jsonBody;
            String path = logStorage.write(username, currentDateFolder(), fileName, content);

            LogFile lf = new LogFile();
            lf.setUsername(username == null ? "_unknown_user" : username);
            lf.setSessionId(sessionId);
            lf.setCategory(LogFile.LogCategory.BUG_REPORT);
            lf.setPathOrKey(path);
            lf.setSizeBytes((long) content.length());
            logFileRepository.save(lf);
            log.info("[BugReport] logBugReport saved path='{}' sizeBytes={} id will be assigned by JPA", path, content.length());
        } catch (Exception e) {
            log.error("[BugReport] Failed to log bug report", e);
        }
    }
}


