package com.dndwithai.service;

import com.dndwithai.config.GeminiConfig;
import com.dndwithai.model.ChatMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.time.Duration;
import java.time.Instant;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.format.DateTimeFormatter;

@Service
@Slf4j
@RequiredArgsConstructor
public class AIService {
    
    private final GeminiConfig geminiConfig;
    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final TokenUsageService tokenUsageService;
    // Small helper to reduce repeated API call debug logging
    private void logApiCallDebug(String tag, String requestBody, Integer systemPromptLength, Integer userPromptLength, String cachedContentName) {
        log.info("=== GEMINI API CALL DEBUG ({}) ===", tag);
        log.info("API URL: {}", geminiConfig.getUrl());
        log.info("Request body length: {}", requestBody == null ? 0 : requestBody.length());
        if (cachedContentName != null) {
            log.info("Using cachedContent: {}", cachedContentName);
        }
        if (systemPromptLength != null) {
            log.info("System prompt length: {} chars (cacheable)", systemPromptLength);
        }
        if (userPromptLength != null) {
            log.info("User prompt length: {} chars (dynamic)", userPromptLength);
        }
    }
    
    // Explicit cache tracking (global by composite fingerprint)
    
    // Global explicit cache keyed by hash of composite text (constants + preferences)
    private record CachedEntry(String cachedName, long expiresAtMillis, Long cooldownUntilMillis) {
        CachedEntry withCooldown(long cooldownUntilMillis) {
            return new CachedEntry(this.cachedName, this.expiresAtMillis, cooldownUntilMillis);
        }
    }
    private final Map<String, CachedEntry> globalCacheByHash = new ConcurrentHashMap<>();
    private static final long CACHE_TTL_SECONDS = 3 * 60 * 60; // 3h
    private static final long SAFETY_MARGIN_MILLIS = 10 * 60 * 1000; // 10m
    
    // Removed old Chat-only flow (merged into DM)
    
    public String callSummarizeAI(String sessionId, List<ChatMessage> messages) {
        log.info("Calling Gemini AI for summary with {} messages", messages.size());
        
        if (!isApiKeyConfigured()) {
            log.warn("Gemini API key not configured, returning error message");
            return getFallbackSummaryResponse();
        }
        
        try {
            String systemPrompt = buildSummarySystemPrompt();
            String userPrompt = buildSummaryUserPrompt(messages);
            return callGeminiAPIForSummary(sessionId, systemPrompt, userPrompt);
            
        } catch (Exception e) {
            log.error("Error calling Gemini API for summary", e);
            return getFallbackSummaryResponse();
        }
    }
    
    private boolean isApiKeyConfigured() {
        String apiKey = geminiConfig.getKey();
        boolean configured = apiKey != null && !apiKey.isEmpty() && !apiKey.equals("NOT_SET");
        log.debug("API key configured: {}", configured);
        return configured;
    }
    
    

    // Removed old Chat-only flow (merged into DM)

    // ===== New: Two-agent flow helpers =====
    public String callDmAI(String sessionId, List<ChatMessage> messages, String cachedPreferences, String summary) {
        try {
            String systemPrompt = buildNarrativeSystemPrompt(cachedPreferences);
            String userPrompt = buildNarrativeUserPrompt(messages, summary);

            // Log full prompt details for DM agent (implicit cache, no response schema)
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "IMPLICIT", systemPrompt, userPrompt, null);

            String requestBody = buildGeminiRequestBody(systemPrompt, userPrompt, 1.0);
            String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

            logApiCallDebug("DM", requestBody, systemPrompt.length(), userPrompt.length(), null);

            String responseBody = postJsonWithRetries(fullUrl, requestBody);
            String extractedContent = extractContentFromGeminiResponse(responseBody, sessionId, TokenUsageService.CacheMode.IMPLICIT);
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            // Record per-agent metrics
            recordAgentUsage(responseBody, sessionId, TokenUsageService.Agent.NARRATIVE, TokenUsageService.CacheMode.IMPLICIT);
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling DM AI", e);
            return "{\n  \"message\": \"⚠️ Connection error with the DM. Please try again later.\"\n}";
        }
    }
    public String callNarrativeAI(String sessionId, List<ChatMessage> messages, String cachedPreferences, String summary) {
        try {
            String systemPrompt = buildNarrativeSystemPrompt(cachedPreferences);
            String userPrompt = buildNarrativeUserPrompt(messages, summary);

            // Try EXPLICIT cache first (composite: DM guide + preferences)
            try {
                String cacheName = ensureGlobalCompositeCache(sessionId, systemPrompt);
                if (cacheName != null && !cacheName.isEmpty()) {
                    // Log full prompt details (including cached composite) for Narrative agent
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    return callGeminiAPIWithCacheAndSchema(sessionId, cacheName, userPrompt, 0.0, buildNarrativeResponseSchema(), TokenUsageService.Agent.NARRATIVE);
                }
                log.warn("Narrative explicit cache unavailable, falling back to implicit caching path");
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for narrative, falling back to implicit path", ex);
            }

            // Implicit path with systemInstruction
            // Log full prompt details for Narrative agent (implicit cache)
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "IMPLICIT", systemPrompt, userPrompt, null);
            String requestBody = buildGeminiRequestBodyWithSchema(systemPrompt, userPrompt, 1.0, buildNarrativeResponseSchema());
            String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

            logApiCallDebug("NARRATIVE", requestBody, systemPrompt.length(), userPrompt.length(), null);

            String responseBody = postJsonWithRetries(fullUrl, requestBody);
            String extractedContent = extractContentFromGeminiResponse(responseBody, sessionId, TokenUsageService.CacheMode.IMPLICIT);
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            // Record per-agent metrics
            recordAgentUsage(responseBody, sessionId, TokenUsageService.Agent.NARRATIVE, TokenUsageService.CacheMode.IMPLICIT);
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling narrative AI", e);
            // Minimal fallback JSON (no edit request)
            return "{\n  \"message\": \"⚠️ Connection error with the DM. Please try again later.\"\n}";
        }
    }

    public String callCharacterEditorAI(String sessionId, String currentPlayerCardJson, String editRequestText, String summary) {
        try {
            String systemPrompt = buildEditorSystemPrompt();
            String userPrompt = buildEditorUserPrompt(currentPlayerCardJson, editRequestText, summary);

            // Try EXPLICIT cache first (guidelines block, no response schema)
            try {
                String cacheName = ensureGlobalCompositeCache(sessionId, systemPrompt);
                if (cacheName != null && !cacheName.isEmpty()) {
                    // Log full prompt details (including cached composite) for Editor agent
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.EDITOR, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    return callGeminiAPIWithCacheEditor(sessionId, cacheName, userPrompt);
                }
                log.warn("Editor explicit cache unavailable, falling back to implicit caching path");
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for editor, falling back to implicit path", ex);
            }

            // Implicit path with systemInstruction (no response schema)
            // Log full prompt details for Editor agent (implicit cache)
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.EDITOR, "IMPLICIT", systemPrompt, userPrompt, null);
            String requestBody = buildGeminiRequestBodyEditor(systemPrompt, userPrompt, 0.5);
            String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

            logApiCallDebug("EDITOR", requestBody, systemPrompt.length(), userPrompt.length(), null);

            String responseBody = postJsonWithRetries(fullUrl, requestBody);
            String extractedContent = extractContentFromGeminiResponse(responseBody, sessionId, TokenUsageService.CacheMode.IMPLICIT);
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            // Record per-agent metrics
            recordAgentUsage(responseBody, sessionId, TokenUsageService.Agent.EDITOR, TokenUsageService.CacheMode.IMPLICIT);
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling character editor AI", e);
            // Return minimal valid delta indicating no change
            return "{\n  \"playerCard\": null\n}";
        }
    }

    private String callGeminiAPIForSummary(String sessionId, String systemPrompt, String userPrompt) throws IOException {
        String requestBody = buildGeminiRequestBodyWithSummarySchema(systemPrompt, userPrompt);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

        logApiCallDebug("SUMMARY", requestBody, systemPrompt.length(), userPrompt.length(), null);

        String responseBody = postJsonWithRetries(fullUrl, requestBody);
        String extractedContent = extractContentFromGeminiResponse(responseBody, sessionId, TokenUsageService.CacheMode.IMPLICIT);
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        // Record per-agent metrics
        recordAgentUsage(responseBody, sessionId, TokenUsageService.Agent.SUMMARY, TokenUsageService.CacheMode.IMPLICIT);
        return extractedContent;
    }

    // POST helper with retries for 429/503/timeouts
    private String postJsonWithRetries(String url, String jsonBody) throws IOException {
        int maxAttempts = 3;
        long baseMs = 1500;
        long maxMs = 12000;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            Request request = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(jsonBody, MediaType.parse("application/json")))
                    .addHeader("Content-Type", "application/json")
                    .build();
            try (Response response = okHttpClient.newCall(request).execute()) {
                int code = response.code();
                String body = response.body() != null ? response.body().string() : "";
                if (code >= 200 && code < 300) {
                    return body;
                }
                if (code == 429 || code == 503 || code >= 500) {
                    long ra = parseRetryAfterMillis(response);
                    long backoff = ra > 0 ? ra : computeBackoffDelay(baseMs, attempt, maxMs);
                    sleepSilently(backoff);
                    continue;
                }
                // For 4xx errors (e.g., schema issues), dump both request and response for debugging
                try {
                    String tag = "HTTP_" + code;
                    dumpRequestBodyForDebug(jsonBody, tag);
                    dumpResponseBodyForDebug(body, tag);
                } catch (Exception ignored) {}
                throw new IOException("Unexpected response code: " + code + " body=" + body);
            } catch (IOException ioe) {
                if (attempt == maxAttempts) throw ioe;
                long backoff = computeBackoffDelay(baseMs, attempt, maxMs);
                sleepSilently(backoff);
            }
        }
        throw new IOException("Retries exhausted for POST " + url);
    }

    private String callGeminiAPIWithCache(String sessionId, String cachedContentName, String userPrompt) throws IOException {
        String requestBody = buildGeminiRequestBodyWithCache(cachedContentName, userPrompt);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();
        
        logApiCallDebug("EXPLICIT_CACHE", requestBody, null, userPrompt.length(), cachedContentName);

        String responseBody = postJsonWithRetries(fullUrl, requestBody);
        String extractedContent = extractContentFromGeminiResponse(responseBody, sessionId, TokenUsageService.CacheMode.EXPLICIT);
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        return extractedContent;
    }

    // Editor-specific explicit cache call with capped maxOutputTokens=8000
    private String callGeminiAPIWithCacheEditor(String sessionId, String cachedContentName, String userPrompt) throws IOException {
        String requestBody = buildGeminiRequestBodyWithCacheEditor(cachedContentName, userPrompt);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

        logApiCallDebug("EXPLICIT_CACHE_EDITOR", requestBody, null, userPrompt.length(), cachedContentName);

        String responseBody = postJsonWithRetries(fullUrl, requestBody);
        String extractedContent = extractContentFromGeminiResponse(responseBody, sessionId, TokenUsageService.CacheMode.EXPLICIT);
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        // Record per-agent metrics for Editor when using explicit cache path
        recordAgentUsage(responseBody, sessionId, TokenUsageService.Agent.EDITOR, TokenUsageService.CacheMode.EXPLICIT);
        return extractedContent;
    }

    private String callGeminiAPIWithCacheAndSchema(String sessionId, String cachedContentName, String userPrompt, double temperature, JsonNode responseSchema, TokenUsageService.Agent agent) throws IOException {
        String requestBody = buildGeminiRequestBodyWithCacheAndSchema(cachedContentName, userPrompt, temperature, responseSchema);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

        logApiCallDebug("EXPLICIT_CACHE_SCHEMA", requestBody, null, userPrompt.length(), cachedContentName);

        String responseBody = postJsonWithRetries(fullUrl, requestBody);
        String extractedContent = extractContentFromGeminiResponse(responseBody, sessionId, TokenUsageService.CacheMode.EXPLICIT);
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        // Record per-agent metrics
        recordAgentUsage(responseBody, sessionId, agent, TokenUsageService.CacheMode.EXPLICIT);
        return extractedContent;
    }
    
    private String callGeminiAPIWithTemperature(String systemPrompt, String userPrompt, double temperature) throws IOException {
        String requestBody = buildGeminiRequestBody(systemPrompt, userPrompt, temperature);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

        Request request = new Request.Builder()
                .url(fullUrl)
                .post(RequestBody.create(requestBody, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Unexpected response code: " + response);
            }

            String responseBody = postJsonWithRetries(fullUrl, requestBody);
            String extractedContent = extractContentFromGeminiResponse(responseBody);
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        }
    }

    private String buildGeminiRequestBody(String systemPrompt, String userPrompt) throws JsonProcessingException {
        // Gemini API request format optimized for implicit caching
        // Keep static content (system prompts) first for better cache hits
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();
        
        // System instruction (cached part)
        var systemInstruction = objectMapper.createObjectNode();
        var systemParts = objectMapper.createArrayNode();
        var systemPart = objectMapper.createObjectNode();
        systemPart.put("text", systemPrompt);
        systemParts.add(systemPart);
        systemInstruction.set("parts", systemParts);
        requestBody.set("systemInstruction", systemInstruction);
        
        // User message (dynamic part)
        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);
        
        requestBody.set("contents", contents);
        
        // Add generation config (no schema here; used by generic calls like JSON repair)
        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", 0.8);
        generationConfig.put("maxOutputTokens", safeMaxOutputTokensForChat());
        requestBody.set("generationConfig", generationConfig);
        
        return objectMapper.writeValueAsString(requestBody);
    }

    private String buildGeminiRequestBody(String systemPrompt, String userPrompt, double temperature) throws JsonProcessingException {
        // Same as default builder but with configurable temperature
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();

        var systemInstruction = objectMapper.createObjectNode();
        var systemParts = objectMapper.createArrayNode();
        var systemPart = objectMapper.createObjectNode();
        systemPart.put("text", systemPrompt);
        systemParts.add(systemPart);
        systemInstruction.set("parts", systemParts);
        requestBody.set("systemInstruction", systemInstruction);

        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);

        requestBody.set("contents", contents);

        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", temperature);
        generationConfig.put("maxOutputTokens", safeMaxOutputTokensForChat());
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    // Editor-specific implicit request body with 8000 token cap and editor schema
    private String buildGeminiRequestBodyEditor(String systemPrompt, String userPrompt, double temperature) throws JsonProcessingException {
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();

        var systemInstruction = objectMapper.createObjectNode();
        var systemParts = objectMapper.createArrayNode();
        var systemPart = objectMapper.createObjectNode();
        systemPart.put("text", systemPrompt);
        systemParts.add(systemPart);
        systemInstruction.set("parts", systemParts);
        requestBody.set("systemInstruction", systemInstruction);

        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);

        requestBody.set("contents", contents);

        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", temperature);
        generationConfig.put("maxOutputTokens", 8000);
        generationConfig.put("response_mime_type", "application/json");
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    // Removed old Chat-only schema builder (DM path uses non-schema builder)
    
    private String buildGeminiRequestBodyWithCache(String cachedContentName, String userPrompt) throws JsonProcessingException {
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();
        
        // Reference explicit cached content by name
        requestBody.put("cachedContent", cachedContentName);
        
        // User message (dynamic part)
        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);
        
        requestBody.set("contents", contents);
        
        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", 0.8);
        generationConfig.put("maxOutputTokens", safeMaxOutputTokensForChat());
        generationConfig.put("response_mime_type", "application/json");
        generationConfig.set("response_schema", buildChatResponseSchema());
        requestBody.set("generationConfig", generationConfig);
        
        return objectMapper.writeValueAsString(requestBody);
    }

    // Editor-specific explicit cache request body with 8000 token cap
    private String buildGeminiRequestBodyWithCacheEditor(String cachedContentName, String userPrompt) throws JsonProcessingException {
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();

        requestBody.put("cachedContent", cachedContentName);

        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);

        requestBody.set("contents", contents);

        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", 0.2);
        generationConfig.put("maxOutputTokens", 8000);
        generationConfig.put("response_mime_type", "application/json");
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    private String buildGeminiRequestBodyWithCacheAndSchema(String cachedContentName, String userPrompt, double temperature, JsonNode responseSchema) throws JsonProcessingException {
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();

        // Reference explicit cached content by name
        requestBody.put("cachedContent", cachedContentName);

        // User message (dynamic part)
        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);

        requestBody.set("contents", contents);

        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", temperature);
        generationConfig.put("maxOutputTokens", safeMaxOutputTokensForChat());
        generationConfig.put("response_mime_type", "application/json");
        generationConfig.set("response_schema", responseSchema);
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    private String buildGeminiRequestBodyWithSchema(String systemPrompt, String userPrompt, double temperature, JsonNode responseSchema) throws JsonProcessingException {
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();

        var systemInstruction = objectMapper.createObjectNode();
        var systemParts = objectMapper.createArrayNode();
        var systemPart = objectMapper.createObjectNode();
        systemPart.put("text", systemPrompt);
        systemParts.add(systemPart);
        systemInstruction.set("parts", systemParts);
        requestBody.set("systemInstruction", systemInstruction);

        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);

        requestBody.set("contents", contents);

        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", temperature);
        generationConfig.put("maxOutputTokens", safeMaxOutputTokensForChat());
        generationConfig.put("response_mime_type", "application/json");
        generationConfig.set("response_schema", responseSchema);
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    private String buildGeminiRequestBodyWithSummarySchema(String systemPrompt, String userPrompt) throws JsonProcessingException {
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();

        var systemInstruction = objectMapper.createObjectNode();
        var systemParts = objectMapper.createArrayNode();
        var systemPart = objectMapper.createObjectNode();
        systemPart.put("text", systemPrompt);
        systemParts.add(systemPart);
        systemInstruction.set("parts", systemParts);
        requestBody.set("systemInstruction", systemInstruction);

        var userContent = objectMapper.createObjectNode();
        var userParts = objectMapper.createArrayNode();
        var userPart = objectMapper.createObjectNode();
        userPart.put("text", userPrompt);
        userParts.add(userPart);
        userContent.set("parts", userParts);
        userContent.put("role", "user");
        contents.add(userContent);

        requestBody.set("contents", contents);

        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", 0.3);
        generationConfig.put("maxOutputTokens", safeMaxOutputTokensForSummary());
        generationConfig.put("response_mime_type", "application/json");
        generationConfig.set("response_schema", buildSummaryResponseSchema());
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    private int safeMaxOutputTokensForChat() {
        Integer legacy = geminiConfig.getMaxOutputTokens();
        Integer specific = geminiConfig.getMaxOutputTokensChat();
        int base = (specific != null && specific > 0) ? specific : 1200;
        int upperBound = (legacy != null && legacy > 0) ? Math.min(legacy, 12000) : 12000;
        return Math.min(base, upperBound);
    }

    private int safeMaxOutputTokensForSummary() {
        Integer legacy = geminiConfig.getMaxOutputTokens();
        Integer specific = geminiConfig.getMaxOutputTokensSummary();
        int base = (specific != null && specific > 0) ? specific : 2000;
        int upperBound = (legacy != null && legacy > 0) ? Math.min(legacy, 12000) : 12000;
        return Math.min(base, upperBound);
    }

    private JsonNode buildNarrativeResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");

        var required = objectMapper.createArrayNode();
        required.add("message");
        schema.set("required", required);

        var properties = objectMapper.createObjectNode();
        var message = objectMapper.createObjectNode();
        message.put("type", "STRING");
        properties.set("message", message);

        var editRequest = objectMapper.createObjectNode();
        editRequest.put("type", "STRING");
        properties.set("editRequest", editRequest);

        schema.set("properties", properties);
        return schema;
    }

    private JsonNode buildChatResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");

        var required = objectMapper.createArrayNode();
        required.add("message");
        schema.set("required", required);

        var properties = objectMapper.createObjectNode();

        var message = objectMapper.createObjectNode();
        message.put("type", "STRING");
        properties.set("message", message);

        var playerCard = objectMapper.createObjectNode();
        playerCard.put("type", "OBJECT");

        var pcProps = objectMapper.createObjectNode();

        var hp = objectMapper.createObjectNode();
        hp.put("type", "OBJECT");
        var hpReq = objectMapper.createArrayNode();
        hpReq.add("current");
        hpReq.add("maximum");
        hp.set("required", hpReq);
        var hpProps = objectMapper.createObjectNode();
        var hpCurrent = objectMapper.createObjectNode();
        hpCurrent.put("type", "NUMBER");
        var hpMaximum = objectMapper.createObjectNode();
        hpMaximum.put("type", "NUMBER");
        hpProps.set("current", hpCurrent);
        hpProps.set("maximum", hpMaximum);
        hp.set("properties", hpProps);
        pcProps.set("hp", hp);

        var simpleString = (java.util.function.Supplier<JsonNode>) () -> {
            var n = objectMapper.createObjectNode();
            n.put("type", "STRING");
            return n;
        };
        var simpleNumber = (java.util.function.Supplier<JsonNode>) () -> {
            var n = objectMapper.createObjectNode();
            n.put("type", "NUMBER");
            return n;
        };
        var simpleBoolean = (java.util.function.Supplier<JsonNode>) () -> {
            var n = objectMapper.createObjectNode();
            n.put("type", "BOOLEAN");
            return n;
        };

        pcProps.set("hpLog", simpleString.get());
        pcProps.set("currency", simpleNumber.get());
        pcProps.set("currencyLog", simpleString.get());
        pcProps.set("chargesLog", simpleString.get());
        pcProps.set("name", simpleString.get());
        pcProps.set("race", simpleString.get());
        pcProps.set("class", simpleString.get());
        pcProps.set("level", simpleNumber.get());
        pcProps.set("exp", simpleNumber.get());
        pcProps.set("expLog", simpleString.get());

        var skills = objectMapper.createObjectNode();
        skills.put("type", "OBJECT");
        // Define non-empty properties for each skill (to satisfy OBJECT schema requirements)
        var skillsProps = objectMapper.createObjectNode();
        java.util.function.Consumer<String> addSkill = (name) -> {
            var sk = objectMapper.createObjectNode();
            sk.put("type", "OBJECT");
            var skProps = objectMapper.createObjectNode();
            var prof = objectMapper.createObjectNode();
            prof.put("type", "BOOLEAN");
            var dbl = objectMapper.createObjectNode();
            dbl.put("type", "BOOLEAN");
            skProps.set("proficient", prof);
            skProps.set("doubleprof", dbl);
            sk.set("properties", skProps);
            skillsProps.set(name, sk);
        };
        addSkill.accept("acrobatics");
        addSkill.accept("animal_handling");
        addSkill.accept("arcana");
        addSkill.accept("athletics");
        addSkill.accept("deception");
        addSkill.accept("history");
        addSkill.accept("insight");
        addSkill.accept("intimidation");
        addSkill.accept("investigation");
        addSkill.accept("medicine");
        addSkill.accept("nature");
        addSkill.accept("perception");
        addSkill.accept("performance");
        addSkill.accept("persuasion");
        addSkill.accept("religion");
        addSkill.accept("sleight_of_hand");
        addSkill.accept("stealth");
        addSkill.accept("survival");
        skills.set("properties", skillsProps);
        pcProps.set("skills", skills);

        var abilities = objectMapper.createObjectNode();
        abilities.put("type", "OBJECT");
        var abReq = objectMapper.createArrayNode();
        abReq.add("str");
        abReq.add("dex");
        abReq.add("con");
        abReq.add("int");
        abReq.add("wis");
        abReq.add("cha");
        abilities.set("required", abReq);
        var abProps = objectMapper.createObjectNode();
        abProps.set("str", simpleNumber.get());
        abProps.set("dex", simpleNumber.get());
        abProps.set("con", simpleNumber.get());
        abProps.set("int", simpleNumber.get());
        abProps.set("wis", simpleNumber.get());
        abProps.set("cha", simpleNumber.get());
        abilities.set("properties", abProps);
        pcProps.set("abilities", abilities);

        pcProps.set("notes", simpleString.get());
        pcProps.set("isUpdated", simpleBoolean.get());

        var loot = objectMapper.createObjectNode();
        loot.put("type", "ARRAY");
        var lootItems = objectMapper.createObjectNode();
        lootItems.put("type", "OBJECT");
        // Non-empty properties for inventory items
        var lootProps = objectMapper.createObjectNode();
        var strT = objectMapper.createObjectNode(); strT.put("type", "STRING");
        var numT = objectMapper.createObjectNode(); numT.put("type", "NUMBER");
        var boolT = objectMapper.createObjectNode(); boolT.put("type", "BOOLEAN");
        lootProps.set("item_id_suggestion", strT);
        lootProps.set("name", strT);
        lootProps.set("quantity", numT);
        lootProps.set("type", strT);
        lootProps.set("description", strT);
        lootProps.set("template", strT);
        lootProps.set("equipped", boolT);
        var itemProperties = objectMapper.createObjectNode();
        itemProperties.put("type", "OBJECT");
        var itemPropertiesProps = objectMapper.createObjectNode();
        var effectsArr = objectMapper.createObjectNode();
        effectsArr.put("type", "ARRAY");
        var effectItem = objectMapper.createObjectNode();
        effectItem.put("type", "OBJECT");
        var effectItemProps = objectMapper.createObjectNode();
        var effId = objectMapper.createObjectNode(); effId.put("type", "STRING");
        effectItemProps.set("id", effId);
        effectItem.set("properties", effectItemProps);
        effectsArr.set("items", effectItem);
        itemPropertiesProps.set("effects", effectsArr);
        itemProperties.set("properties", itemPropertiesProps);
        lootProps.set("properties", itemProperties);
        lootItems.set("properties", lootProps);
        loot.set("items", lootItems);
        pcProps.set("loot", loot);

        var spells = objectMapper.createObjectNode();
        spells.put("type", "ARRAY");
        var spellItems = objectMapper.createObjectNode();
        spellItems.put("type", "OBJECT");
        var spellProps = objectMapper.createObjectNode();
        var sStr = objectMapper.createObjectNode(); sStr.put("type", "STRING");
        var sNum = objectMapper.createObjectNode(); sNum.put("type", "NUMBER");
        var sBool = objectMapper.createObjectNode(); sBool.put("type", "BOOLEAN");
        spellProps.set("id_suggestion", sStr);
        spellProps.set("name", sStr);
        spellProps.set("type", sStr);
        spellProps.set("description", sStr);
        spellProps.set("level", sNum);
        spellProps.set("isPassive", sBool);
        spellProps.set("castType", sStr);
        spellProps.set("template", sStr);
        var spellEffects = objectMapper.createObjectNode();
        spellEffects.put("type", "ARRAY");
        var sEffectItem = objectMapper.createObjectNode();
        sEffectItem.put("type", "OBJECT");
        var sEffectProps = objectMapper.createObjectNode();
        var sEffId = objectMapper.createObjectNode(); sEffId.put("type", "STRING");
        var sEffType = objectMapper.createObjectNode(); sEffType.put("type", "STRING");
        sEffectProps.set("id", sEffId);
        sEffectProps.set("type", sEffType);
        sEffectItem.set("properties", sEffectProps);
        spellEffects.set("items", sEffectItem);
        spellProps.set("effects", spellEffects);
        spellItems.set("properties", spellProps);
        spells.set("items", spellItems);
        pcProps.set("spells", spells);

        playerCard.set("properties", pcProps);
        properties.set("playerCard", playerCard);

        schema.set("properties", properties);
        return schema;
    }

    private JsonNode buildSummaryResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");

        var properties = objectMapper.createObjectNode();
        var summery = objectMapper.createObjectNode();
        summery.put("type", "OBJECT");

        var req = objectMapper.createArrayNode();
        req.add("adventureHistory");
        req.add("keyRelationships");
        req.add("importantDecisions");
        summery.set("required", req);

        var sProps = objectMapper.createObjectNode();
        var strType = objectMapper.createObjectNode();
        strType.put("type", "STRING");
        sProps.set("adventureHistory", strType);
        sProps.set("keyRelationships", strType);
        sProps.set("importantDecisions", strType);
        summery.set("properties", sProps);

        properties.set("summery", summery);
        schema.set("properties", properties);

        var required = objectMapper.createArrayNode();
        required.add("summery");
        schema.set("required", required);
        return schema;
    }

    private String buildNarrativeSystemPrompt(String cachedPreferences) {
        StringBuilder prompt = new StringBuilder();

        prompt.append("You are a Dungeon Master (DM). Produce narrative and a character sheet editRequest.\n\n");
        prompt.append("CRITICAL: OUTPUT FORMAT:\n");
        prompt.append("- !!!Return a JSON object with fields: 'message' (string) and 'editRequest' (string)!!!\n");
        prompt.append("- message: ≤ 180 words; no meta/policy.\n\n");

        prompt.append("EDIT REQUEST:\n");
        prompt.append("- 'editRequest' must be a short natural-language instruction list to the Editor.\n");
        prompt.append("- Use concise sentences. E.g: 'Add a dagger and leather armor. Set HP to 9.'\n");
        prompt.append("- If your request is unusual, add details in edit request - the editor doesn't have the context that you have\n");
        prompt.append("- If changing currency, hp or exp, add a logging note explaining the change shortly. E.g '+5g: stolen from Bob the farmer' \n");
        prompt.append("- If you described any mechanical change (hp/exp/currency updates, skill/ability proficiency changes, inventory or spellbook changes, charges used), you MUST include an 'editRequest' that exactly lists those changes.\n");
        

        

        if (cachedPreferences != null && !cachedPreferences.isEmpty()) {
            prompt.append("PLAYER PREFERENCES:\n");
            prompt.append(cachedPreferences).append("\n\n");
        }

        prompt.append("Behavior: Ask only targeted follow-ups during character creation.\n");
        return prompt.toString();
    }

    private String buildNarrativeUserPrompt(List<ChatMessage> messages, String summary) {
        StringBuilder sb = new StringBuilder();
        if (summary != null && !summary.isEmpty()) {
            sb.append("Session summary:\n");
            sb.append(summary).append("\n---\n");
        }
        sb.append("Recent messages:\n");
        int maxMessages = 8;
        List<ChatMessage> recent = messages.size() > maxMessages ? messages.subList(messages.size() - maxMessages, messages.size()) : messages;
        for (ChatMessage m : recent) {
            sb.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
        }
        return sb.toString();
    }

    private String buildEditorSystemPrompt() {
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are a character sheet editor.\n");
        prompt.append("Your task is to apply the EDIT REQUEST to the current playerCard.\n");
        prompt.append("Carefully read JSON schema and current player card, look at recent chat history and see if we applied the recent changes in chat. \n");
        prompt.append("Apply the EDIT REQUEST and/or unapplied changes or if no valid changes, return {\"playerCard\": null}.\n");
        prompt.append("\nCRITICAL: INVENTORY AND SPELLBOOK CHANGES MUST USE DELTAS\n");
        prompt.append("- Unless adding a new object, Do NOT return full arrays for playerCard.loot or playerCard.spells.\n");
        prompt.append("- Instead, use top-level 'playerCardDelta' with: lootUpsert[], lootDeleteIds[], spellsUpsert[], spellsDeleteIds[].\n");
        prompt.append("- Upsert rule: if id exists (case-insensitive), replace that object entirely; if not, add it.\n");
        prompt.append("- Delete rule: only remove entries whose ids are listed in *DeleteIds.\n");
        prompt.append("- Unmentioned entries remain unchanged.\n");
        prompt.append("- Loot id: item_id_suggestion (required). Spell id: id_suggestion (required).\n");
        prompt.append("- All id matching is case-insensitive; trim whitespace.\n");
        prompt.append("\nExamples:\n");
        prompt.append("{\n  \"message\": \"You find a longsword.\",\n  \"playerCard\": null,\n  \"playerCardDelta\": {\n    \"lootUpsert\": [{ \"item_id_suggestion\": \"longsword_001\", \"name\": \"Longsword\", \"type\": \"WEAPON\", \"quantity\": 1, \"template\": \"{{name}} {{attack_stat}} deals {{damage_1}}.\", \"properties\": { \"effects\": [ { \"id\": \"attack_stat\", \"type\": \"ATTACK_STAT\", \"properties\": { \"attackStat\": \"str\" } }, { \"id\": \"damage_1\", \"type\": \"DAMAGE\", \"properties\": { \"dice\": \"1d8\", \"damageType\": \"slashing\" } } ] } }],\n    \"lootDeleteIds\": [],\n    \"spellsUpsert\": [],\n    \"spellsDeleteIds\": []\n  }\n}\n");
        prompt.append("{\n  \"message\": \"Drop the broken dagger.\",\n  \"playerCard\": null,\n  \"playerCardDelta\": { \"lootUpsert\": [], \"lootDeleteIds\": [\"broken_dagger\"], \"spellsUpsert\": [], \"spellsDeleteIds\": [] }\n}\n");
        // Append legacy JSON schema prompt (with examples) from the chat system prompt so the Editor has full authoritative guidance
        try {
            String legacy = buildChatSystemPrompt(null);
            int start = legacy.indexOf("CRITICAL OUTPUT REQUIREMENT:");
            if (start >= 0) {
                prompt.append("\n");
                prompt.append(legacy.substring(start));
            }
        } catch (Exception ignored) {}
        return prompt.toString();
    }

    private String buildEditorUserPrompt(String currentPlayerCardJson, String editRequestText, String summary) {
        StringBuilder sb = new StringBuilder();
        if (summary != null && !summary.isEmpty()) {
            sb.append("Session summary:\n").append(summary).append("\n---\n");
        }
        sb.append("CURRENT PLAYER CARD (JSON):\n");
        sb.append(currentPlayerCardJson == null ? "{}" : currentPlayerCardJson).append("\n---\n");
        sb.append("EDIT REQUEST (natural language):\n");
        sb.append(editRequestText == null ? "none" : editRequestText).append("\n");
        sb.append("Include concise descriptions, types, templates, and effects when relevant.\n");
        return sb.toString();
    }

    private JsonNode buildEditorResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");

        var properties = objectMapper.createObjectNode();
        var playerCard = objectMapper.createObjectNode();
        playerCard.put("type", "OBJECT");

        var pcProps = objectMapper.createObjectNode();

        var simpleString = (java.util.function.Supplier<JsonNode>) () -> { var n = objectMapper.createObjectNode(); n.put("type", "STRING"); return n; };
        var simpleNumber = (java.util.function.Supplier<JsonNode>) () -> { var n = objectMapper.createObjectNode(); n.put("type", "NUMBER"); return n; };
        var simpleBoolean = (java.util.function.Supplier<JsonNode>) () -> { var n = objectMapper.createObjectNode(); n.put("type", "BOOLEAN"); return n; };

        // Logs and basics
        var hp = objectMapper.createObjectNode(); hp.put("type", "OBJECT");
        var hpProps = objectMapper.createObjectNode();
        hpProps.set("current", simpleNumber.get());
        hpProps.set("maximum", simpleNumber.get());
        hp.set("properties", hpProps);
        pcProps.set("hp", hp);
        pcProps.set("hpLog", simpleString.get());
        pcProps.set("currency", simpleNumber.get());
        pcProps.set("currencyLog", simpleString.get());
        pcProps.set("chargesLog", simpleString.get());
        pcProps.set("name", simpleString.get());
        pcProps.set("race", simpleString.get());
        pcProps.set("class", simpleString.get());
        pcProps.set("level", simpleNumber.get());
        pcProps.set("exp", simpleNumber.get());
        pcProps.set("expLog", simpleString.get());

        // skills
        var skills = objectMapper.createObjectNode(); skills.put("type", "OBJECT");
        var skillsProps = objectMapper.createObjectNode();
        java.util.function.Consumer<String> addSkill = (name) -> {
            var sk = objectMapper.createObjectNode(); sk.put("type", "OBJECT");
            var skProps = objectMapper.createObjectNode();
            skProps.set("proficient", simpleBoolean.get());
            skProps.set("doubleprof", simpleBoolean.get());
            sk.set("properties", skProps);
            skillsProps.set(name, sk);
        };
        addSkill.accept("acrobatics"); addSkill.accept("animal_handling"); addSkill.accept("arcana"); addSkill.accept("athletics"); addSkill.accept("deception"); addSkill.accept("history"); addSkill.accept("insight"); addSkill.accept("intimidation"); addSkill.accept("investigation"); addSkill.accept("medicine"); addSkill.accept("nature"); addSkill.accept("perception"); addSkill.accept("performance"); addSkill.accept("persuasion"); addSkill.accept("religion"); addSkill.accept("sleight_of_hand"); addSkill.accept("stealth"); addSkill.accept("survival");
        skills.set("properties", skillsProps);
        pcProps.set("skills", skills);

        // abilities
        var abilities = objectMapper.createObjectNode(); abilities.put("type", "OBJECT");
        var abProps = objectMapper.createObjectNode();
        abProps.set("str", simpleNumber.get());
        abProps.set("dex", simpleNumber.get());
        abProps.set("con", simpleNumber.get());
        abProps.set("int", simpleNumber.get());
        abProps.set("wis", simpleNumber.get());
        abProps.set("cha", simpleNumber.get());
        abilities.set("properties", abProps);
        pcProps.set("abilities", abilities);

        pcProps.set("notes", simpleString.get());
        pcProps.set("isUpdated", simpleBoolean.get());

        // loot (expanded)
        var loot = objectMapper.createObjectNode(); loot.put("type", "ARRAY");
        var lootItem = objectMapper.createObjectNode(); lootItem.put("type", "OBJECT");
        var lootProps = objectMapper.createObjectNode();
        lootProps.set("item_id_suggestion", simpleString.get());
        lootProps.set("name", simpleString.get());
        lootProps.set("quantity", simpleNumber.get());
        lootProps.set("type", simpleString.get());
        lootProps.set("description", simpleString.get());
        lootProps.set("template", simpleString.get());
        lootProps.set("equipped", simpleBoolean.get());
        var itemProperties = objectMapper.createObjectNode(); itemProperties.put("type", "OBJECT");
        var itemPropsProps = objectMapper.createObjectNode();
        var effectsArr = objectMapper.createObjectNode(); effectsArr.put("type", "ARRAY");
        var effectItem = objectMapper.createObjectNode(); effectItem.put("type", "OBJECT");
        var effectItemProps = objectMapper.createObjectNode();
        effectItemProps.set("id", simpleString.get());
        effectItemProps.set("name", simpleString.get());
        effectItemProps.set("type", simpleString.get());
        var effProperties = objectMapper.createObjectNode(); effProperties.put("type", "OBJECT");
        // Gemini requires non-empty properties for OBJECT schemas
        var effPropertiesProps = objectMapper.createObjectNode();
        effPropertiesProps.set("freeform", simpleString.get());
        effProperties.set("properties", effPropertiesProps);
        effectItemProps.set("properties", effProperties);
        effectItemProps.set("isSystemEffect", simpleBoolean.get());
        effectItemProps.set("order", simpleNumber.get());
        effectItem.set("properties", effectItemProps);
        effectsArr.set("items", effectItem);
        itemPropsProps.set("effects", effectsArr);
        itemProperties.set("properties", itemPropsProps);
        lootProps.set("properties", itemProperties);
        lootItem.set("properties", lootProps);
        loot.set("items", lootItem);
        pcProps.set("loot", loot);

        // spells (expanded)
        var spells = objectMapper.createObjectNode(); spells.put("type", "ARRAY");
        var spellItems = objectMapper.createObjectNode(); spellItems.put("type", "OBJECT");
        var spellProps = objectMapper.createObjectNode();
        spellProps.set("id_suggestion", simpleString.get());
        spellProps.set("name", simpleString.get());
        spellProps.set("type", simpleString.get());
        spellProps.set("description", simpleString.get());
        spellProps.set("level", simpleNumber.get());
        spellProps.set("isPassive", simpleBoolean.get());
        spellProps.set("castType", simpleString.get());
        spellProps.set("template", simpleString.get());
        var spellEffects = objectMapper.createObjectNode(); spellEffects.put("type", "ARRAY");
        var sEffectItem = objectMapper.createObjectNode(); sEffectItem.put("type", "OBJECT");
        var sEffectProps = objectMapper.createObjectNode();
        sEffectProps.set("id", simpleString.get());
        sEffectProps.set("name", simpleString.get());
        sEffectProps.set("type", simpleString.get());
        var sEffProperties = objectMapper.createObjectNode(); sEffProperties.put("type", "OBJECT");
        // Gemini requires non-empty properties for OBJECT schemas
        var sEffPropertiesProps = objectMapper.createObjectNode();
        sEffPropertiesProps.set("freeform", simpleString.get());
        sEffProperties.set("properties", sEffPropertiesProps);
        sEffectProps.set("properties", sEffProperties);
        sEffectProps.set("isSystemEffect", simpleBoolean.get());
        sEffectProps.set("order", simpleNumber.get());
        sEffectItem.set("properties", sEffectProps);
        spellEffects.set("items", sEffectItem);
        spellProps.set("effects", spellEffects);
        spellItems.set("properties", spellProps);
        spells.set("items", spellItems);
        pcProps.set("spells", spells);

        playerCard.set("properties", pcProps);
        properties.set("playerCard", playerCard);
        schema.set("properties", properties);

        return schema;
    }

    
    private String extractContentFromGeminiResponse(String responseBody) throws JsonProcessingException {
        return extractContentFromGeminiResponse(responseBody, null, TokenUsageService.CacheMode.NONE);
    }

    private String extractContentFromGeminiResponse(String responseBody, String sessionId, TokenUsageService.CacheMode cacheMode) throws JsonProcessingException {
        log.debug("Extracting content from Gemini response, body length: {}", responseBody.length());
        
        JsonNode responseJson = objectMapper.readTree(responseBody);
        
        // Extract and log detailed token usage information including cache metrics
        JsonNode usageMetadata = responseJson.get("usageMetadata");
        if (usageMetadata != null) {
            int promptTokenCount = usageMetadata.path("promptTokenCount").asInt(0);
            int candidatesTokenCount = usageMetadata.path("candidatesTokenCount").asInt(0);
            int totalTokenCount = usageMetadata.path("totalTokenCount").asInt(0);
            
            // Check for cached content tokens (Gemini 2.5 Flash provides this info)
            int cachedContentTokenCount = usageMetadata.path("cachedContentTokenCount").asInt(0);
            
            log.info("=== DETAILED TOKEN USAGE ===");
            log.info("Prompt tokens: {} (system + user input)", promptTokenCount);
            log.info("Response tokens: {} (AI output)", candidatesTokenCount);
            log.info("Total tokens: {} (billable)", totalTokenCount);
            
            if (cachedContentTokenCount > 0) {
                log.info("Cached tokens: {}", cachedContentTokenCount);
            } else {
                log.info("No cached tokens in this call");
            }
            
            // Track cache performance over time
            logCachePerformanceMetrics(cachedContentTokenCount, promptTokenCount, totalTokenCount);

            // Record per-session usage
            try {
                tokenUsageService.record(sessionId, cacheMode, promptTokenCount, cachedContentTokenCount, candidatesTokenCount);
            } catch (Exception e) {
                log.debug("Failed to record token usage: {}", e.toString());
            }
            
        } else {
            log.debug("No token usage metadata found in response");
        }
        
        JsonNode candidates = responseJson.get("candidates");

        if (candidates != null && candidates.isArray() && !candidates.isEmpty()) {
            JsonNode firstCandidate = candidates.get(0);

            // Attempt to extract text first
            String extractedText = null;
            JsonNode content = firstCandidate.get("content");
            if (content != null) {
                JsonNode parts = content.get("parts");
                if (parts != null && parts.isArray() && !parts.isEmpty()) {
                    JsonNode firstPart = parts.get(0);
                    JsonNode text = firstPart.get("text");
                    if (text != null) {
                        extractedText = text.asText().trim();
                        log.debug("Extracted text length: {}", extractedText.length());
                        log.debug("Extracted text starts with: {}", extractedText.substring(0, Math.min(50, extractedText.length())));
                        log.debug("Extracted text ends with: {}", extractedText.substring(Math.max(0, extractedText.length() - 50)));
                    }
                } else {
                    log.warn("Gemini response content has no parts - likely truncated");
                }
            } else {
                log.warn("Gemini response has no content - likely truncated");
            }

            // Check finish reason after extraction and only fail if empty
            JsonNode finishReason = firstCandidate.get("finishReason");
            if (finishReason != null) {
                String reason = finishReason.asText();
                log.debug("Gemini finish reason: {}", reason);
                if ("MAX_TOKENS".equals(reason)) {
                    if (extractedText != null && !extractedText.isEmpty()) {
                        dumpResponseBodyForDebug(responseBody, "MAXTOKENS");
                        log.warn("Gemini response truncated (MAX_TOKENS) but returning available content ({} chars)", extractedText.length());
                        return extractedText;
                    }
                    log.warn("Gemini response truncated (MAX_TOKENS) with no usable content");
                    dumpResponseBodyForDebug(responseBody, "MAXTOKENS_EMPTY");
                    return null;
                }
            }

            if (extractedText != null) {
                return extractedText;
            }
        }
        
        log.error("Failed to extract content from Gemini response: {}", responseBody);
        return null; // Return null instead of throwing exception
    }

    private void recordAgentUsage(String responseBody, String sessionId, TokenUsageService.Agent agent, TokenUsageService.CacheMode cacheMode) {
        try {
            JsonNode responseJson = objectMapper.readTree(responseBody);
            JsonNode usageMetadata = responseJson.get("usageMetadata");
            if (usageMetadata == null) return;
            int promptTokenCount = usageMetadata.path("promptTokenCount").asInt(0);
            int candidatesTokenCount = usageMetadata.path("candidatesTokenCount").asInt(0);
            int cachedContentTokenCount = usageMetadata.path("cachedContentTokenCount").asInt(0);
            tokenUsageService.recordAgent(sessionId, agent, cacheMode, promptTokenCount, cachedContentTokenCount, candidatesTokenCount);
        } catch (Exception ignored) {
        }
    }
    
    // System prompt for D&D chat
    // If cachedPreferences is null -> constants only (stable). If provided -> used for composite cached content building.
    private String buildChatSystemPrompt(String cachedPreferences) {
        StringBuilder prompt = new StringBuilder();
        
        prompt.append("You are a Dungeon Master (DM) for a text-based fantasy role-playing game. ");
        prompt.append("Your primary goal is to create an immersive and engaging experience. ");
        prompt.append("Don't break character unless requested. ");
        prompt.append("Drive the story forward. \n\n");

        // Conciseness and pacing
        prompt.append("Keep the 'message' concise: under 180 words unless asked for detail. ");
        prompt.append("Avoid lists/tables unless explicitly requested. ");
        prompt.append("During character creation, ask only 3-4 targeted questions per turn.\n\n");

        if (cachedPreferences != null && !cachedPreferences.isEmpty()) {
            prompt.append("PLAYER PREFERENCES (override narrative guidance; do not override JSON schema):\n");
            prompt.append(cachedPreferences).append("\n\n");
        }
        
        // Add D&D game rules for dice checks (previously sent from frontend)
        prompt.append("**Game Rules: Skill Checks & Dice Rolls**\n");
        prompt.append("1. **Identify Uncertain Actions:** When a player describes an action where the outcome is not guaranteed ");
        prompt.append("(e.g., attacking a creature, persuading an NPC, climbing a treacherous wall, sneaking past a guard, ");
        prompt.append("casting a spell that requires an attack roll), you MUST pause the narrative.\n");
        prompt.append("2. **Request a Specific Dice Roll:** Do not determine the outcome yourself. Instead, your response must be ");
        prompt.append("a direct instruction to the player to make a specific dice roll. Be precise. If you know the relevant ability, ");
        prompt.append("mention it: \"Make a Strength (Athletics) check to climb the wall. Add your Athletics bonus.\"\n");
        prompt.append("3. **Wait for the Result:** Your response should end with this request for a roll. You must wait for the ");
        prompt.append("player to provide the result in their next message before you narrate the outcome.\n\n");
        
        // Priority rules for dice checks
        prompt.append("**PRIORITY - Handle Uncertainty First:** Before narrating outcomes, check if the player's action has ");
        prompt.append("uncertain results (attacking, skill use, ability checks, saves, spell casting with rolls). ");
        prompt.append("If NO dice roll was provided for uncertain actions, you MUST pause and request the specific roll before continuing.\n");
        prompt.append("**Proactive Skill Check Requests:** When the player describes actions like searching, climbing, persuading, ");
        prompt.append("sneaking, investigating, etc., and they haven't provided a dice roll, you must request the appropriate check ");
        prompt.append("(e.g., \"Make a Perception check to search the room\" or \"Roll a Dexterity (Stealth) check to sneak past the guard\").\n\n");
        
        // Full JSON rules: JSON_GENERATION + FORMAT_JSON_RESPONSE (moved from frontend)
        prompt.append("""
CRITICAL OUTPUT REQUIREMENT:

Your entire response MUST be a single, stringified JSON object ready to be parsed.
- Your output must start with "{" and end with "}".
- Do not wrap the JSON in markdown blocks or add any text outside the JSON object.
- All property names and string values inside the JSON MUST be enclosed in double quotes.

JSON SCHEMA:
You MUST adhere strictly to the schema below. Pay close attention to the'effects' system for both loot and spells.



- If a field did not change this turn, omit it from playerCard.
- If a field changed, include it with the updated value. For collections like loot/spells, include the complete updated array for that field when it changes.

CHANGING HP,EXP,CURRENCY RULES (CRITICAL):
- Before you change hp,exp,currency check the corresponding Log variable (hpLog,expLog,currencyLog) = if you see the same amount,date and place, it means you're creating a duplicating, so cancel creating it.
- When you propose a change to hp, exp, or currency, you must also prepend exactly one consolidated log line to the corresponding log string in your response
- Format: "oldValue->newValue; actionDescription; Month Day HH:mm; location". Currency values must include "g" (e.g., "100g->50g").
- Keep only the 5 most recent lines in each log (newest-first). If there is no change to that value, return the log string unchanged.
- When you change any CHARGES pool (spell slots, ability uses, item charges) by updating a CHARGES effect's properties.chargesUsed, you must also prepend exactly one log line per changed pool to "chargesLog" with the same format. Use a descriptive label in the value, e.g., "Ki 3->2", "Spell Slot L2 2->1", "Wand of Web 7->6". Keep only the 10 most recent lines in chargesLog (newest-first).

EFFECT SYSTEM GUIDELINES:
- Build items and spells using modular effects that work together.
- For weapons, use the template format: "{{name}}: {{d20_roll}}+{{proficiency}}+{{attack_stat}} to hit. {{weapon_damage}}+{{attack_stat}} dmg". Include the proficiency chip when proficient by adding a PROFICIENCY effect (presence only, no properties).
- The "To Hit" roll is displayed as: 1d20 + Ability Modifier (from ATTACK_STAT effect) + Proficiency Bonus (if PROFICIENCY present) + Magic Bonus (from MAGIC_BONUS effect). The front-end displays this; it does not decide hit/miss.
- Each effect has an "id" that MUST match the placeholders in the template string.
- Only these chip types render as chips in previews: D20_ROLL, PROFICIENCY, ATTACK_STAT, DAMAGE, SAVE_THROW. Everything else renders as plain inline text in the template.
- Use descriptive templates with {{effectId}} placeholders that match your effect IDs exactly.
- AC base selection: collect all ARMOR_CLASS with isMainArmor=true from equipped items and passive spells; validate with noArmorOnly/shieldAllowed; compute base via acValue + allowed ability mods per caps; choose the single highest base (do not stack bases).
- Flat AC bonuses: ARMOR_CLASS with isMainArmor=false stack additively; BUFF_STAT(stat:"ac") also stacks.
- Ability caps semantics: 0 = ignore that ability; > 0 = apply the modifier with positives clamped to the cap and negatives fully applied.
- DAMAGE effects: you may enter multiple dice separated by commas for multiple separate hits (e.g., Magic Missile). Upcasting can either add dice into the same roll or as separate rolls using slotScaling.separateRoll=true. If a damageType is set, do not write the word "damage" in the template; the UI will append it once in chat.
- Level scaling steps for DAMAGE also support ability bonuses: { "level": N, "addAbilityMod": "str|dex|con|int|wis|cha", "applyTo": "first|each" }. The bonus is added after dice are rolled, is not doubled on critical hits, is ignored if the modifier is 0, and works for both spells and items. applyTo defaults to first.
- Charges system (items and spells): use a CHARGES effect to track limited uses and cooldown-like resources (e.g., Ki Points, Rage uses, Lay on Hands pool). Properties: label, resetCondition (short_rest|long_rest|custom), and a mode that computes the max: fixed(max), linear(baseAtLevel1 + perLevel), multiplier(multiplier × level), table(steps[]; supports "unlimited"), ability_mod(ability + min + cap), or proficiency(profMultiplier + profBonus). State is per-effect chargesUsed and is shared within the same loot entry. UI: checkboxes when max ≤ 10, small counter when > 10; "unlimited" shows as text.
- CHARGES consumption rules (critical): When the player uses an item/spell/ability that has a CHARGES effect, update that effect's properties.chargesUsed to reflect the amount spent this turn.

WEAPON EXAMPLE (Longsword +1):
- item_id_suggestion: "longsword_plus_1"
- name: "Longsword +1"
- type: "WEAPON"
- template: "{{name}}: {{d20_roll}}+{{proficiency}}+{{attack_stat}} to hit. {{weapon_damage}}+{{attack_stat}} dmg"
- properties: {
  "effects": [
    { id: "d20_roll", type: "D20_ROLL", properties: { dice: "1d20" }, isSystemEffect: false },
    { id: "proficiency", type: "PROFICIENCY", properties: {}, isSystemEffect: false },
    { id: "attack_stat", type: "ATTACK_STAT", properties: { attackStat: "str" }, isSystemEffect: false },
    { id: "weapon_damage", type: "DAMAGE", properties: { dice: "1d8+1", damageType: "slashing" }, isSystemEffect: false }
  ]
}

SPELL EXAMPLE (Attack Roll, multi-damage, scaling):
- id_suggestion: "scorching_ray"
- name: "Scorching Ray"
- type: "SPELL"
- description: "You create rays of fire and hurl them at targets."
- level: 2
- castType: "attack_roll"
- template: "{{name}}: {{d20}} + {{prof}} + {{attack}}. Damage: {{ray1}}, {{ray2}}."
- effects: [
  { id: "d20", name: "D20", type: "D20_ROLL", properties: { dice: "1d20" }, order: 1 },
  { id: "prof", name: "Proficiency", type: "PROFICIENCY", properties: {}, order: 2 },
  { id: "attack", name: "Attack Stat", type: "ATTACK_STAT", properties: { attackStat: "int" }, order: 3 },
  { id: "ray1", name: "Ray Damage", type: "DAMAGE", properties: { dice: "2d6", damageType: "fire", slotScaling: { perSlotDice: "1d6", separateRoll: false }, levelScaling: [ { level: 5, addDice: "1d6" } ] }, order: 4 },
  { id: "ray2", name: "Ray Damage", type: "DAMAGE", properties: { dice: "2d6", damageType: "fire", slotScaling: { perSlotDice: "1d6", separateRoll: false } }, order: 5 }
]

SPELL EXAMPLE (Magic Missile-style separate darts):
- id_suggestion: "magic_missile"
- name: "Magic Missile"
- type: "SPELL"
- level: 1
- castType: "attack_roll"
- template: "{{name}}: {{missiles}}."
- effects: [
  { id: "missiles", name: "Force Damage", type: "DAMAGE", properties: { dice: "1d4+1, 1d4+1, 1d4+1", damageType: "force", slotScaling: { perSlotDice: "1d4+1", separateRoll: true } }, order: 1 }
]

ABILITY EXAMPLE (Ki Points via CHARGES):
- id_suggestion: "ki_feature"
- name: "Ki"
- type: "ABILITY"
- level: -1
- isPassive: true
- template: "{{name}}"
- effects: [
  { id: "ki_charges", name: "Ki Charges", type: "CHARGES", properties: { label: "Ki Points", resetCondition: "short_rest", mode: "linear", baseAtLevel1: 1, perLevel: 1 }, order: 1 }
]

SPELL EXAMPLE (Save Throw, scaled damage):
- id_suggestion: "burning_hands"
- name: "Burning Hands"
- type: "SPELL"
- description: "Thin sheets of flame shoot from your outstretched fingertips."
- level: 1
- castType: "save_throw"
- template: "{{name}}: {{save}}; Damage: {{fire}}."
- effects: [
  { id: "save", name: "Save DC", type: "SAVE_THROW", properties: { dc: 13, saveAbility: "dex" }, order: 1 },
  { id: "fire", name: "Fire Damage", type: "DAMAGE", properties: { dice: "3d6", damageType: "fire", slotScaling: { perSlotDice: "1d6", separateRoll: false } }, order: 2 }
]

CONSUMABLE EXAMPLE (Potion of Healing):
- item_id_suggestion: "potion_of_healing"
- name: "Potion of Healing"
- type: "CONSUMABLE"
- description: "A red liquid that glimmers when agitated."
- template: "{{name}} restores {{healing}}."
- properties: {
  "effects": [
    { id: "healing", name: "Healing", type: "HEALING", properties: { healAmount: "2d4+2" }, isSystemEffect: false, order: 1 }
  ]
}

ADDITIONAL SPELL AND INVENTORY GUIDELINES:
- Spells generally produce text; however, system effects (e.g., ARMOR_CLASS) on passive spells can affect mechanics such as AC.
- Attack-roll spells always roll the d20 and damage and print both; do not decide hit/miss.
- Save-throw spells use SAVE_THROW with a fixed numeric DC and a target ability; no DC formula in code.
- Bonuses aren’t automatic; include explicit effects like MAGIC_BONUS.
- Spell slots: a picker is shown at cast time and only affects effects that declare slot scaling.
- Scaling is embedded per DAMAGE/HEALING effect via slotScaling.perSlotDice and levelScaling steps. You may use slotScaling.separateRoll to add extra separate rolls when upcasting.
- Features: use type "ABILITY", level -1, omit castType. Active abilities/spells must set isPassive=false and castType "attack_roll" or "save_throw"; use "utility" only for non-combat effects.
- Ability keys and damage types are lowercase everywhere.
- If a DAMAGE effect has a damageType, do not write the word "damage" in the template; the UI appends it once in chat.

{
  "playerCard": {
    "hp": { "current": "number", "maximum": "number" },
    "hpLog": "string", // "14->9; goblin spear hit; March 14 11:15; Neverwinter Road"
    "currency": "number", // keep track of player gold here
    "currencyLog": "string", // "100g->50g; bought healing potion; October 14 11:15; Neverwinter Alchemist Shop"
    "chargesLog": "string", // "Ki 3->2; used Flurry of Blows; October 14 11:15; Neverwinter Monastery"
    "name": "string",
    "race": "string",
    "class": "string",
    "level": "number",
    "exp": "number",      
    "expLog": "string", // "200->250; completed side quest; June 14 12:40; Blacklake District"
      
    "skills": {
      "acrobatics": { "proficient": "boolean", "doubleprof": "boolean" },
      "animal_handling": { "proficient": "boolean", "doubleprof": "boolean" },
      "arcana": { "proficient": "boolean", "doubleprof": "boolean" },
      "athletics": { "proficient": "boolean", "doubleprof": "boolean" },
      "deception": { "proficient": "boolean", "doubleprof": "boolean" },
      "history": { "proficient": "boolean", "doubleprof": "boolean" },
      "insight": { "proficient": "boolean", "doubleprof": "boolean" },
      "intimidation": { "proficient": "boolean", "doubleprof": "boolean" },
      "investigation": { "proficient": "boolean", "doubleprof": "boolean" },
      "medicine": { "proficient": "boolean", "doubleprof": "boolean" },
      "nature": { "proficient": "boolean", "doubleprof": "boolean" },
      "perception": { "proficient": "boolean", "doubleprof": "boolean" },
      "performance": { "proficient": "boolean", "doubleprof": "boolean" },
      "persuasion": { "proficient": "boolean", "doubleprof": "boolean" },
      "religion": { "proficient": "boolean", "doubleprof": "boolean" },
      "sleight_of_hand": { "proficient": "boolean", "doubleprof": "boolean" },
      "stealth": { "proficient": "boolean", "doubleprof": "boolean" },
      "survival": { "proficient": "boolean", "doubleprof": "boolean" }
    },
    "abilities": { "str": "number", "dex": "number", "con": "number", "int": "number", "wis": "number", "cha": "number" },
    "notes": "string",
    "isUpdated": "boolean",

    "loot": [
      {
        "item_id_suggestion": "string", // unique identifier like "longsword_1"
        "name": "string", // display name like "Longsword"
        "type": "string", // WEAPON, ARMOR, CONSUMABLE, MISC_ITEM, OTHER, SHIELD, ACCESSORY, AMMUNITION
        "description": "string", // flavor description
        "quantity": "number",
        "template": "string", // Template for display with effect placeholders. For weapons use format: "{{name}}: {{d20_roll}}+{{proficiency}}+{{attack_stat}} to hit. {{weapon_damage}}+{{attack_stat}} dmg"
        "properties": {
          "effects": [
            {
              "id": "string", // Must match template placeholders! Examples: "d20_roll", "proficiency", "attack_stat", "weapon_damage"
              "name": "string", // Human-readable name like "Attack Stat" or "Slashing Damage"
              "type": "DAMAGE | HEALING | GREAT_WEAPON_FIGHTING | ARMOR_CLASS | ATTACK_STAT | MAGIC_BONUS | D20_ROLL | PROFICIENCY | ELEMENTAL_ADEPT | GREAT_WEAPON_MASTER | SHARPSHOOTER | CHARGES",
              "properties": {
                DAMAGE: { "dice": "1d8+2" | "1d4+1, 1d4+1, 1d4+1", "damageType": "slashing|fire|...",
                          "slotScaling": { "perSlotDice": "1d8", "separateRoll": false },
                          "levelScaling": [{ "level": 5, "addDice": "1d8" } | { "level": 11, "addCount": 1, "separateRoll": true }] }
                HEALING: { "healAmount": "2d4+2" }
                ARMOR_CLASS: { "acValue": 15, "maxDexBonus": 2 }
                ATTACK_STAT: { "attackStat": "str" }
                MAGIC_BONUS: { "bonus": 1 }
                STATIC_TEXT: { "text": "glows with magical light" }
                CONDITIONAL_EFFECT: { "condition": "on critical hit", "effect": "target catches fire" }
                D20_ROLL: { "dice": "1d20" }
                  "shieldAllowed": true,
                  "isMainArmor": true  // true = base AC formula candidate; false = flat AC bonus that stacks
                }
                CHARGES: { "label": "Uses", "resetCondition": "long_rest", "mode": "fixed", "max": 3 }
              },
              "isSystemEffect": "boolean", // true for ARMOR_CLASS only; these don't appear in preview but affect mechanics
              "order": "number" // for ordering in display (1, 2, 3...)
            }
          ]
        }
      }
    ],

    "spells": [
      {
        "id_suggestion": "string",
        "name": "string",
        "type": "SPELL | ABILITY",
        "description": "string", // 100 characters max
        "level": "number", // base spell level; 0 for cantrips; -1 for passive ABILITY features
        "isPassive": "boolean", // passive spells have no cast button
        "castType": "attack_roll | save_throw | utility | null", // absent or null for passive
        "template": "string", // Template like "{{name}} deals {{fire_damage}} to targets within {{range}}"
        "effects": [
          {
            "id": "string", // Must match template placeholders
            "name": "string",
            "type": "DAMAGE | HEALING | STATIC_TEXT | CONDITIONAL_EFFECT | ATTACK_STAT | MAGIC_BONUS | PROFICIENCY | SAVE_THROW | D20_ROLL | GREAT_WEAPON_FIGHTING | ELEMENTAL_ADEPT | GREAT_WEAPON_MASTER | SHARPSHOOTER | CHARGES",
            "properties": {
              DAMAGE: { "dice": "1d10" | "1d4+1, 1d4+1, 1d4+1", "damageType": "fire",
                        "slotScaling": { "perSlotDice": "1d10", "separateRoll": false },
                        "levelScaling": [{ "level": 5, "addDice": "1d10" } | { "level": 11, "addCount": 1, "separateRoll": true }] }
              HEALING: { "healAmount": "2d4+2", "slotScaling": { "perSlotDice": "1d4" }, "levelScaling": [{ "level": 5, "addDice": "1d4" }] }
              SAVE_THROW: { "dc": 13, "saveAbility": "dex" }
              ATTACK_STAT: { "attackStat": "int" }
              MAGIC_BONUS: { "bonus": 1 }
              D20_ROLL: { "dice": "1d20" }
              CHARGES: { "label": "Ki Points", "resetCondition": "short_rest", "mode": "linear", "baseAtLevel1": 1, "perLevel": 1 }
            },
            "isSystemEffect": "boolean", // true for none in spells; all effects render unless explicitly system-only
            "order": "number"
          }
        ]
      }
    ]
  },

}

Represent passive features as spells entries (type: "ABILITY", isPassive: true, level: -1, no castType); mirror mechanical impacts in skills/abilities; add nuances to notes.
 add a passive spell for spellcasters to track spell slots; rage for barbarians; ki for monks, lay on hands for paladins, etc. Racial/class abilities should get charges too if they have a cooldown.

**FINAL INSTRUCTION: Use the effect system for ALL items and spells. Each effect is modular and reusable. The template string determines how the item appears to players, and effect IDs must match placeholders exactly.**
""");
        
        // Strict constraints to reduce verbosity and runaway fields
        prompt.append("""
CONSTRAINTS (STRICT):

- For each loot/spell/item:
  - name: ≤ 40 chars, single line, no meta/policy/prose.
  - id_suggestion: ≤ 80 chars, snake_case or kebab-case, [a-z0-9_-] only.
  - description: ≤ 200 chars, no meta/policy/prose.
  - template: ≤ 240 chars, use {{effectId}} placeholders only, no meta/policy/prose.
- Do not output explanations or justifications anywhere.
- Logs:
  - hpLog, expLog, currencyLog: keep 5 newest lines; each line concise (≤ 140 chars).
  - chargesLog: keep 10 newest lines; each line concise (≤ 140 chars).
If a field would exceed its limit, shorten it and continue; never add meta text.
""");
        
        return prompt.toString();
    }

    

    // Deterministic JSON repair call (temperature = 0)
    public String callJsonRepair(String invalidJson, String parseError) {
        log.info("Attempting deterministic JSON repair (temp=0)");
        if (!isApiKeyConfigured()) {
            log.warn("Gemini API key not configured, skipping repair");
            return invalidJson;
        }
        try {
            String systemPrompt = "You are a strict JSON fixer. Respond ONLY with a valid JSON object that adheres to prior schema rules. No prose, no code fences.";
            String userPrompt = "The following JSON failed to parse. Fix it without changing intended data.\nParse error: " + parseError + "\n---\n" + invalidJson;
            return callGeminiAPIWithTemperature(systemPrompt, userPrompt, 0.0);
        } catch (Exception e) {
            log.error("Error during JSON repair call", e);
            return invalidJson;
        }
    }
    
    // Dynamic user prompt for D&D chat (changes with each request) 
    private String buildChatUserPrompt(List<ChatMessage> messages) {
        StringBuilder prompt = new StringBuilder();
        
        // Limit to last N messages to keep prompt size manageable for caching
        int maxMessages = 10; // Keep last 10 messages (~6000 tokens max)
        List<ChatMessage> recentMessages = messages.size() > maxMessages 
            ? messages.subList(messages.size() - maxMessages, messages.size())
            : messages;
        
        log.debug("Building user prompt with {} messages (limited from {} total)", 
                 recentMessages.size(), messages.size());
        
        prompt.append("Recent messages history:\n");
        for (ChatMessage message : recentMessages) {
            prompt.append(message.getRole()).append(": ").append(message.getContent()).append("\n");
        }
        
        return prompt.toString();
    }
    
    // Cached system prompt for summary (static content)
    private String buildSummarySystemPrompt() {
        return """
You are a Story Archivist for a text-based RPG. Create a factual, concise summary of game events based on the provided history. Focus strictly on narrative significant events, character choices with lasting consequences, and the progression of major plotlines.

CRITICAL OUTPUT REQUIREMENT:
Your entire response MUST be a single JSON object. Do NOT use markdown code fences or add any text outside the JSON.
The first character must be '{' and the last must be '}'. All keys and string values must use double quotes.

Exact format:
{"summery": {"adventureHistory": "...", "keyRelationships": "...", "importantDecisions": "..."}}

CONSTRAINTS (STRICT):
- Keep text concise and factual. No meta/policy/prose.
- Individual fields should be brief; avoid long lists.
""";
    }
    
    // Dynamic user prompt for summary (changes with each request)
    private String buildSummaryUserPrompt(List<ChatMessage> messages) {
        StringBuilder prompt = new StringBuilder();
        
        prompt.append("Messages to summarize:\n");
        for (ChatMessage message : messages) {
            prompt.append(message.getRole()).append(": ").append(message.getContent()).append("\n");
        }
        
        return prompt.toString();
    }
    
    private String getFallbackChatResponse() {
        return """
            {
                "message": "⚠️ Connection error with the DM. Please try again later.",
                "playerCard": null
            }
            """;
    }
    
    private String getFallbackSummaryResponse() {
        return """
            {
                "summery": {
                    "adventureHistory": "⚠️ Connection error with the DM - summary unavailable.",
                    "keyRelationships": "⚠️ DM unavailable for relationship analysis.",
                    "importantDecisions": "⚠️ DM unavailable for decision analysis."
                }
            }
            """;
    }
    
    // Track cache performance metrics over multiple requests
    private void logCachePerformanceMetrics(int cachedTokens, int promptTokens, int totalTokens) {
        if (cachedTokens > 0) {
            if (promptTokens > 0) {
                double cacheHitRate = ((double) cachedTokens / (double) promptTokens) * 100.0d;
                // Use SLF4J style placeholders instead of printf formatting
                log.info("📊 Cache Performance: {}% of prompt tokens served from cache", String.format("%.1f", cacheHitRate));

                if (cacheHitRate > 80) {
                    log.info("🚀 Excellent cache performance! System prompt fully cached.");
                } else if (cacheHitRate > 50) {
                    log.info("✅ Good cache performance. Partial system prompt cached.");
                } else {
                    log.info("⚠️ Low cache hit rate. Check if system prompts are consistent.");
                }
            } else {
                log.warn("📊 Cache Performance: promptTokenCount is zero/unavailable; cachedTokens={}", cachedTokens);
            }
        } else {
            log.info("📊 Cache Performance: First request or cache miss for this prompt");
            log.info("💡 Next identical system prompt should hit cache and save ~75% on system tokens");
        }
    }
    
    // Estimate token count (rough approximation: ~4 chars per token)
    private int estimateTokens(String text) {
        return Math.round(text.length() / 4.0f);
    }

    private void dumpResponseBodyForDebug(String responseBody, String reasonTag) {
        try {
            String dirName = "logs";
            Path dir = Paths.get(dirName);
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            String ts = java.time.ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String fileName = String.format("gemini_response_%s_%s.json", reasonTag, ts);
            Path out = dir.resolve(fileName);
            Files.writeString(out, responseBody);
            int len = responseBody == null ? 0 : responseBody.length();
            log.warn("Dumped Gemini raw response to {} ({} chars)", out.toAbsolutePath(), len);
        } catch (Exception e) {
            log.warn("Failed to dump Gemini raw response: {}", e.toString());
        }
    }

    private void dumpRequestBodyForDebug(String requestBody, String reasonTag) {
        try {
            String dirName = "logs";
            Path dir = Paths.get(dirName);
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            String ts = java.time.ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String fileName = String.format("gemini_request_%s_%s.json", reasonTag, ts);
            Path out = dir.resolve(fileName);
            Files.writeString(out, requestBody);
            int len = requestBody == null ? 0 : requestBody.length();
            log.warn("Dumped Gemini request payload to {} ({} chars)", out.toAbsolutePath(), len);
        } catch (Exception e) {
            log.warn("Failed to dump Gemini request payload: {}", e.toString());
        }
    }

    private void dumpAgentPrompts(String sessionId, TokenUsageService.Agent agent, String cacheMode, String systemPrompt, String userPrompt, String cachedContentName) {
        try {
            String dirName = "logs";
            Path dir = Paths.get(dirName);
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            String ts = java.time.ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String safeAgent = agent == null ? "UNKNOWN" : agent.name();
            String fileName = String.format("agent_prompts_%s_%s_%s.json", safeAgent.toLowerCase(), sessionId, ts);
            Path out = dir.resolve(fileName);

            var root = objectMapper.createObjectNode();
            root.put("sessionId", sessionId);
            root.put("agent", safeAgent);
            root.put("cacheMode", cacheMode);
            if (cachedContentName != null) root.put("cachedContentName", cachedContentName);
            root.put("systemPromptLength", systemPrompt == null ? 0 : systemPrompt.length());
            root.put("userPromptLength", userPrompt == null ? 0 : userPrompt.length());
            root.put("timestamp", ts);

            root.put("systemPrompt", systemPrompt == null ? "" : systemPrompt);
            root.put("userPrompt", userPrompt == null ? "" : userPrompt);

            String json = objectMapper.writeValueAsString(root);
            Files.writeString(out, json);
            log.info("Dumped {} agent prompts to {} (sys:{} chars, user:{} chars)", safeAgent, out.toAbsolutePath(), systemPrompt == null ? 0 : systemPrompt.length(), userPrompt == null ? 0 : userPrompt.length());
        } catch (Exception e) {
            log.warn("Failed to dump agent prompts: {}", e.toString());
        }
    }

    // ===== Explicit cache helpers =====
    private boolean verifyCachedContentExists(String cachedName) {
        try {
            String url = "https://generativelanguage.googleapis.com/v1beta/" + cachedName + "?key=" + geminiConfig.getKey();
            Request request = new Request.Builder()
                    .url(url)
                    .get()
                    .addHeader("Content-Type", "application/json")
                    .build();
            try (Response response = okHttpClient.newCall(request).execute()) {
                int code = response.code();
                return code >= 200 && code < 300;
            }
        } catch (Exception e) {
            log.debug("Failed to verify cached content existence for {}: {}", cachedName, e.toString());
            return false;
        }
    }
    private String ensureGlobalCompositeCache(String sessionId, String compositeText) throws IOException, NoSuchAlgorithmException {
        String fingerprint = sha256Hex(compositeText);
        long now = System.currentTimeMillis();
        CachedEntry entry = globalCacheByHash.get(fingerprint);
        if (entry != null && entry.expiresAtMillis > now) {
            if (entry.cooldownUntilMillis == null || now >= entry.cooldownUntilMillis) {
                // Verify it still exists on provider side on every reuse
                if (entry.cachedName != null && !entry.cachedName.isEmpty() && verifyCachedContentExists(entry.cachedName)) {
                    log.info("Reusing explicit cache by hash: {} -> {}", fingerprint.substring(0, 8), entry.cachedName);
                    return entry.cachedName;
                }
                log.warn("Cached content missing remotely for hash {}, recreating", fingerprint.substring(0, 8));
            } else {
                log.warn("Cache create cooldown active for hash {} until {}", fingerprint.substring(0, 8), Instant.ofEpochMilli(entry.cooldownUntilMillis));
                return entry.cachedName;
            }
        }

        // Create or refresh with backoff and cooldown
        String displayName = "dm-cache-" + fingerprint.substring(0, 8);
        int ttlSeconds = (int) CACHE_TTL_SECONDS;
        CreateResult created = createCachedContentResourceWithBackoff(displayName, compositeText, ttlSeconds, fingerprint, entry);
        if (created != null && created.name != null && !created.name.isEmpty()) {
            long expiresAt = now + (ttlSeconds * 1000L) - SAFETY_MARGIN_MILLIS;
            globalCacheByHash.put(fingerprint, new CachedEntry(created.name, expiresAt, null));
            log.info("Created/updated explicit cache {} for hash {} (expires ~{})", created.name, fingerprint.substring(0, 8), Instant.ofEpochMilli(expiresAt));
            // Record tokens "paid for" ONLY when a new cache was created/refreshed now (not for reuse).
            if (created.createdNew) {
                try {
                    int estimatedTokens = estimateTokens(compositeText);
                    tokenUsageService.recordExplicitCacheCreation(sessionId, estimatedTokens);
                } catch (Exception e) {
                    log.debug("Failed to record explicit cache creation tokens: {}", e.toString());
                }
            }
            return created.name;
        }
        return entry != null ? entry.cachedName : null;
    }

    private static final class CreateResult { final String name; final boolean createdNew; CreateResult(String name, boolean createdNew){ this.name = name; this.createdNew = createdNew; } }

    private CreateResult createCachedContentResourceWithBackoff(String displayName, String text, int ttlSeconds, String hash, CachedEntry priorEntry) throws IOException {
        String createUrl = "https://generativelanguage.googleapis.com/v1beta/cachedContents?key=" + geminiConfig.getKey();
        int maxAttempts = 5;
        long baseMs = 1000;
        long maxMs = 60000;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            var body = objectMapper.createObjectNode();
            body.put("model", "models/gemini-2.5-flash");
            body.put("displayName", displayName);
            body.put("ttl", ttlSeconds + "s");
            var contents = objectMapper.createArrayNode();
            var content = objectMapper.createObjectNode();
            content.put("role", "user");

            // Build parts from chunks and log attempt metadata
            var parts = objectMapper.createArrayNode();
            java.util.List<String> chunks = chunkText(text, 7000);
            log.info("cachedContents create attempt {}/{} for displayName={} ttl={}s parts={} textLength={}",
                    attempt, maxAttempts, displayName, ttlSeconds, chunks.size(), (text == null ? 0 : text.length()));
            for (String chunk : chunks) {
                var part = objectMapper.createObjectNode();
                part.put("text", chunk);
                parts.add(part);
            }
            content.set("parts", parts);
            contents.add(content);
            body.set("contents", contents);

            String requestBody = objectMapper.writeValueAsString(body);
            log.debug("cachedContents request payload length: {}", requestBody.length());
            Request request = new Request.Builder()
                    .url(createUrl)
                    .post(RequestBody.create(requestBody, MediaType.parse("application/json")))
                    .addHeader("Content-Type", "application/json")
                    .build();
            try (Response response = okHttpClient.newCall(request).execute()) {
                int code = response.code();
                String respBody = response.body() != null ? response.body().string() : "";
                if (code >= 200 && code < 300) {
                    log.info("cachedContents create attempt {}/{} succeeded with HTTP {}", attempt, maxAttempts, code);
                    JsonNode json = objectMapper.readTree(respBody);
                    String name = json.path("name").asText("");
                    if (name == null || name.isEmpty()) {
                        log.error("cachedContent create returned no name: {}", respBody);
                        return null;
                    }
                    return new CreateResult(name, true);
                }
                if (code == 409) { // AlreadyExists
                    log.warn("cachedContents create returned 409 AlreadyExists for hash {}", hash.substring(0, 8));
                    if (priorEntry != null && priorEntry.cachedName != null) {
                        return new CreateResult(priorEntry.cachedName, false);
                    }
                }
                if (code == 429 || code >= 500) {
                    long retryAfterMs = parseRetryAfterMillis(response);
                    long backoff = retryAfterMs > 0 ? retryAfterMs : computeBackoffDelay(baseMs, attempt, maxMs);
                    String retryAfterHeader = response.header("Retry-After");
                    String bodySnippet = respBody.length() > 500 ? respBody.substring(0, 500) + "..." : respBody;
                    log.warn("cachedContents create attempt {}/{} received HTTP {}. Retry-After: {}. Backoff: {} ms. Body: {}",
                            attempt, maxAttempts, code, retryAfterHeader, backoff, bodySnippet);
                    setCooldown(hash, backoff);
                    sleepSilently(backoff);
                    continue;
                }
                log.error("Failed to create cachedContent ({}): {}", code, respBody);
                return null;
            } catch (IOException ioe) {
                long backoff = computeBackoffDelay(baseMs, attempt, maxMs);
                log.warn("cachedContents create attempt {}/{} failed with {}: {}. Backoff: {} ms",
                        attempt, maxAttempts, ioe.getClass().getSimpleName(), ioe.getMessage(), backoff);
                setCooldown(hash, backoff);
                sleepSilently(backoff);
            }
        }
        return null;
    }

    private void setCooldown(String hash, long delayMs) {
        long until = System.currentTimeMillis() + delayMs;
        globalCacheByHash.compute(hash, (h, existing) -> {
            if (existing == null) return new CachedEntry(null, 0L, until);
            return existing.withCooldown(until);
        });
    }

    private long parseRetryAfterMillis(Response response) {
        String ra = response.header("Retry-After");
        if (ra == null) return 0L;
        try {
            long seconds = Long.parseLong(ra.trim());
            return seconds * 1000L;
        } catch (NumberFormatException nfe) {
            try {
                Instant when = Instant.parse(ra.trim());
                long diff = Duration.between(Instant.now(), when).toMillis();
                return Math.max(0L, diff);
            } catch (Exception ignored) {
                return 0L;
            }
        }
    }

    private long computeBackoffDelay(long baseMs, int attempt, long maxMs) {
        long exp = (long) (baseMs * Math.pow(2, attempt - 1));
        long jitter = (long) (exp * 0.2 * (ThreadLocalRandom.current().nextDouble() * 2 - 1));
        long withJitter = exp + jitter;
        return Math.min(Math.max(withJitter, baseMs), maxMs);
    }

    private void sleepSilently(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
    }

    private List<String> chunkText(String text, int maxChunkSize) {
        List<String> chunks = new ArrayList<>();
        if (text == null) return chunks;
        int len = text.length();
        for (int i = 0; i < len; i += maxChunkSize) {
            int end = Math.min(len, i + maxChunkSize);
            chunks.add(text.substring(i, end));
        }
        return chunks;
    }

    private String sha256Hex(String input) throws NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}