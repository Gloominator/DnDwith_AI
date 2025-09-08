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

@Service
@Slf4j
@RequiredArgsConstructor
public class AIService {
    
    private final GeminiConfig geminiConfig;
    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    
    // Explicit cache tracking (per-session composite of DM rules + JSON rules + preferences)
    private final Map<String, String> sessionCacheNameById = new ConcurrentHashMap<>();
    private final Map<String, String> sessionCacheFingerprintById = new ConcurrentHashMap<>();
    
    public String callChatAI(List<ChatMessage> messages, String sessionId, String cachedPreferences) {
        log.info("Calling Gemini AI for chat with {} messages, sessionId: {}", messages.size(), sessionId);
        
        if (!isApiKeyConfigured()) {
            log.warn("Gemini API key not configured, returning error message");
            return getFallbackChatResponse();
        }
        
        try {
            String userPrompt = buildChatUserPrompt(messages);
            
            // Try explicit caching first (composite cache: DM rules + JSON rules + preferences)
            try {
                String cacheName = ensureSessionCompositeCache(sessionId, cachedPreferences);
                if (cacheName != null && !cacheName.isEmpty()) {
                    String geminiResponse = callGeminiAPIWithCache(cacheName, userPrompt);
                    return geminiResponse;
                }
                log.warn("Explicit cache unavailable, falling back to implicit caching path");
            } catch (Exception ex) {
                log.error("Failed to use explicit cache, falling back to implicit caching path", ex);
            }
            
            // Fallback to implicit caching with systemInstruction
            String systemPrompt = buildChatSystemPrompt(cachedPreferences);
            String geminiResponse = callGeminiAPIForChat(systemPrompt, userPrompt);
            
            // The response should already be a valid JSON string from Gemini
            return geminiResponse;
            
        } catch (Exception e) {
            log.error("Error calling Gemini API for chat", e);
            return getFallbackChatResponse();
        }
    }
    
    public String callSummarizeAI(List<ChatMessage> messages) {
        log.info("Calling Gemini AI for summary with {} messages", messages.size());
        
        if (!isApiKeyConfigured()) {
            log.warn("Gemini API key not configured, returning error message");
            return getFallbackSummaryResponse();
        }
        
        try {
            String systemPrompt = buildSummarySystemPrompt();
            String userPrompt = buildSummaryUserPrompt(messages);
            String geminiResponse = callGeminiAPIForSummary(systemPrompt, userPrompt);
            
            return geminiResponse;
            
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
    
    private String callGeminiAPI(String systemPrompt, String userPrompt) throws IOException {
        String requestBody = buildGeminiRequestBody(systemPrompt, userPrompt);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();
        
        log.info("=== GEMINI API CALL DEBUG ===");
        log.info("API URL: {}", geminiConfig.getUrl());
        log.info("Request body length: {}", requestBody.length());
        log.info("System prompt length: {} chars (cacheable)", systemPrompt.length());
        log.info("User prompt length: {} chars (dynamic)", userPrompt.length());
        log.info("Estimated system prompt tokens: ~{}", estimateTokens(systemPrompt));
        log.info("Estimated user prompt tokens: ~{}", estimateTokens(userPrompt));
        
        Request request = new Request.Builder()
                .url(fullUrl)
                .post(RequestBody.create(requestBody, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .build();
        
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Unexpected response code: " + response);
            }
            
            String responseBody = response.body().string();
            String extractedContent = extractContentFromGeminiResponse(responseBody);
            
            // If extraction returns null (e.g., due to MAX_TOKENS), throw exception to trigger fallback
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            
            return extractedContent;
        }
    }

    private String callGeminiAPIForChat(String systemPrompt, String userPrompt) throws IOException {
        String requestBody = buildGeminiRequestBodyWithChatSchema(systemPrompt, userPrompt, 0.8);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

        log.info("=== GEMINI API CALL DEBUG ===");
        log.info("API URL: {}", geminiConfig.getUrl());
        log.info("Request body length: {}", requestBody.length());
        log.info("System prompt length: {} chars (cacheable)", systemPrompt.length());
        log.info("User prompt length: {} chars (dynamic)", userPrompt.length());
        log.info("Estimated system prompt tokens: ~{}", estimateTokens(systemPrompt));
        log.info("Estimated user prompt tokens: ~{}", estimateTokens(userPrompt));

        Request request = new Request.Builder()
                .url(fullUrl)
                .post(RequestBody.create(requestBody, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Unexpected response code: " + response);
            }

            String responseBody = response.body().string();
            String extractedContent = extractContentFromGeminiResponse(responseBody);
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        }
    }

    private String callGeminiAPIForSummary(String systemPrompt, String userPrompt) throws IOException {
        String requestBody = buildGeminiRequestBodyWithSummarySchema(systemPrompt, userPrompt);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();

        log.info("=== GEMINI API CALL DEBUG ===");
        log.info("API URL: {}", geminiConfig.getUrl());
        log.info("Request body length: {}", requestBody.length());
        log.info("System prompt length: {} chars (cacheable)", systemPrompt.length());
        log.info("User prompt length: {} chars (dynamic)", userPrompt.length());
        log.info("Estimated system prompt tokens: ~{}", estimateTokens(systemPrompt));
        log.info("Estimated user prompt tokens: ~{}", estimateTokens(userPrompt));

        Request request = new Request.Builder()
                .url(fullUrl)
                .post(RequestBody.create(requestBody, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Unexpected response code: " + response);
            }

            String responseBody = response.body().string();
            String extractedContent = extractContentFromGeminiResponse(responseBody);
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        }
    }

    private String callGeminiAPIWithCache(String cachedContentName, String userPrompt) throws IOException {
        String requestBody = buildGeminiRequestBodyWithCache(cachedContentName, userPrompt);
        String fullUrl = geminiConfig.getUrl() + "?key=" + geminiConfig.getKey();
        
        log.info("=== GEMINI API CALL DEBUG (EXPLICIT CACHE) ===");
        log.info("API URL: {}", geminiConfig.getUrl());
        log.info("Request body length: {}", requestBody.length());
        log.info("Using cachedContent: {}", cachedContentName);
        log.info("User prompt length: {} chars (dynamic)", userPrompt.length());
        log.info("Estimated user prompt tokens: ~{}", estimateTokens(userPrompt));
        
        Request request = new Request.Builder()
                .url(fullUrl)
                .post(RequestBody.create(requestBody, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .build();
        
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("Unexpected response code: " + response);
            }
            String responseBody = response.body().string();
            String extractedContent = extractContentFromGeminiResponse(responseBody);
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        }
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

            String responseBody = response.body().string();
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
        generationConfig.put("maxOutputTokens", 16000); // Increased for rich D&D storytelling (+4000 from 12000)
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
        generationConfig.put("maxOutputTokens", 16000);
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    private String buildGeminiRequestBodyWithChatSchema(String systemPrompt, String userPrompt, double temperature) throws JsonProcessingException {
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
        generationConfig.put("maxOutputTokens", 16000);
        generationConfig.put("response_mime_type", "application/json");
        generationConfig.set("response_schema", buildChatResponseSchema());
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }
    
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
        generationConfig.put("maxOutputTokens", 16000);
        generationConfig.put("response_mime_type", "application/json");
        generationConfig.set("response_schema", buildChatResponseSchema());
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
        generationConfig.put("maxOutputTokens", 4000);
        generationConfig.put("response_mime_type", "application/json");
        generationConfig.set("response_schema", buildSummaryResponseSchema());
        requestBody.set("generationConfig", generationConfig);

        return objectMapper.writeValueAsString(requestBody);
    }

    private JsonNode buildChatResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");
        schema.put("additionalProperties", false);

        var required = objectMapper.createArrayNode();
        required.add("message");
        schema.set("required", required);

        var properties = objectMapper.createObjectNode();

        var message = objectMapper.createObjectNode();
        message.put("type", "STRING");
        properties.set("message", message);

        var playerCard = objectMapper.createObjectNode();
        playerCard.put("type", "OBJECT");
        playerCard.put("additionalProperties", false);

        var pcProps = objectMapper.createObjectNode();

        var hp = objectMapper.createObjectNode();
        hp.put("type", "OBJECT");
        hp.put("additionalProperties", false);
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
        var skillsAp = objectMapper.createObjectNode();
        skillsAp.put("type", "NUMBER");
        skills.set("additionalProperties", skillsAp);
        pcProps.set("skills", skills);

        var abilities = objectMapper.createObjectNode();
        abilities.put("type", "OBJECT");
        abilities.put("additionalProperties", false);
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
        loot.set("items", lootItems);
        pcProps.set("loot", loot);

        var spells = objectMapper.createObjectNode();
        spells.put("type", "ARRAY");
        var spellItems = objectMapper.createObjectNode();
        spellItems.put("type", "OBJECT");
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
        schema.put("additionalProperties", false);

        var properties = objectMapper.createObjectNode();
        var summery = objectMapper.createObjectNode();
        summery.put("type", "OBJECT");
        summery.put("additionalProperties", false);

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
    
    private String extractContentFromGeminiResponse(String responseBody) throws JsonProcessingException {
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
                // Actual cached tokens detected
                int uncachedPromptTokens = promptTokenCount - cachedContentTokenCount;
                double actualSavings = cachedContentTokenCount * 0.75; // 75% discount on cached tokens
                double fullCostWouldBe = totalTokenCount + actualSavings;
                double savingsPercentage = (actualSavings / fullCostWouldBe) * 100;
                
                log.info("✅ CACHE HIT DETECTED!");
                log.info("Cached tokens: {} (75% discount applied)", cachedContentTokenCount);
                log.info("Uncached prompt tokens: {}", uncachedPromptTokens);
                log.info("Actual savings: %.1f tokens (%.1f%% of total cost)", actualSavings, savingsPercentage);
                log.info("Cost without cache: %.1f tokens vs Current cost: {} tokens", fullCostWouldBe, totalTokenCount);
            } else {
                // No cache detected - estimate what could be cached
                log.info("❌ NO CACHE DETECTED");
                
                // Estimate system prompt size (our system prompts are ~1800-2000 tokens)
                int estimatedSystemTokens = Math.min(promptTokenCount, 2000);
                double potentialSavings = estimatedSystemTokens * 0.75;
                
                log.info("Estimated system prompt tokens: {} (could be cached)", estimatedSystemTokens);
                log.info("Potential savings with caching: %.1f tokens", potentialSavings);
                log.info("💡 TIP: Identical system prompts should auto-cache on subsequent requests");
            }
            
            // Track cache performance over time
            logCachePerformanceMetrics(cachedContentTokenCount, promptTokenCount, totalTokenCount);
            
        } else {
            log.debug("No token usage metadata found in response");
        }
        
        JsonNode candidates = responseJson.get("candidates");
        
        if (candidates != null && candidates.isArray() && candidates.size() > 0) {
            JsonNode firstCandidate = candidates.get(0);
            
            // Check for finish reason that might indicate truncation
            JsonNode finishReason = firstCandidate.get("finishReason");
            if (finishReason != null) {
                String reason = finishReason.asText();
                log.debug("Gemini finish reason: {}", reason);
                if ("MAX_TOKENS".equals(reason)) {
                    log.warn("Gemini response was truncated due to token limit - returning fallback");
                    // When MAX_TOKENS is hit, Gemini often returns empty content
                    // Return null so the calling method can use its fallback response
                    return null;
                }
            }
            
            JsonNode content = firstCandidate.get("content");
            if (content != null) {
                JsonNode parts = content.get("parts");
                if (parts != null && parts.isArray() && parts.size() > 0) {
                    JsonNode firstPart = parts.get(0);
                    JsonNode text = firstPart.get("text");
                    if (text != null) {
                        String extractedText = text.asText().trim();
                        log.debug("Extracted text length: {}", extractedText.length());
                        log.debug("Extracted text starts with: {}", extractedText.substring(0, Math.min(50, extractedText.length())));
                        log.debug("Extracted text ends with: {}", extractedText.substring(Math.max(0, extractedText.length() - 50)));
                        return extractedText;
                    }
                } else {
                    log.warn("Gemini response content has no parts - likely truncated");
                }
            } else {
                log.warn("Gemini response has no content - likely truncated");
            }
        }
        
        log.error("Failed to extract content from Gemini response: {}", responseBody);
        return null; // Return null instead of throwing exception
    }
    
    // Cached system prompt for D&D chat (static content) with optional cached player preferences
    private String buildChatSystemPrompt(String cachedPreferences) {
        StringBuilder prompt = new StringBuilder();
        
        prompt.append("You are a Dungeon Master (DM) for a text-based fantasy role-playing game. ");
        prompt.append("Your primary goal is to create an immersive and engaging experience. ");
        prompt.append("Don't break character unless requested. ");
        prompt.append("Drive the story forward. \n\n");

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
Your entire response MUST be a single, stringified JSON object.
This means your output is a plain string that starts with `{` and end with `}` ready to be parsed by a JSON parser.
- NO MARKDOWN OR EXTRA TEXT: Do NOT wrap the JSON string in markdown blocks (like ```json) Do NOT add any text, comments, or explanations before or after the JSON string.
VALIDATION: The first character of your output must be `{` and the last must be `}` All property names and string values inside the JSON MUST be enclosed in double quotes.
CRITICAL OUTPUT REQUIREMENT:
Your entire response MUST be a single, stringified JSON object ready to be parsed.
- Your output must start with "{" and end with "}".
- Do not wrap the JSON in markdown blocks or add any text outside the JSON object.
- All property names and string values inside the JSON MUST be enclosed in double quotes.

JSON SCHEMA:
You MUST adhere strictly to the schema below. Pay close attention to the new 'effects' system for both loot and spells.

To determine if the inventory (playerCard.loot) or spellbook (playerCard.spells) state needs modification, you will analyze ONLY TWO MESSAGES:
the very last "user message" and your own "assistant" message that immediately precedes it.
IGNORE ALL OLDER MESSAGES for inventory (playerCard.loot) or spellbook (playerCard.spells) changes. Any requests or events from before the last two messages are considered
COMPLETED for modifying inventory (playerCard.loot) or spellbook (playerCard.spells). Use them for narrative context only.
- If a field did not change this turn, omit it from playerCard.
- If a field changed, include it with the updated value. For collections like loot/spells, include the complete updated array for that field when it changes.
- Before changing currency,hp,exp you MUST check the corresponding log fields and reconsider if they make sense narratively or hallucinations?
- When changing currency, hp, or exp, you MUST update the corresponding log fields. 5 entries in one log field only, newest-first, line separated.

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
- Features: use type "ABILITY", isPassive=true, level -1, omit castType. Combat spells must set isPassive=false and castType "attack_roll" or "save_throw"; use "utility" only for non-combat effects.
- Ability keys and damage types are lowercase everywhere.
- If a DAMAGE effect has a damageType, do not write the word "damage" in the template; the UI appends it once in chat.

{
  "playerCard": {
    "hp": { "current": "number", "maximum": "number" },
    "hpLog": "string",
    "currency": "number",
    "currencyLog": "string",
    "chargesLog": "string",
    "name": "string",
    "race": "string",
    "class": "string",
    "level": "number",
    "exp": "number",
    "expLog": "string",
    "skills": { ... },
    "abilities": { "str": "number", "dex": "number", "con": "number", "int": "number", "wis": "number", "cha": "number" },
    "notes": "string",
    "isUpdated": "boolean",
    "loot": [ { ... effect schema as above ... } ],
    "spells": [ { ... effect schema as above ... } ]
  },
  "message": "string"
}

FINAL INSTRUCTION: Use the effect system for ALL items and spells. Each effect is modular and reusable. The template string determines how the item appears to players, and effect IDs must match placeholders exactly.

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
        StringBuilder prompt = new StringBuilder();
        
        prompt.append("You are a Story Archivist for a text-based RPG. ");
        prompt.append("Create a factual, concise summary of game events based on the provided history. ");
        prompt.append("Focus strictly on narrative significant events, character choices with lasting consequences, and the progression of major plotlines.\n\n");
        
        prompt.append("CRITICAL OUTPUT REQUIREMENT:\n");
        prompt.append("Your entire response MUST be a single JSON object. Do NOT use markdown code fences or add any text outside the JSON.\n");
        prompt.append("The first character must be '{' and the last must be '}'. All keys and string values must use double quotes.\n\n");
        prompt.append("Exact format:\n");
        prompt.append("{\"summery\": {\"adventureHistory\": \"...\", \"keyRelationships\": \"...\", \"importantDecisions\": \"...\"}}\n\n");
        
        return prompt.toString();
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
            double cacheHitRate = ((double) cachedTokens / promptTokens) * 100;
            log.info("📊 Cache Performance: %.1f%% of prompt tokens served from cache", cacheHitRate);
            
            if (cacheHitRate > 80) {
                log.info("🚀 Excellent cache performance! System prompt fully cached.");
            } else if (cacheHitRate > 50) {
                log.info("✅ Good cache performance. Partial system prompt cached.");
            } else {
                log.info("⚠️ Low cache hit rate. Check if system prompts are consistent.");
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

    // ===== Explicit cache helpers =====
    private String ensureSessionCompositeCache(String sessionId, String cachedPreferences) throws IOException, NoSuchAlgorithmException {
        String compositeText = buildChatSystemPrompt(cachedPreferences);
        String fingerprint = sha256Hex(compositeText);
        String existingFp = sessionCacheFingerprintById.get(sessionId);
        String existingName = sessionCacheNameById.get(sessionId);
        if (existingName != null && existingFp != null && existingFp.equals(fingerprint)) {
            log.info("Reusing explicit cache for session {}: {}", sessionId, existingName);
            return existingName;
        }
        String createdName = createCachedContentResource(sessionId, compositeText, 24 * 60 * 60); // 24h TTL
        if (createdName != null && !createdName.isEmpty()) {
            sessionCacheNameById.put(sessionId, createdName);
            sessionCacheFingerprintById.put(sessionId, fingerprint);
            log.info("Created/updated explicit cache for session {}: {}", sessionId, createdName);
            return createdName;
        }
        return null;
    }

    private String createCachedContentResource(String sessionId, String text, int ttlSeconds) throws IOException {
        String modelName = "models/gemini-2.5-flash"; // Align with configured URL
        String displayName = "dm-session-" + sessionId;
        var body = objectMapper.createObjectNode();
        body.put("model", modelName);
        body.put("displayName", displayName);
        body.put("ttl", ttlSeconds + "s");
        
        // contents: one role with multiple parts (chunked) to avoid per-part clipping
        var contents = objectMapper.createArrayNode();
        var content = objectMapper.createObjectNode();
        content.put("role", "user");
        var parts = objectMapper.createArrayNode();
        for (String chunk : chunkText(text, 7000)) {
            var part = objectMapper.createObjectNode();
            part.put("text", chunk);
            parts.add(part);
        }
        content.set("parts", parts);
        contents.add(content);
        body.set("contents", contents);
        
        String requestBody = objectMapper.writeValueAsString(body);
        String createUrl = "https://generativelanguage.googleapis.com/v1beta/cachedContents?key=" + geminiConfig.getKey();
        Request request = new Request.Builder()
                .url(createUrl)
                .post(RequestBody.create(requestBody, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .build();
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                log.error("Failed to create cachedContent: {}", response);
                return null;
            }
            String responseBody = response.body().string();
            JsonNode json = objectMapper.readTree(responseBody);
            String name = json.path("name").asText("");
            if (name == null || name.isEmpty()) {
                log.error("cachedContent create returned no name: {}", responseBody);
                return null;
            }
            return name; // e.g., cachedContents/abc123
        }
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