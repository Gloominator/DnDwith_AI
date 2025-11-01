package com.dndwithai.service;

import com.dndwithai.config.GeminiConfig;
import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.fasterxml.jackson.databind.JsonNode;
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
    
    private boolean isApiKeyConfigured() {
        String apiKey = geminiConfig.getKey();
        boolean configured = apiKey != null && !apiKey.isEmpty() && !apiKey.equals("NOT_SET");
        
        return configured;
    }
    
    

    // ===== New: Two-agent flow helpers =====
    
    private final OnboardingService onboardingService;

    public String callNarrativeAI(String sessionId, List<ChatMessage> messages, String cachedPreferences, String synopsis) {
        try {
            String systemPrompt = buildNarrativeSystemPrompt(cachedPreferences, synopsis);
            // Append Character Creation block while onboarding is NOT completed
            if (!onboardingService.isOnboardingCompleted(sessionId)) {
                systemPrompt = systemPrompt + "\n\n" + buildNewCampaignCreationBlock();
            }
            String userPrompt = buildNarrativeUserPrompt(messages, synopsis);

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
            log.error("Error calling narrative AI", e);
            // Minimal fallback JSON (no edit request)
            return "{\n  \"message\": \"⚠️ Connection error with the DM. Please try again later.\"\n}";
        }
    }

    public String callSessionZeroAI(String sessionId, List<ChatMessage> messages, String cachedPreferences, String synopsis, String currentPlayerCardJson) {
        try {
            String systemPrompt = buildSessionZeroSystemPrompt(cachedPreferences, synopsis);
            String userPrompt = buildSessionZeroUserPrompt(messages, currentPlayerCardJson);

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
                .temperature(0.3)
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
            return "{\n  \"playerCard\": null\n}";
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
                .temperature(0.0)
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
                    dumpAgentPrompts(sessionId, TokenUsageService.Agent.OTHER, "EXPLICIT", systemPrompt, userPrompt, cacheName);
                    // Use unstructured output (no response schema)
                    return callGeminiAPIWithCacheEditor(sessionId, cacheName, userPrompt, null);
                }
            } catch (Exception ex) {
                log.error("Failed to use explicit cache for item-creator, falling back to implicit path", ex);
            }

            dumpAgentPrompts(sessionId, TokenUsageService.Agent.OTHER, "IMPLICIT", systemPrompt, userPrompt, null);
            LlmClient client = llmRouter.resolve(null, null);
            var req = LlmRequest.builder()
                .sessionId(sessionId)
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .temperature(0.5)
                .maxOutputTokens(8000)
                .responseSchema(null)
                .mimeJson(true)
                .agent(TokenUsageService.Agent.OTHER)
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
                .temperature(0.0)
                .maxOutputTokens(8000)
                .mimeJson(true)
                .agent(TokenUsageService.Agent.OTHER)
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

    private String buildNarrativeSystemPrompt(String cachedPreferences, String synopsis) {
        StringBuilder prompt = new StringBuilder();

        prompt.append("You are a Dungeon Master (DM). Produce narrative and a character sheet editRequest.\n\n");
        prompt.append("ABSOLUTELY CRITICAL: Always double-check that you don't tell what the player character doesn't know: e.g proper names and details, names of characters and places that the character sees for the first time.\n\n");
        prompt.append("CRITICAL: OUTPUT FORMAT:\n");
        prompt.append("- !!!Return a JSON object with fields: 'message' (string) and 'editRequest' (string)!!!\n");
        prompt.append("- message: ≤ 180 words; no meta/policy.\n\n");
          
        prompt.append("EDIT REQUEST:\n");
        prompt.append("- 'editRequest' must be a short natural-language instruction list to the Editor.\n");
        prompt.append("- Use concise sentences. E.g: 'Add a dagger and leather armor. Set HP to 9.'\n");
        prompt.append("- CRITICAL: If you request to add a standard D&D item/spell/passive etc, just mention its name, AND NOTHING ELSE.\n");
        prompt.append("- Only explain what to add in detail if the entity is homebrewed/custom.\n");
        prompt.append("- If you described any mechanical change (hp/exp/currency updates, skill/ability proficiency changes, inventory or spellbook changes, charges used), you MUST include an 'editRequest' that exactly lists those changes.\n");
        prompt.append("- If changing currency, hp or exp, add a logging note explaining the change shortly. E.g '+5g: stolen from Bob the farmer' \n");
        prompt.append("- DO NOT include JSON, braces {}, brackets [], or quoted object literals inside 'editRequest'. Do not add any details if the entity is standard.\n");
        
        // Inline roll badges (explicit markup for the chat renderer)
        prompt.append("ROLL BADGES (IMPORTANT):\n");
        prompt.append("- When you want the player to make a roll, wrap the roll request in double square brackets so it becomes a clickable badge in chat.\n");
        prompt.append("- Minimal supported forms:\n");
        prompt.append("  [[Persuasion]]\n");
        prompt.append("  [[Persuasion|dc=15]]\n");
        prompt.append("  [[DEX save|dc=15]]\n");
        prompt.append("  [[1d20+5]] (any XdY(+/-Z) is supported, e.g., [[1d6-1]], [[3d8+2]])\n");
        prompt.append("- Optional keys: dc, adv, comment. Example: [[Persuasion|dc=15 adv=adv comment=\"Seduce the guard\"]]\n");
        prompt.append("- adv=adv → advantage\n");
        prompt.append("- adv=dis → disadvantage\n");
        prompt.append("- omitted or adv=none → no advantage (normal)\n");
        prompt.append("- Do not invent parameters you don't know. If DC is unknown, omit it.\n");
        prompt.append("- Keep the surrounding prose natural, but always mark the roll with [[...]]. Everything inside [[ ]] shows as a rollable badge for the player.\n\n");
        

        if (cachedPreferences != null && !cachedPreferences.isEmpty()) {
            prompt.append("PLAYER PREFERENCES:\n");
            prompt.append(cachedPreferences).append("\n\n");
        }

        if (synopsis != null && !synopsis.isEmpty()) {
            prompt.append("ADVENTURE SYNOPSIS (SPOILER):\n");
            prompt.append(synopsis).append("\n\n");
        }

        prompt.append("Behavior: Ask only targeted follow-ups during character creation.\n");
        return prompt.toString();
    }

    private String buildSessionZeroSystemPrompt(String cachedPreferences, String synopsis) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are a DM to play a roleplaying game. This is Session 0. Do not start the game. Help the player integrate their character into the story and start the adventure smoothly.\n\n");
        prompt.append("CRITICAL: OUTPUT FORMAT:\n");
        prompt.append("- Return a JSON object with fields: 'message' (string) and 'editRequest' (string).\n");
        prompt.append("- 'message' ≤ 180 words; invite dialogue; no meta/policy.\n\n");

        // Align Session 0 editRequest rules with the main narrative DM to prevent structured payloads
        prompt.append("EDIT REQUEST:\n");
        prompt.append("- 'editRequest' must be a short natural-language instruction list to the Editor.\n");
        prompt.append("- Use concise sentences. E.g: 'Add a dagger and leather armor. Set HP to 9.'\n");
        prompt.append("- If you request to add a standard D&D item/spell, just mention its name, the editor will find it in the database. If the entity is not standard, explain what we are adding.\n");
        prompt.append("- If you described any mechanical change (hp/exp/currency updates, skill/ability proficiency changes, inventory or spellbook changes, charges used), you MUST include an 'editRequest' that exactly lists those changes.\n");
        prompt.append("- If changing currency, hp or exp, add a logging note explaining the change shortly. E.g '+5g: stolen from Bob the farmer' \n");
        prompt.append("- DO NOT include JSON, braces {}, brackets [], or quoted object literals inside 'editRequest'. Do not add any details if the entity is standard.\n");
     

        prompt.append("GUIDANCE:\n");
        prompt.append("- Look at the quiz results, adventure synopsis and player preferences.\n");
        prompt.append("- Look at the player's character and suggest improvements if necessary.\n");
        prompt.append("- Discuss where they would like to start the story; give options.\n");
        prompt.append("- Ask 2-3 targeted questions.\n");
        prompt.append("- Remind the player they can press the 'Start Game' button when ready.\n");
        prompt.append("- Remind they can add rules to Player Preferences if desired.\n");
        prompt.append("- Avoid dice rolls or gameplay; preparation only.\n\n");

        if (cachedPreferences != null && !cachedPreferences.isEmpty()) {
            prompt.append("PLAYER PREFERENCES:\n");
            prompt.append(cachedPreferences).append("\n\n");
        }
        if (synopsis != null && !synopsis.isEmpty()) {
            prompt.append("ADVENTURE SYNOPSIS (SPOILER):\n");
            prompt.append(synopsis).append("\n\n");
        }
        return prompt.toString();
    }

    private String buildSessionZeroUserPrompt(List<ChatMessage> messages, String currentPlayerCardJson) {
        StringBuilder sb = new StringBuilder();
        sb.append("CURRENT PLAYER CARD (JSON):\n");
        sb.append(currentPlayerCardJson == null || currentPlayerCardJson.isBlank() ? "{}" : currentPlayerCardJson).append("\n---\n");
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
        return """
NEW CAMPAIGN / CHARACTER CREATION:
- Ask the player if they want to provide their own character sheet; otherwise, guide character creation.

- Collect: race, class, level, name, background choices, 2 skill proficiencies (plus background), starting inventory, and spells appropriate to class/background.
- If any info is missing, propose sensible defaults. If player doesn't provide stats, use the standard array 15,14,13,12,10,8 and assign logically.
- Keep questions targeted (3-4 per turn). When finished, ask for final approval.
- DO NOT start the actual game; you are only creating a character now.
- When the user approves the character, ask them to press the "Keep character (start campaign)" button to start the game.
""";
    }

    private String buildNarrativeUserPrompt(List<ChatMessage> messages, String synopsis) {
        StringBuilder sb = new StringBuilder();
        if (synopsis != null && !synopsis.isEmpty()) {
            sb.append("Adventure Synopsis (SPOILER):\n");
            sb.append(synopsis).append("\n---\n");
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
        sb.append("CURRENT PLAYER CARD (JSON):\n");
        sb.append(currentPlayerCardJson == null ? "{}" : currentPlayerCardJson).append("\n---\n");
        sb.append("EDIT REQUEST (natural language):\n");
        sb.append(editRequestText == null ? "none" : editRequestText).append("\n");
        sb.append("Include concise descriptions, types, templates, and effects when relevant.\n");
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
            return callGeminiAPIWithTemperature(systemPrompt, userPrompt, 0.0);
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
In keyRelationships section, include the NPCs that the player character knows, key events that have happened between them and the player and their relationship.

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

            // Derived metadata to confirm what the model "sees"
            boolean hasPrefsSys = systemPrompt != null && systemPrompt.contains("PLAYER PREFERENCES:");
            boolean hasPrefsUser = userPrompt != null && userPrompt.contains("PLAYER PREFERENCES:");
            boolean hasSynopsisSys = systemPrompt != null && systemPrompt.contains("ADVENTURE SYNOPSIS (SPOILER):");
            boolean hasSynopsisUser = userPrompt != null && userPrompt.contains("Adventure Synopsis (SPOILER):");
            boolean hasDmInstruction = systemPrompt != null && systemPrompt.startsWith("You are a Dungeon Master (DM)");

            root.put("preferencesInSystem", hasPrefsSys);
            root.put("preferencesInUser", hasPrefsUser);
            root.put("synopsisInSystem", hasSynopsisSys);
            root.put("synopsisInUser", hasSynopsisUser);
            root.put("dmInstructionPresent", hasDmInstruction);

            // Extract synopsis snippet and basic tokens (first/last words) for validation
            var synopsisMeta = extractSynopsisMeta(systemPrompt, userPrompt);
            if (synopsisMeta != null) {
                root.put("synopsisSource", synopsisMeta.source);
                root.put("synopsisLength", synopsisMeta.length);
                root.put("synopsisFirstWord", synopsisMeta.firstWord == null ? "" : synopsisMeta.firstWord);
                root.put("synopsisLastWord", synopsisMeta.lastWord == null ? "" : synopsisMeta.lastWord);
            } else {
                root.put("synopsisSource", "none");
                root.put("synopsisLength", 0);
                root.put("synopsisFirstWord", "");
                root.put("synopsisLastWord", "");
            }

            String json = objectMapper.writeValueAsString(root);
            Files.writeString(out, json);
        } catch (Exception e) {
            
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