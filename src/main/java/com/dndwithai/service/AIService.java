package com.dndwithai.service;

import com.dndwithai.config.GeminiConfig;
import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.fasterxml.jackson.databind.JsonNode;
import com.dndwithai.service.logging.AppLogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import com.dndwithai.service.llm.LlmRouter;
import com.dndwithai.service.llm.LlmClient;
import com.dndwithai.service.llm.LlmRequest;
import com.dndwithai.service.llm.LlmResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

@Service
@Slf4j
@RequiredArgsConstructor
public class AIService {
    
    private final GeminiConfig geminiConfig;
    // Transport and provider logic now handled by LLM adapters via LlmRouter
    private final ObjectMapper objectMapper;
    private final LlmRouter llmRouter;
    private final PromptLoader promptLoader;
    private final AppLogService appLogService;
    
    // Small helpers reused across request builders
    
    // Request shaping is now handled by provider adapters
    // Small helper to reduce repeated API call debug logging (removed unused detailed logger)
    
    // Explicit cache tracking (global by composite fingerprint)
    
    // Global explicit cache keyed by hash of composite text (constants + preferences)
    private static final long CACHE_TTL_SECONDS = 30 * 60; // 30m
    
    public String callSummarizeAI(String sessionId, List<ChatMessage> messages) {
        

        if (!isApiKeyConfigured()) {
            
            return getFallbackSummaryResponse();
        }

        try {
            String systemPrompt = buildSummarySystemPrompt();
            String userPrompt = buildSummaryUserPrompt(messages);
            

            String result = callGeminiAPIForSummary(sessionId, systemPrompt, userPrompt);
            

            return result;

        } catch (Exception e) {
            log.error("Error calling Gemini API for summary", e);
            return getFallbackSummaryResponse();
        }
    }

    public String callBackstoryExtractionAI(String sessionId, List<ChatMessage> messages) {
        if (!isApiKeyConfigured()) {
            return getFallbackSummaryResponse();
        }

        try {
            String systemPrompt = buildBackstorySystemPrompt();
            // Reuse standard summary user prompt as it just formats messages
            String userPrompt = buildSummaryUserPrompt(messages);

            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(0.3)
                .maxOutputTokens(safeMaxOutputTokensForSummary())
                .responseSchema(buildSummaryResponseSchema()) // Reuse same schema
                .mimeJson(true)
                .agent(TokenUsageService.Agent.SUMMARY)
                .build();
            
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling backstory extraction AI", e);
            return getFallbackSummaryResponse();
        }
    }
    
    private boolean isApiKeyConfigured() {
        String apiKey = geminiConfig.getKey();
        boolean configured = apiKey != null && !apiKey.isEmpty() && !apiKey.equals("NOT_SET");
        
        return configured;
    }
    
    

    // ===== New: Two-agent flow helpers =====
    
    private final OnboardingService onboardingService;

    public String callNarrativeAI(String sessionId, List<ChatMessage> messages, String cachedPreferences, String synopsis, String storyNotes, String lightPlayerCardJson) {
        try {
            // Cache base DM guide + synopsis only (exclude preferences from system to stabilize cache)
            String systemPrompt = buildNarrativeSystemPrompt(synopsis);
            // Append Character Creation block while onboarding is NOT completed
            if (!onboardingService.isOnboardingCompleted(sessionId)) {
                systemPrompt = systemPrompt + "\n\n" + buildNewCampaignCreationBlock();
            }
            // Move preferences to user prompt so edits won't invalidate cached fingerprint
            String userPrompt = buildNarrativeUserPrompt(messages, cachedPreferences, storyNotes, lightPlayerCardJson);

            // Try EXPLICIT cache first (composite: DM guide + preferences)
            try {
                LlmClient client = llmRouter.resolve(null, null);
                String cacheName = client.supportsExplicitCache()
                        ? client.ensureCachedContent(sessionId, systemPrompt, (int) CACHE_TTL_SECONDS)
                        : null;
                if (cacheName != null && !cacheName.isEmpty()) {
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    return callGeminiAPIWithCacheAndSchema(sessionId, cacheName, userPrompt, 0.0, buildNarrativeResponseSchema(), TokenUsageService.Agent.NARRATIVE);
                }
                
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for narrative, falling back to implicit path", ex);
            }

            // Implicit path with systemInstruction (includes synopsis in system only)
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "IMPLICIT", systemPrompt, userPrompt, null);
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(1.0)
                .maxOutputTokens(safeMaxOutputTokensForChat())
                .responseSchema(buildNarrativeResponseSchema())
                .mimeJson(true)
                .agent(TokenUsageService.Agent.NARRATIVE)
                .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling narrative AI", e);
            // Minimal fallback JSON (no edit request)
            return "{\n  \"message\": \"⚠️ Connection error with the DM. Please try again later.\"\n}";
        }
    }

    public String callSessionZeroAI(String sessionId, List<ChatMessage> messages, String cachedPreferences, String synopsis, String storyNotes, String lightPlayerCardJson) {
        try {
            // Cache base Session 0 guide + synopsis only
            String systemPrompt = buildSessionZeroSystemPrompt(synopsis);
            // Move preferences to user prompt for Session 0 flow as well
            String userPrompt = buildSessionZeroUserPrompt(messages, lightPlayerCardJson, cachedPreferences, storyNotes);

            // Try EXPLICIT cache first (composite: Session 0 guide + preferences)
            try {
                LlmClient client = llmRouter.resolve(null, null);
                String cacheName = client.supportsExplicitCache()
                        ? client.ensureCachedContent(sessionId, systemPrompt, (int) CACHE_TTL_SECONDS)
                        : null;
                if (cacheName != null && !cacheName.isEmpty()) {
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    return callGeminiAPIWithCacheAndSchema(sessionId, cacheName, userPrompt, 0.0, buildNarrativeResponseSchema(), TokenUsageService.Agent.NARRATIVE);
                }
                
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for Session 0, falling back to implicit path", ex);
            }

            // Implicit path with systemInstruction
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "IMPLICIT", systemPrompt, userPrompt, null);
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(1.0)
                .maxOutputTokens(safeMaxOutputTokensForChat())
                .responseSchema(buildNarrativeResponseSchema())
                .mimeJson(true)
                .agent(TokenUsageService.Agent.NARRATIVE)
                .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling Session 0 AI", e);
            return "{\n  \"message\": \"⚠️ Connection error with the DM (Session 0). Please try again later.\"\n}";
        }
    }

    // ===== Multiplayer Narrative Agent =====

    /**
     * Info about a player in a multiplayer game for the narrative agent.
     */
    public record MultiplayerPlayerInfo(
            Long participantId,      // The participant ID to use in editRequests
            String characterName,    // Character name for narrative addressing
            String playerCardJson    // Light player card JSON
    ) {}

    /**
     * A message from a player in a multiplayer turn.
     */
    public record MultiplayerMessage(
            String characterName,
            String text,
            String diceRollInfo      // Optional, e.g., "rolled d20: 15"
    ) {}

    /**
     * Call the multiplayer narrative AI.
     *
     * @param sessionId Host's session ID for logging/caching
     * @param players List of player info (all connected players)
     * @param messages Combined messages from all players this turn (prefixed with character names)
     * @param cachedPreferences Host's preferences
     * @param synopsis Adventure synopsis
     * @param storyNotes Host's story notes
     * @param recentChatHistory Recent chat history (last few exchanges)
     * @return JSON response with 'message' and 'editRequests' array
     */
    public String callMultiplayerNarrativeAI(
            String sessionId,
            List<MultiplayerPlayerInfo> players,
            List<MultiplayerMessage> messages,
            String cachedPreferences,
            String synopsis,
            String storyNotes,
            List<ChatMessage> recentChatHistory
    ) {
        try {
            String systemPrompt = buildMultiplayerNarrativeSystemPrompt(synopsis);
            String userPrompt = buildMultiplayerNarrativeUserPrompt(players, messages, cachedPreferences, storyNotes, recentChatHistory);

            // Try EXPLICIT cache first
            try {
                LlmClient client = llmRouter.resolve(null, null);
                String cacheName = client.supportsExplicitCache()
                        ? client.ensureCachedContent(sessionId, systemPrompt, (int) CACHE_TTL_SECONDS)
                        : null;
                if (cacheName != null && !cacheName.isEmpty()) {
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "EXPLICIT_MP", systemPrompt, userPrompt, cacheName);
                    return callGeminiAPIWithCacheAndSchema(sessionId, cacheName, userPrompt, 0.0, buildMultiplayerNarrativeResponseSchema(), TokenUsageService.Agent.NARRATIVE);
                }
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for multiplayer narrative, falling back to implicit path", ex);
            }

            // Implicit path
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "IMPLICIT_MP", systemPrompt, userPrompt, null);
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                    .sessionId(sessionId)
                    .systemPrompt(systemPrompt)
                    .userPrompt(userPrompt)
                    .temperature(1.0)
                    .maxOutputTokens(safeMaxOutputTokensForChat())
                    .responseSchema(buildMultiplayerNarrativeResponseSchema())
                    .mimeJson(true)
                    .agent(TokenUsageService.Agent.NARRATIVE)
                    .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling multiplayer narrative AI", e);
            return "{\n  \"message\": \"⚠️ Connection error with the DM. Please try again later.\",\n  \"editRequests\": []\n}";
        }
    }

    private String buildMultiplayerNarrativeSystemPrompt(String synopsis) {
        StringBuilder prompt = new StringBuilder();
        String base = promptLoader.loadNarrativeMultiplayerSystemPrompt();
        if (base != null && !base.isBlank()) {
            prompt.append(base).append("\n\n");
        }

        if (synopsis != null && !synopsis.isEmpty()) {
            prompt.append("ADVENTURE SYNOPSIS (SPOILER):\n");
            prompt.append(synopsis).append("\n\n");
        }
        return prompt.toString();
    }

    private String buildMultiplayerNarrativeUserPrompt(
            List<MultiplayerPlayerInfo> players,
            List<MultiplayerMessage> turnMessages,
            String cachedPreferences,
            String storyNotes,
            List<ChatMessage> recentChatHistory
    ) {
        StringBuilder sb = new StringBuilder();

        // Player preferences (host's)
        if (cachedPreferences != null && !cachedPreferences.isEmpty()) {
            sb.append("HOST'S PLAYER PREFERENCES:\n");
            sb.append(cachedPreferences).append("\n---\n\n");
        }

        // Story notes (host's)
        if (storyNotes != null && !storyNotes.isEmpty()) {
            sb.append("DM NOTES:\n");
            sb.append(storyNotes).append("\n---\n\n");
        }

        // List all players with their IDs and character sheets
        sb.append("PLAYERS IN THIS GAME:\n\n");
        for (MultiplayerPlayerInfo player : players) {
            sb.append("--- PLAYER: ").append(player.characterName()).append(" ---\n");
            sb.append("Participant ID (use this in editRequests): ").append(player.participantId()).append("\n");
            sb.append("Character Sheet:\n");
            sb.append(player.playerCardJson() != null ? player.playerCardJson() : "{}");
            sb.append("\n\n");
        }
        sb.append("---\n\n");

        // Recent chat history (context from previous turns)
        if (recentChatHistory != null && !recentChatHistory.isEmpty()) {
            sb.append("RECENT CHAT HISTORY:\n");
            int maxHistory = 6;
            List<ChatMessage> recent = recentChatHistory.size() > maxHistory
                    ? recentChatHistory.subList(recentChatHistory.size() - maxHistory, recentChatHistory.size())
                    : recentChatHistory;
            for (ChatMessage m : recent) {
                sb.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
            }
            sb.append("---\n\n");
        }

        // This turn's messages from all players
        sb.append("THIS TURN'S PLAYER ACTIONS:\n");
        if (turnMessages == null || turnMessages.isEmpty()) {
            sb.append("(No actions this turn)\n");
        } else {
            for (MultiplayerMessage msg : turnMessages) {
                sb.append("[").append(msg.characterName()).append("]: ");
                sb.append(msg.text());
                if (msg.diceRollInfo() != null && !msg.diceRollInfo().isBlank()) {
                    sb.append(" (").append(msg.diceRollInfo()).append(")");
                }
                sb.append("\n");
            }
        }

        return sb.toString();
    }

    private JsonNode buildMultiplayerNarrativeResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");

        var required = objectMapper.createArrayNode();
        required.add("message");
        required.add("editRequests");
        schema.set("required", required);

        var properties = objectMapper.createObjectNode();

        // message: string
        var message = objectMapper.createObjectNode();
        message.put("type", "STRING");
        properties.set("message", message);

        // editRequests: array of objects
        var editRequests = objectMapper.createObjectNode();
        editRequests.put("type", "ARRAY");

        var itemSchema = objectMapper.createObjectNode();
        itemSchema.put("type", "OBJECT");

        var itemRequired = objectMapper.createArrayNode();
        itemRequired.add("playerId");
        itemRequired.add("editRequest");
        itemSchema.set("required", itemRequired);

        var itemProperties = objectMapper.createObjectNode();
        var playerIdProp = objectMapper.createObjectNode();
        playerIdProp.put("type", "STRING");
        itemProperties.set("playerId", playerIdProp);

        var editRequestProp = objectMapper.createObjectNode();
        editRequestProp.put("type", "STRING");
        itemProperties.set("editRequest", editRequestProp);

        itemSchema.set("properties", itemProperties);
        editRequests.set("items", itemSchema);

        properties.set("editRequests", editRequests);

        schema.set("properties", properties);
        return schema;
    }

    public String callCharacterEditorAI(String sessionId, String currentPlayerCardJson, String editRequestText, String summary) {
        try {
            String systemPrompt = promptLoader.loadEditorSystemPrompt();
            String userPrompt = buildEditorUserPrompt(currentPlayerCardJson, editRequestText, summary);

            // Try EXPLICIT cache first (guidelines block, no response schema)
            try {
                LlmClient client = llmRouter.resolve(null, null);
                String cacheName = client.supportsExplicitCache()
                        ? client.ensureCachedContent(sessionId, systemPrompt, (int) CACHE_TTL_SECONDS)
                        : null;
                if (cacheName != null && !cacheName.isEmpty()) {
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.EDITOR, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    // Use unstructured output (no response schema) to avoid provider OBJECT-properties constraint
                    return callGeminiAPIWithCacheEditor(sessionId, cacheName, userPrompt, null);
                }
                
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for editor, falling back to implicit path", ex);
            }

            // Implicit path with systemInstruction (no response schema)
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.EDITOR, "IMPLICIT", systemPrompt, userPrompt, null);
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(0.5)
                .maxOutputTokens(8000)
                // No response schema for editor; rely on prompt guardrails and JSON repair
                .responseSchema(null)
                .mimeJson(true)
                .agent(TokenUsageService.Agent.EDITOR)
                .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling character editor AI", e);
            // Return minimal valid delta indicating no change
            return "{\n  \"editorError\": true,\n  \"playerCard\": null\n}";
        }
    }

    public String callEditorRepair(String sessionId, String currentPlayerCardJson, String editRequestText, String summary, String appliedPortionJson, String brokenTail, String errorSummary) {
        try {
            String base = promptLoader.loadEditorSystemPrompt();
            String repair = promptLoader.loadEditorZeroTempPromptOrDefault("");
            String systemPrompt = (base == null ? "" : base) + (repair == null || repair.isBlank() ? "" : ("\n\n---\n" + repair));
            String baseUser = buildEditorUserPrompt(currentPlayerCardJson, editRequestText, summary);

            StringBuilder repairUser = new StringBuilder();
            repairUser.append("Context (same as editor call):\n");
            repairUser.append(baseUser).append("\n---\n");
            repairUser.append("Applied portion (already applied — do not repeat or overwrite):\n");
            repairUser.append(appliedPortionJson == null ? "{\"playerCard\": null, \"playerCardDelta\": null}" : appliedPortionJson).append("\n");
            repairUser.append("=== BROKEN PART STARTS HERE ===\n");
            repairUser.append(brokenTail == null ? "" : brokenTail).append("\n---\n");
            repairUser.append("Diagnostics: ");
            repairUser.append(errorSummary == null ? "unknown" : errorSummary).append("\n\n");

            repairUser.append("TASK:\n");
            repairUser.append("Return one valid JSON object that follows the editor schema. The content ABOVE the separator has already been applied. ");
            repairUser.append("Output ONLY the missing edits that were not applied yet. Do not repeat or modify previously applied entries. ");
            repairUser.append("For arrays (lootUpsert/spellsUpsert), include only the additional objects that were cut off. ");
            repairUser.append("For scalar fields, include only keys that were missing. If nothing is left to add, return {\"playerCard\": null, \"playerCardDelta\": null}. ");
            repairUser.append("Respond with JSON only — no prose, no code fences.\n");

            // Deterministic, strict JSON output
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(repairUser.toString())
                .temperature(0.3)
                .maxOutputTokens(8000)
                .mimeJson(true)
                .agent(TokenUsageService.Agent.EDITOR)
                .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini repair response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling editor repair AI", e);
            return "{\n  \"playerCard\": null, \n  \"playerCardDelta\": null\n}";
        }
    }

    // ========== ItemCreator Agent ==========

    public String callItemCreatorAI(String sessionId, String updatedPlayerCardJson, String furtherEditRequest, String summary) {
        try {
            String systemPrompt = promptLoader.loadCreatorSystemPrompt();
            String userPrompt = buildCreatorUserPrompt(updatedPlayerCardJson, furtherEditRequest, summary);

            // Try EXPLICIT cache first (guidelines block, no response schema)
            try {
                LlmClient client = llmRouter.resolve(null, null);
                String cacheName = client.supportsExplicitCache()
                        ? client.ensureCachedContent(sessionId, systemPrompt, (int) CACHE_TTL_SECONDS)
                        : null;
                if (cacheName != null && !cacheName.isEmpty()) {
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.ITEMCREATOR, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    // Use unstructured output (no response schema)
                    return callGeminiAPIWithCacheEditor(sessionId, cacheName, userPrompt, null);
                }
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for item-creator, falling back to implicit path", ex);
            }

            dumpAgentPrompts(sessionId, TokenUsageService.Agent.ITEMCREATOR, "IMPLICIT", systemPrompt, userPrompt, null);
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(0.5)
                .maxOutputTokens(8000)
                .responseSchema(null)
                .mimeJson(true)
                .agent(TokenUsageService.Agent.ITEMCREATOR)
                .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling item-creator AI", e);
            return "{\n  \"playerCard\": null, \n  \"playerCardDelta\": null\n}";
        }
    }

    public String callItemCreatorRepair(String sessionId, String updatedPlayerCardJson, String furtherEditRequest, String summary, String appliedPortionJson, String brokenTail, String errorSummary) {
        try {
            String base = promptLoader.loadCreatorSystemPrompt();
            String repair = promptLoader.loadCreatorZeroTempPromptOrDefault("");
            String systemPrompt = (base == null ? "" : base) + (repair == null || repair.isBlank() ? "" : ("\n\n---\n" + repair));
            String baseUser = buildCreatorUserPrompt(updatedPlayerCardJson, furtherEditRequest, summary);

            StringBuilder repairUser = new StringBuilder();
            repairUser.append("Context (same as item-creator call):\n");
            repairUser.append(baseUser).append("\n---\n");
            repairUser.append("Applied portion (already applied — do not repeat or overwrite):\n");
            repairUser.append(appliedPortionJson == null ? "{\"playerCard\": null, \"playerCardDelta\": null}" : appliedPortionJson).append("\n");
            repairUser.append("=== BROKEN PART STARTS HERE ===\n");
            repairUser.append(brokenTail == null ? "" : brokenTail).append("\n---\n");
            repairUser.append("Diagnostics: ");
            repairUser.append(errorSummary == null ? "unknown" : errorSummary).append("\n\n");
            repairUser.append("TASK:\n");
            repairUser.append("Return one valid JSON object that follows the item-creator schema (deltas only). The content ABOVE has already been applied. Include only missing deltas. Respond with JSON only.\n");

            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(repairUser.toString())
                .temperature(0.3)
                .maxOutputTokens(8000)
                .mimeJson(true)
                .agent(TokenUsageService.Agent.ITEMCREATOR)
                .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Gemini repair response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling item-creator repair AI", e);
            return "{\n  \"playerCard\": null, \n  \"playerCardDelta\": null\n}";
        }
    }

    // ========== Script Writer Agent ==========

    /**
     * Calls the Script Writer AI to generate an adventure script based on quiz answers.
     *
     * @param sessionId The session identifier for logging/tracking
     * @param userId The user ID for tariff resolution (since no campaign exists yet)
     * @param quizAnswersJson JSON string containing the quiz answers
     * @return The generated adventure script as markdown
     */
    public String callScriptWriterAI(String sessionId, Long userId, String quizAnswersJson) {
        try {
            String systemPrompt = promptLoader.loadScriptWriterSystemPrompt();
            String userPrompt = buildScriptWriterUserPrompt(quizAnswersJson);

            dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "SCRIPT_WRITER", systemPrompt, userPrompt, null);

            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .userId(userId)  // Pass userId for tariff resolution
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(0.8)  // Higher temperature for creative script writing
                .maxOutputTokens(16000)  // Long form output for adventure scripts
                .responseSchema(null)  // No schema - output is markdown
                .mimeJson(false)  // Output is markdown, not JSON
                .agent(TokenUsageService.Agent.NARRATIVE)
                .build();

            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            String extractedContent = llmResp.getText();
            if (extractedContent == null) {
                throw new RuntimeException("Script Writer response was truncated or empty");
            }
            return extractedContent;
        } catch (Exception e) {
            log.error("Error calling script writer AI", e);
            return "# Error\nFailed to generate adventure script. Please try again.";
        }
    }

    private String buildScriptWriterUserPrompt(String quizAnswersJson) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Player Quiz Answers\n\n");
        sb.append("The player has completed the adventure creation quiz with the following preferences:\n\n");
        sb.append("```json\n");
        sb.append(quizAnswersJson == null ? "{}" : quizAnswersJson);
        sb.append("\n```\n\n");
        sb.append("Based on these preferences, generate a complete adventure script following the skeleton template in your system instructions.\n");
        sb.append("The output should be a well-structured markdown document that can be used as the adventure synopsis for an AI DM.\n");
        return sb.toString();
    }

    private String buildCreatorUserPrompt(String updatedPlayerCardJson, String furtherEditRequest, String summary) {
        StringBuilder sb = new StringBuilder();
        if (summary != null && !summary.isEmpty()) {
            sb.append("Session summary:\n").append(summary).append("\n---\n");
        }
        sb.append("CURRENT PLAYER CARD (JSON):\n");
        sb.append(updatedPlayerCardJson == null ? "{}" : updatedPlayerCardJson).append("\n---\n");
        sb.append("FURTHER EDIT REQUEST (natural language):\n");
        sb.append(furtherEditRequest == null ? "none" : furtherEditRequest).append("\n");
        sb.append("Important: Output only deltas (playerCardDelta). Do not include top-of-card fields or DB references.\n");
        return sb.toString();
    }

    private String callGeminiAPIForSummary(String sessionId, String systemPrompt, String userPrompt) throws IOException {
        LlmClient client = llmRouter.resolve(null, null);
        var req = LlmRequest.builder()
            .sessionId(sessionId)
            .systemPrompt(systemPrompt)
            .userPrompt(userPrompt)
            .temperature(0.3)
            .maxOutputTokens(safeMaxOutputTokensForSummary())
            .responseSchema(buildSummaryResponseSchema())
            .mimeJson(true)
            .agent(TokenUsageService.Agent.SUMMARY)
            .build();
        LlmResponse llmResp;
        try {
            llmResp = client.generate(req);
        } catch (Exception e) {
            throw new IOException(e);
        }
        String extractedContent = llmResp.getText();
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        return extractedContent;
    }

    // postJsonWithRetries moved to GeminiClient (no semantics change)

    

    // Editor-specific explicit cache call with capped maxOutputTokens=8000
    private String callGeminiAPIWithCacheEditor(String sessionId, String cachedContentName, String userPrompt, JsonNode responseSchema) throws IOException {
        LlmClient client = llmRouter.resolve(null, null);
        var req = LlmRequest.builder()
            .sessionId(sessionId)
            .userPrompt(userPrompt)
            .temperature(0.2)
            .maxOutputTokens(8000)
            .responseSchema(responseSchema)
            .cachedContentName(cachedContentName)
            .mimeJson(true)
            .agent(TokenUsageService.Agent.EDITOR)
            .build();
        LlmResponse llmResp;
        try {
            llmResp = client.generate(req);
        } catch (Exception e) {
            throw new IOException(e);
        }
        String extractedContent = llmResp.getText();
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        return extractedContent;
    }

    private String callGeminiAPIWithCacheAndSchema(String sessionId, String cachedContentName, String userPrompt, double temperature, JsonNode responseSchema, TokenUsageService.Agent agent) throws IOException {
        LlmClient client = llmRouter.resolve(null, null);
        var req = LlmRequest.builder()
            .sessionId(sessionId)
            .userPrompt(userPrompt)
            .temperature(temperature)
            .maxOutputTokens(safeMaxOutputTokensForChat())
            .responseSchema(responseSchema)
            .cachedContentName(cachedContentName)
            .mimeJson(true)
            .agent(agent)
            .build();
        LlmResponse llmResp;
        try {
            llmResp = client.generate(req);
        } catch (Exception e) {
            throw new IOException(e);
        }
        String extractedContent = llmResp.getText();
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        return extractedContent;
    }
    
    private String callGeminiAPIWithTemperature(String systemPrompt, String userPrompt, double temperature) throws IOException {
        LlmClient client = llmRouter.resolve(null, null);
        var req = LlmRequest.builder()
            .sessionId(null)
            .systemPrompt(systemPrompt)
            .userPrompt(userPrompt)
            .temperature(temperature)
            .maxOutputTokens(safeMaxOutputTokensForChat())
            .mimeJson(false)
            .build();
        LlmResponse llmResp;
        try {
            llmResp = client.generate(req);
        } catch (Exception e) {
            throw new IOException(e);
        }
        String extractedContent = llmResp.getText();
        if (extractedContent == null) {
            throw new RuntimeException("Gemini response was truncated or empty");
        }
        return extractedContent;
    }

    

    // Legacy request body builders removed (handled in Gemini adapter)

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

    

    private JsonNode buildSummaryResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");

        var properties = objectMapper.createObjectNode();
        var summary = objectMapper.createObjectNode();
        summary.put("type", "OBJECT");

        var req = objectMapper.createArrayNode();
        req.add("adventureHistory");
        req.add("keyRelationships");
        summary.set("required", req);

        var sProps = objectMapper.createObjectNode();
        var strType = objectMapper.createObjectNode();
        strType.put("type", "STRING");
        sProps.set("adventureHistory", strType);
        sProps.set("keyRelationships", strType);
        summary.set("properties", sProps);

        properties.set("summary", summary);
        // Accept legacy key as alias in schema docs (LLMs may still use it)
        properties.set("summery", summary.deepCopy());
        schema.set("properties", properties);

        var required = objectMapper.createArrayNode();
        required.add("summary");
        schema.set("required", required);
        return schema;
    }

    private String buildNarrativeSystemPrompt(String synopsis) {
        StringBuilder prompt = new StringBuilder();
        String base = promptLoader.loadNarrativeSystemPrompt();
        if (base != null && !base.isBlank()) {
            prompt.append(base).append("\n\n");
        }

        if (synopsis != null && !synopsis.isEmpty()) {
            prompt.append("ADVENTURE SYNOPSIS (SPOILER):\n");
            prompt.append(synopsis).append("\n\n");
        }
        return prompt.toString();
    }

    private String buildSessionZeroSystemPrompt(String synopsis) {
        StringBuilder prompt = new StringBuilder();
        String base = promptLoader.loadNarrativeSessionZeroPrompt();
        if (base != null && !base.isBlank()) {
            prompt.append(base).append("\n\n");
        }
        if (synopsis != null && !synopsis.isEmpty()) {
            prompt.append("ADVENTURE SYNOPSIS (SPOILER):\n");
            prompt.append(synopsis).append("\n\n");
        }
        return prompt.toString();
    }

    /**
     * Call the multiplayer guest Session 0 AI.
     * This helps guests adapt their existing character to the host's adventure.
     */
    public String callMultiplayerSession0AI(String sessionId, List<ChatMessage> messages, 
            String hostSynopsis, String hostPreferences, String hostSummary, String lightPlayerCardJson) {
        try {
            String systemPrompt = buildMultiplayerSession0SystemPrompt(hostSynopsis, hostSummary);
            String userPrompt = buildMultiplayerSession0UserPrompt(messages, lightPlayerCardJson, hostPreferences);

            // Try EXPLICIT cache first
            try {
                LlmClient client = llmRouter.resolve(null, null);
                String cacheName = client.supportsExplicitCache()
                        ? client.ensureCachedContent(sessionId, systemPrompt, (int) CACHE_TTL_SECONDS)
                        : null;
                if (cacheName != null && !cacheName.isEmpty()) {
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    return callGeminiAPIWithCacheAndSchema(sessionId, cacheName, userPrompt, 0.0, buildNarrativeResponseSchema(), TokenUsageService.Agent.NARRATIVE);
                }
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for Multiplayer Session 0, falling back to implicit path", ex);
            }

            // Implicit path
            dumpAgentPrompts(sessionId, TokenUsageService.Agent.NARRATIVE, "IMPLICIT", systemPrompt, userPrompt, null);
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(1.0)
                .maxOutputTokens(safeMaxOutputTokensForChat())
                .responseSchema(buildNarrativeResponseSchema())
                .mimeJson(true)
                .agent(TokenUsageService.Agent.NARRATIVE)
                .build();
            LlmResponse llmResp;
            try {
                llmResp = client.generate(req);
            } catch (Exception e) {
                throw new IOException(e);
            }
            return llmResp.getText();
        } catch (IOException e) {
            log.error("Multiplayer Session 0 AI call failed", e);
            return getFallbackNarrativeResponse();
        }
    }

    private String getFallbackNarrativeResponse() {
        return """
            {
                "message": "I apologize, but I'm having trouble connecting right now. Please try again in a moment.",
                "editRequest": ""
            }
            """;
    }

    private String buildMultiplayerSession0SystemPrompt(String hostSynopsis, String hostSummary) {
        StringBuilder prompt = new StringBuilder();
        String base = promptLoader.loadNarrativeSession0MultiplayerPrompt();
        if (base != null && !base.isBlank()) {
            prompt.append(base).append("\n\n");
        }
        prompt.append("=== HOST'S ADVENTURE CONTEXT ===\n\n");
        if (hostSynopsis != null && !hostSynopsis.isEmpty()) {
            prompt.append("ADVENTURE SYNOPSIS:\n");
            prompt.append(hostSynopsis).append("\n\n");
        }
        if (hostSummary != null && !hostSummary.isEmpty()) {
            prompt.append("STORY SO FAR (what has happened in this adventure):\n");
            prompt.append(hostSummary).append("\n\n");
        }
        return prompt.toString();
    }

    private String buildMultiplayerSession0UserPrompt(List<ChatMessage> messages, String lightPlayerCardJson, String hostPreferences) {
        StringBuilder sb = new StringBuilder();
        if (hostPreferences != null && !hostPreferences.isEmpty()) {
            sb.append("HOST'S GAME PREFERENCES:\n");
            sb.append(hostPreferences).append("\n---\n");
        }
        sb.append("GUEST'S CHARACTER (JSON, LIGHT):\n");
        sb.append(lightPlayerCardJson == null || lightPlayerCardJson.isBlank() ? "{}" : lightPlayerCardJson).append("\n---\n");
        sb.append("Conversation:\n");
        int maxMessages = 8;
        List<ChatMessage> recent = messages.size() > maxMessages ? messages.subList(messages.size() - maxMessages, messages.size()) : messages;
        for (ChatMessage m : recent) {
            sb.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
        }
        return sb.toString();
    }

    private String buildSessionZeroUserPrompt(List<ChatMessage> messages, String lightPlayerCardJson, String cachedPreferences, String storyNotes) {
        StringBuilder sb = new StringBuilder();
        if (cachedPreferences != null && !cachedPreferences.isEmpty()) {
            sb.append("PLAYER PREFERENCES:\n");
            sb.append(cachedPreferences).append("\n---\n");
        }
        if (storyNotes != null && !storyNotes.isEmpty()) {
            sb.append("PLAYER NOTED THIS:\n");
            sb.append(storyNotes).append("\n---\n");
        }
        sb.append("CURRENT PLAYER CARD (JSON, LIGHT):\n");
        sb.append(lightPlayerCardJson == null || lightPlayerCardJson.isBlank() ? "{}" : lightPlayerCardJson).append("\n---\n");
        sb.append("Recent messages:\n");
        int maxMessages = 8;
        List<ChatMessage> recent = messages.size() > maxMessages ? messages.subList(messages.size() - maxMessages, messages.size()) : messages;
        for (ChatMessage m : recent) {
            sb.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
        }
        return sb.toString();
    }

    // Short version of the FE TASK_NEW_CAMPAIGN block
    private String buildNewCampaignCreationBlock() {
        String fallback = """
NEW CAMPAIGN / CHARACTER CREATION:
- Ask the player if they want to provide their own character sheet; otherwise, guide character creation.

- Collect: race, class, level, name, background choices, 2 skill proficiencies (plus background), starting inventory, and spells appropriate to class/background.
- If any info is missing, propose sensible defaults. If player doesn't provide stats, use the standard array 15,14,13,12,10,8 and assign logically.
- Keep questions targeted (3-4 per turn). When finished, ask for final approval.
- DO NOT start the actual game; you are only creating a character now.
- When the user approves the character, ask them to press the "Keep character (start campaign)" button to start the game.
""";
        return promptLoader.loadNarrativeNewCampaignBlockOrDefault(fallback);
    }

    private String buildNarrativeUserPrompt(List<ChatMessage> messages, String cachedPreferences, String storyNotes, String lightPlayerCardJson) {
        StringBuilder sb = new StringBuilder();
        if (cachedPreferences != null && !cachedPreferences.isEmpty()) {
            sb.append("PLAYER PREFERENCES:\n");
            sb.append(cachedPreferences).append("\n---\n");
        }
        if (storyNotes != null && !storyNotes.isEmpty()) {
            sb.append("PLAYER NOTED THIS:\n");
            sb.append(storyNotes).append("\n---\n");
        }
        if (lightPlayerCardJson != null && !lightPlayerCardJson.isBlank()) {
            sb.append("CURRENT PLAYER CARD (JSON, LIGHT):\n");
            sb.append(lightPlayerCardJson).append("\n---\n");
        }
        sb.append("Recent messages:\n");
        int maxMessages = 8;
        List<ChatMessage> recent = messages.size() > maxMessages ? messages.subList(messages.size() - maxMessages, messages.size()) : messages;
        for (ChatMessage m : recent) {
            sb.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
        }
        return sb.toString();
    }

    // buildEditorSystemPrompt removed; system prompt now loaded via PromptLoader from docs.

    // buildEditorResponseSchema removed; editor calls use prompt guardrails and JSON repair without a response schema.

    private String buildEditorUserPrompt(String currentPlayerCardJson, String editRequestText, String summary) {
        StringBuilder sb = new StringBuilder();
        if (summary != null && !summary.isEmpty()) {
            sb.append("Session summary:\n").append(summary).append("\n---\n");
        }
        sb.append("CURRENT PLAYER CARD:\n");
        sb.append(currentPlayerCardJson == null ? "{}" : currentPlayerCardJson).append("\n---\n");
        sb.append("EDIT REQUEST:\n");
        sb.append(editRequestText == null ? "none" : editRequestText).append("\n");
        sb.append("IMPORTANT: Avoid empty JSON objects. If there are no changes, return {\"playerCard\": null, \"playerCardDelta\": null}.\n");
        sb.append("Only include \"playerCard\" or \"playerCardDelta\" if they contain at least one concrete field/entry; otherwise omit or set to null.\n");
        return sb.toString();
    }

    

    
    // Response extraction is handled by provider adapters

    // Per-agent usage recording is handled inside adapters
    
    // System prompt for D&D chat
    // If cachedPreferences is null -> constants only (stable). If provided -> used for composite cached content building.
    // buildChatSystemPrompt removed; narrative/editor/creator prompts are sourced from dedicated docs.

    

    // Deterministic JSON repair call (temperature = 0)
    public String callJsonRepair(String invalidJson, String parseError) {
            
        if (!isApiKeyConfigured()) {
            
            return invalidJson;
        }
        try {
            String systemPrompt = "You are a strict JSON fixer. Respond ONLY with a valid JSON object that adheres to prior schema rules. No prose, no code fences.";
            String userPrompt = "The following JSON failed to parse. Fix it without changing intended data.\nParse error: " + parseError + "\n---\n" + invalidJson;
            return callGeminiAPIWithTemperature(systemPrompt, userPrompt, 0.3);
        } catch (Exception e) {
            log.error("Error during JSON repair call", e);
            return invalidJson;
        }
    }
    
    // Dynamic user prompt for D&D chat (changes with each request) 
    
    
    // Cached system prompt for summary (static content)
    private String buildSummarySystemPrompt() {
        return """
You are a Story Archivist for a text-based RPG. You act as long-term memory for the storyteller. Create a factual, concise summary of game events based on the provided history. Focus strictly on narrative significant events and character interactions.
EXCLUDE: combat details, roll numbers, exact damage figures, precise gold/XP amounts, stats listing and turn-by-turn combat minutiae.
In keyRelationships section, include the NPCs that the player character knows, key events that have happened between them and their relationship.

CRITICAL OUTPUT REQUIREMENT:
Your entire response MUST be a single JSON object. Do NOT use markdown code fences or add any text outside the JSON.
The first character must be '{' and the last must be '}'. All keys and string values must use double quotes.

Exact format:
{"summary": {"adventureHistory": "...", "keyRelationships": "..."}}

CONSTRAINTS (STRICT):
- Keep text concise and factual. No meta/policy/prose.
- Individual fields should be brief; avoid long lists.
""";
    }

    // Cached system prompt for backstory extraction (Session 0)
    private String buildBackstorySystemPrompt() {
        return """
You are a Story Archivist analyzing a "Session 0" (Character Creation) chat log for a D&D game.
Your task is to extract the character's origin, backstory, and any established relationships or bonds.

INSTRUCTIONS:
- Review the full conversation provided.
- adventureHistory: Write a concise summary of the character's backstory and origin as established in this session. Do not include mechanical details (like "rolled 15 for stats") unless they are part of the narrative. If no backstory was established, leave this empty.
- keyRelationships: Extract any NPCs, family members, or organizations mentioned that the character has a relationship with. If none, leave empty.

CRITICAL OUTPUT REQUIREMENT:
Your entire response MUST be a single JSON object. Do NOT use markdown code fences or add any text outside the JSON.
Exact format:
{"summary": {"adventureHistory": "...", "keyRelationships": "..."}}
""";
    }
    
    // Dynamic user prompt for summary (changes with each request)
    private String buildSummaryUserPrompt(List<ChatMessage> messages) {
        StringBuilder prompt = new StringBuilder();

        prompt.append("Messages to summarize:\n");
        for (ChatMessage message : messages) {
            prompt.append(message.getRole()).append(": ").append(message.getContent()).append("\n");
        }

        String result = prompt.toString();
        return result;
    }
    
    
    
    private String getFallbackSummaryResponse() {
        return """
            {
                "summary": {
                    "adventureHistory": "⚠️ Connection error with the DM - summary unavailable.",
                    "keyRelationships": "⚠️ DM unavailable for relationship analysis."
                }
            }
            """;
    }
    
    // Removed unused performance and payload dump helpers

    private void dumpAgentPrompts(String sessionId, TokenUsageService.Agent agent, String cacheMode, String systemPrompt, String userPrompt, String cachedContentName) {
        try {
            TokenUsageService.CacheMode cm = null;
            if ("EXPLICIT".equalsIgnoreCase(cacheMode)) cm = TokenUsageService.CacheMode.EXPLICIT;
            else if ("IMPLICIT".equalsIgnoreCase(cacheMode)) cm = TokenUsageService.CacheMode.IMPLICIT;
            else if (cacheMode != null) cm = TokenUsageService.CacheMode.NONE;
            // Delegate to centralized logger (handles per-user directories + metadata)
            appLogService.logAgentPrompts(sessionId, agent, cm, systemPrompt, userPrompt, cachedContentName);
        } catch (Exception ignored) {
        }
    }

    private static SynopsisMeta extractSynopsisMeta(String systemPrompt, String userPrompt) {
        String src = null;
        String text = null;
        if (systemPrompt != null) {
            String marker = "ADVENTURE SYNOPSIS (SPOILER):\n";
            int idx = systemPrompt.indexOf(marker);
            if (idx >= 0) {
                int start = idx + marker.length();
                int end = systemPrompt.indexOf("\n\n", start);
                if (end < 0) end = systemPrompt.length();
                text = systemPrompt.substring(start, end).trim();
                src = "system";
            }
        }
        if (text == null && userPrompt != null) {
            String marker = "Adventure Synopsis (SPOILER):\n";
            int idx = userPrompt.indexOf(marker);
            if (idx >= 0) {
                int start = idx + marker.length();
                int end = userPrompt.indexOf("\n---\n", start);
                if (end < 0) end = userPrompt.length();
                text = userPrompt.substring(start, end).trim();
                src = "user";
            }
        }
        if (text == null || text.isEmpty()) return null;

        String cleaned = text.replaceAll("[^A-Za-z']+", " ").trim();
        String first = null;
        String last = null;
        int length = text.length();
        if (!cleaned.isEmpty()) {
            String[] parts = cleaned.split("\\s+");
            if (parts.length > 0) {
                first = parts[0];
                last = parts[parts.length - 1];
            }
        }
        return new SynopsisMeta(src, length, first, last);
    }

    private static final class SynopsisMeta {
        final String source;
        final int length;
        final String firstWord;
        final String lastWord;
        SynopsisMeta(String source, int length, String firstWord, String lastWord) {
            this.source = source;
            this.length = length;
            this.firstWord = firstWord;
            this.lastWord = lastWord;
        }
    }

    // Explicit cache is handled by provider adapters via LlmClient.ensureCachedContent
}