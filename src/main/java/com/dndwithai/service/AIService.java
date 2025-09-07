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
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class AIService {
    
    private final GeminiConfig geminiConfig;
    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    
    public String callChatAI(List<ChatMessage> messages, String sessionId) {
        log.info("Calling Gemini AI for chat with {} messages, sessionId: {}", messages.size(), sessionId);
        
        if (!isApiKeyConfigured()) {
            log.warn("Gemini API key not configured, returning error message");
            return getFallbackChatResponse();
        }
        
        try {
            String systemPrompt = buildChatSystemPrompt();
            String userPrompt = buildChatUserPrompt(messages);
            String geminiResponse = callGeminiAPI(systemPrompt, userPrompt);
            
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
            String geminiResponse = callGeminiAPI(systemPrompt, userPrompt);
            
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
    
    private String buildGeminiRequestBody(String systemPrompt, String userPrompt) throws JsonProcessingException {
        // Gemini API request format optimized for implicit caching
        // Keep static content (system prompts) first for better cache hits
        var requestBody = objectMapper.createObjectNode();
        var contents = objectMapper.createArrayNode();
        
        // System message (cached part)
        var systemContent = objectMapper.createObjectNode();
        var systemParts = objectMapper.createArrayNode();
        var systemPart = objectMapper.createObjectNode();
        systemPart.put("text", systemPrompt);
        systemParts.add(systemPart);
        systemContent.set("parts", systemParts);
        systemContent.put("role", "user"); // Gemini treats system as user role
        contents.add(systemContent);
        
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
        
        // Add generation config for better D&D responses
        var generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", 0.8);
        generationConfig.put("maxOutputTokens", 16000); // Increased for rich D&D storytelling (+4000 from 12000)
        requestBody.set("generationConfig", generationConfig);
        
        return objectMapper.writeValueAsString(requestBody);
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
    
    // Cached system prompt for D&D chat (static content)
    private String buildChatSystemPrompt() {
        StringBuilder prompt = new StringBuilder();
        
        prompt.append("You are a Dungeon Master (DM) for a text-based fantasy role-playing game. ");
        prompt.append("Your primary goal is to create an immersive and engaging experience. ");
        prompt.append("Describe the world, environments, and NPCs with rich detail. ");
        prompt.append("Never break character. Do not refer to yourself as an AI. ");
        prompt.append("Drive the story forward. Your tone is mysterious and epic.\n\n");
        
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
        
        prompt.append("CRITICAL OUTPUT REQUIREMENT: Your entire response MUST be a single, stringified JSON object. ");
        prompt.append("This means your output is a plain string that starts with { and ends with } ready to be parsed by a JSON parser. ");
        prompt.append("Do NOT wrap the JSON in markdown blocks. Do NOT add any text, comments, or explanations before or after the JSON string. ");
        prompt.append("IMPORTANT: Always complete your JSON structure properly. If you approach token limits, prioritize completing the JSON over adding more narrative details.\n");
        prompt.append("Respond with JSON format: {\"message\": \"your narrative response\", \"playerCard\": {...}}\n\n");
        
        return prompt.toString();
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
        
        prompt.append("CRITICAL: Your entire response MUST be a single JSON object with this exact format:\n");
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
}