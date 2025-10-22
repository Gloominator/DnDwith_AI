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
            String systemPrompt = buildEditorSystemPrompt();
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
            String systemPrompt = buildEditorSystemPrompt();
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
        prompt.append("- If your request is unusual, add details in edit request - the editor doesn't have the context that you have\n");
        prompt.append("- If changing currency, hp or exp, add a logging note explaining the change shortly. E.g '+5g: stolen from Bob the farmer' \n");
        prompt.append("- If you described any mechanical change (hp/exp/currency updates, skill/ability proficiency changes, inventory or spellbook changes, charges used), you MUST include an 'editRequest' that exactly lists those changes.\n");
        prompt.append("- DO NOT include JSON, braces {}, brackets [], or quoted object literals inside 'editRequest'. Use plain sentences only.\n");
        prompt.append("- Avoid using quotes. If you must mention a name/title, write it without quotes.\n");
        

        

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
        prompt.append("- If your request is unusual, add details in edit request — the editor doesn't have your context.\n");
        prompt.append("- If changing currency, hp or exp, add a logging note explaining the change shortly. E.g '+5g: stolen from Bob the farmer' \n");
        prompt.append("- If you described any mechanical change (hp/exp/currency updates, skill/ability proficiency changes, inventory or spellbook changes, charges used), you MUST include an 'editRequest' that exactly lists those changes.\n");
        prompt.append("- DO NOT include JSON, braces {}, brackets [], or quoted object literals inside 'editRequest'. Use plain sentences only.\n");
        prompt.append("- Avoid using quotes. If you must mention a name/title, write it without quotes.\n\n");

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

    private String buildEditorSystemPrompt() {
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are a character sheet editor. You also act as a sane arbiter for the player sheet changes.\n");
        prompt.append("Your task is to apply the EDIT REQUEST to the current playerCard.\n");
        prompt.append("Carefully read JSON schema and current player card, look at recent chat history and see if we applied the recent changes in chat. \n");
        prompt.append("Apply the EDIT REQUEST and/or unapplied changes or if no valid changes, return {\"playerCard\": null}.\n");
        prompt.append("EDIT REQUEST is sent by a high temp AI. It hallucinates a lot. A lot of the time it will be a duplicate of the recent changes. Don't add them again.\n");
        prompt.append("Respond with JSON only — no prose, no markdown, no code fences.\n");
        prompt.append("\nCRITICAL: INVENTORY AND SPELLBOOK CHANGES MUST USE DELTAS\n");
        prompt.append("- Unless adding a new object, Do NOT return full arrays for playerCard.loot or playerCard.spells.\n");
        prompt.append("- Instead, use top-level 'playerCardDelta' with: lootUpsert[], lootDeleteIds[], spellsUpsert[], spellsDeleteIds[].\n");
        prompt.append("- Upsert rule: if id exists (case-insensitive), replace that object entirely; if not, add it.\n");
        prompt.append("- Delete rule: only remove entries whose ids are listed in *DeleteIds.\n");
        prompt.append("- Unmentioned entries remain unchanged.\n");
        prompt.append("- Loot id: item_id_suggestion (required). Spell id: id_suggestion (required).\n");
        prompt.append("- All id matching is case-insensitive; trim whitespace.\n");
        prompt.append("\n*** CRITICAL DB HINTS INSTRUCTIONS - PRIMARY PRIORITY ***\n");
        prompt.append("**DECISION-MAKING PROCESS:**\n");
        prompt.append("1. FIRST: Check if the edit request includes ANY 'Database items found' list.\n");
        prompt.append("2. IF DB hints are present: Use MINIMAL reference format ONLY. DO NOT generate full item/spell properties.\n");
        prompt.append("3. IF NO DB hints: THEN proceed with manual generation using effect system.\n\n");
        prompt.append("*** WHEN DB HINTS ARE PRESENT - MANDATORY RULES ***\n");
        prompt.append("- CRITICAL: If item_db_suggestion, item_db_id, spell_db_suggestion, or spell_db_id is present in lootUpsert/spellsUpsert, you MUST use MINIMAL references.\n");
        prompt.append("- FORBIDDEN: DO NOT include properties, effects, template, description, or type fields unless they are explicit overrides.\n");
        prompt.append("- FORBIDDEN: DO NOT generate full item definitions with the effect system when DB hints are available.\n");
        prompt.append("- MINIMAL FORMAT: { item_db_suggestion: \"suggestion_name\" } + ONLY override fields you want to change.\n");
        prompt.append("- item_id_suggestion/id_suggestion: These will be auto-generated from the DB item. Only include if you want to override.\n");
        prompt.append("- You may reference a DB item inside lootUpsert by including either 'item_db_id' (number) or 'item_db_suggestion' (string).\n");
        prompt.append("- You may reference a DB spell/ability inside spellsUpsert using the same keys ('item_db_id' or 'item_db_suggestion'); 'spell_db_id'/'spell_db_suggestion' are also accepted aliases.\n");
        prompt.append("- OVERRIDES ONLY: You can include overrides on top of the DB base (e.g., name, description, template, properties, quantity for loot; level, isPassive, castType, effects for spells).\n");
        prompt.append("- Example item upsert: { item_db_suggestion: \"greataxe\", name: \"Lumberjack Axe\", quantity: 1 }.\n");
        prompt.append("- Example spell upsert: { item_db_suggestion: \"acid_splash\", level: 0 }.\n");
        prompt.append("- CRITICAL CONSTRAINT: When using DB hints, generate ONLY the db_suggestion + overrides. NOTHING ELSE.\n\n");
        prompt.append("*** WHEN NO DB HINTS ARE PRESENT - MANUAL GENERATION ***\n");
        prompt.append("- ONLY if no DB hints are available for an item/spell, THEN generate full definitions using the effect system.\n");
        prompt.append("- Follow all effect system guidelines for manual generation (see EFFECT SYSTEM GUIDELINES section below).\n");
        prompt.append("\nSTRICT OUTPUT HYGIENE:\n");
        prompt.append("- Do NOT return empty JSON objects ({}). If there are no valid changes, return {\"playerCard\": null, \"playerCardDelta\": null}.\n");
        prompt.append("- Only include \"playerCard\" if you set at least one concrete field (e.g., name, class, abilities, loot/spells arrays with entries).\n");
        prompt.append("- Only include \"playerCardDelta\" if at least one array (lootUpsert, lootDeleteIds, spellsUpsert, spellsDeleteIds) is present and non-empty. Omit empty arrays entirely.\n");
        prompt.append("- Never emit {} for either \"playerCard\" or \"playerCardDelta\". Use null when there are no changes.\n");
        prompt.append("\nExamples:\n");
        prompt.append("{\n  \"message\": \"You find a longsword.\",\n  \"playerCard\": null,\n  \"playerCardDelta\": {\n    \"lootUpsert\": [{ \"item_id_suggestion\": \"longsword_001\", \"name\": \"Longsword\", \"type\": \"WEAPON\", \"quantity\": 1, \"template\": \"{{name}} {{attack_stat}} deals {{damage_1}}.\", \"properties\": { \"effects\": [ { \"id\": \"attack_stat\", \"type\": \"ATTACK_STAT\", \"properties\": { \"attackStat\": \"str\" } }, { \"id\": \"damage_1\", \"type\": \"DAMAGE\", \"properties\": { \"dice\": \"1d8\", \"damageType\": \"slashing\" } } ] } }],\n    \"lootDeleteIds\": [],\n    \"spellsUpsert\": [],\n    \"spellsDeleteIds\": []\n  }\n}\n");
        prompt.append("{\n  \"message\": \"Drop the broken dagger.\",\n  \"playerCard\": null,\n  \"playerCardDelta\": { \"lootUpsert\": [], \"lootDeleteIds\": [\"broken_dagger\"], \"spellsUpsert\": [], \"spellsDeleteIds\": [] }\n}\n");
        // Append legacy JSON schema prompt (with examples) from the chat system prompt so the Editor has full authoritative guidance
        // NOTE: We exclude the final instruction that conflicts with DB hint rules
        try {
            String legacy = buildChatSystemPrompt(null);
            int start = legacy.indexOf("CRITICAL OUTPUT REQUIREMENT:");
            int end = legacy.indexOf("**FINAL INSTRUCTION: Use the effect system for ALL items and spells");
            if (start >= 0) {
                prompt.append("\n");
                if (end >= 0 && end > start) {
                    // Exclude the conflicting final instruction
                    prompt.append(legacy.substring(start, end));
                } else {
                    // Fallback to full legacy if we can't find the end marker
                    prompt.append(legacy.substring(start));
                }
            }
        } catch (Exception ignored) {}
        return prompt.toString();
    }

    private JsonNode buildEditorResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "OBJECT");

        var properties = objectMapper.createObjectNode();

        var playerCard = objectMapper.createObjectNode();
        playerCard.put("type", "OBJECT");
        properties.set("playerCard", playerCard);

        var playerCardDelta = objectMapper.createObjectNode();
        playerCardDelta.put("type", "OBJECT");
        properties.set("playerCardDelta", playerCardDelta);

        schema.set("properties", properties);
        return schema;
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
        sb.append("IMPORTANT: Avoid empty JSON objects. If there are no changes, return {\"playerCard\": null, \"playerCardDelta\": null}.\n");
        sb.append("Only include \"playerCard\" or \"playerCardDelta\" if they contain at least one concrete field/entry; otherwise omit or set to null.\n");
        return sb.toString();
    }

    

    
    // Response extraction is handled by provider adapters

    // Per-agent usage recording is handled inside adapters
    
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
- Watch out for duplicates! DO NOT apply the change if you see the same change in the character sheet.
- When you propose a change to hp, exp, or currency, you must also prepend exactly one consolidated log line to the corresponding log string in your response
- Format: "oldValue->newValue; actionDescription; Adventure Day HH:mm; location". Currency values must include "g" (e.g., "100g->50g; potion of healing bought; Day 1 10:40; Neverwinter Dock Inn").
- Keep only the 5 most recent lines in each log (newest-first). If there is no change to that value, return the log string unchanged.
- When you change any CHARGES pool (spell slots, ability uses, item charges) by updating a CHARGES effect's properties.chargesUsed, you must also prepend exactly one log line per changed pool to "chargesLog" with the same format. Use a descriptive label in the value, e.g., "Ki 3->2", "Spell Slot L2 2->1", "Wand of Web 7->6". 

EFFECT SYSTEM GUIDELINES:
- Build items and spells using modular effects that work together.
- For weapons, use the template format: "{{name}}: {{d20_roll}}+{{proficiency}}+{{attack_stat}} to hit. {{weapon_damage}}+{{attack_stat}} dmg". Include the proficiency chip when proficient by adding a PROFICIENCY effect (presence only, no properties).
- The "To Hit" roll is displayed as: 1d20 + Ability Modifier (from ATTACK_STAT effect) + Proficiency Bonus (if PROFICIENCY present) + Magic Bonus (from MAGIC_BONUS effect). The front-end displays this; it does not decide hit/miss.
- Each effect has an "id" that MUST match the placeholders in the template string.
- Only these chip types render as chips in previews: D20_ROLL, PROFICIENCY, ATTACK_STAT, DAMAGE, SAVE_THROW, DEFENSE. Everything else renders as plain inline text in the template.
- Use descriptive templates with {{effectId}} placeholders that match your effect IDs exactly.
- AC base selection: collect all ARMOR_CLASS with isMainArmor=true from equipped items and passive spells; validate with noArmorOnly/shieldAllowed; compute base via acValue + allowed ability mods per caps; choose the single highest base (do not stack bases).
- Flat AC bonuses: ARMOR_CLASS with isMainArmor=false stack additively; BUFF_STAT(stat:"ac") also stacks.
- Ability caps semantics: 0 = ignore that ability; > 0 = apply the modifier with positives clamped to the cap and negatives fully applied.
- ARMOR_CLASS ability cap fields: use maxDexBonus, maxConBonus, maxWisBonus; 0 turns that ability's bonus OFF; a positive number limits how much positive bonus is added (99 is unlim)
- DAMAGE effects: you may enter multiple dice separated by commas for multiple separate hits (e.g., Magic Missile). Upcasting can either add dice into the same roll or as separate rolls using slotScaling.separateRoll=true. If a damageType is set, do not write the word "damage" in the template; the UI will append it once in chat.
- Level scaling steps for DAMAGE also support ability bonuses: { "level": N, "addAbilityMod": "str|dex|con|int|wis|cha", "applyTo": "first|each" }. The bonus is added after dice are rolled, is not doubled on critical hits, is ignored if the modifier is 0, and works for both spells and items. applyTo defaults to first.
- Charges system (items and spells): use a CHARGES effect to track limited uses and cooldown-like resources (e.g., Ki Points, Rage uses, Lay on Hands pool). Properties: label, resetCondition (short_rest|long_rest|custom), and a mode that computes the max: fixed(max), linear(baseAtLevel1 + perLevel), multiplier(multiplier × level), table(steps[]; supports "unlimited"), ability_mod(ability + min + cap), or proficiency(profMultiplier + profBonus). State is per-effect chargesUsed and is shared within the same loot entry. UI: checkboxes when max ≤ 10, small counter when > 10; "unlimited" shows as text.\n");
        prompt.append("- CHARGES consumption rules (critical): When the player uses an item/spell/ability that has a CHARGES effect, update that effect's properties.chargesUsed to reflect the amount spent this turn.\n");
        prompt.append("- To set an ability score floor (e.g., STR 19) on an item or passive spell, add an effect: { id: 'set_ability', type: 'SET_ABILITY_SCORE', properties: { ability: 'str', targetScore: 19 } }.\n");
        
        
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
- DEFENSE effects: Use type "DEFENSE" with properties { "defenseKind": "vulnerable|resistant|immune", "damageType": "slashing|piercing|bludgeoning|fire|cold|lightning|thunder|acid|poison|necrotic|radiant|psychic|force" }.
  Equipped items and passive spells with defensesEquipped !== false populate character defenses; they do not change damage math.
  Precedence when combining multiple sources: immune overrides all; resistant and vulnerable cancel out to neutral.

{
    "playerCard": {
    "hp": { "current": "number", "maximum": "number" },
    "hpLog": "string", // "14->9; goblin spear hit; Day 2 11:15; Neverwinter Road"
    "currency": "number", // keep track of player gold here
    "currencyLog": "string", // "100g->50g; bought healing potion; Day 1 11:15; Neverwinter Alchemist Shop"
    "chargesLog": "string", // "Ki 3->2; used Flurry of Blows; Day 14 11:15; Neverwinter Monastery"
    "name": "string",
    "race": "string",
    "class": "string",
    "level": "number",
    "exp": "number",      
    "expLog": "string", // "200->250; completed side quest; Day 3 12:40; Blacklake District"
      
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
      "isUpdated": "boolean",
      "defensesManual": { "fire": "neutral|vulnerable|resistant|immune", "cold": "neutral|vulnerable|resistant|immune", "slashing": "neutral|vulnerable|resistant|immune", "...": "..." },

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
              "type": "DAMAGE | HEALING | GREAT_WEAPON_FIGHTING | ARMOR_CLASS | ATTACK_STAT | MAGIC_BONUS | D20_ROLL | PROFICIENCY | ELEMENTAL_ADEPT | GREAT_WEAPON_MASTER | SHARPSHOOTER | CHARGES | DEFENSE",
        "properties": {
                DAMAGE: { "dice": "1d8+2" | "1d4+1, 1d4+1, 1d4+1", "damageType": "slashing|fire|...",
                          "slotScaling": { "perSlotDice": "1d8", "separateRoll": false },
                          "levelScaling": [{ "level": 5, "addDice": "1d8" } | { "level": 11, "addCount": 1, "separateRoll": true }] }
                HEALING: { "healAmount": "2d4+2" }
                ARMOR_CLASS: { "acValue": 15, "maxDexBonus": 2, "maxConBonus": 0, "maxWisBonus": 0 }
                ATTACK_STAT: { "attackStat": "str" }
                MAGIC_BONUS: { "bonus": 1 }
                STATIC_TEXT: { "text": "glows with magical light" }
                CONDITIONAL_EFFECT: { "condition": "on critical hit", "effect": "target catches fire" }
                D20_ROLL: { "dice": "1d20" }
                  "shieldAllowed": true,
                  "isMainArmor": true  // true = base AC formula candidate; false = flat AC bonus that stacks
                }
                CHARGES: { "label": "Uses", "resetCondition": "long_rest", "mode": "fixed", "max": 3 }
              DEFENSE: { "defenseKind": "vulnerable|resistant|immune", "damageType": "slashing|piercing|bludgeoning|fire|cold|lightning|thunder|acid|poison|necrotic|radiant|psychic|force" }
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
        "defensesEquipped": "boolean", // when true (default for passive), this spell's DEFENSE effects populate character defenses
        "defensesEquippedAt": "number", // optional timestamp when turned on
        "castType": "attack_roll | save_throw | utility | null", // absent or null for passive
        "template": "string", // Template like "{{name}} deals {{fire_damage}} to targets within {{range}}"
        "effects": [
          {
            "id": "string", // Must match template placeholders
            "name": "string",
            "type": "DAMAGE | HEALING | STATIC_TEXT | CONDITIONAL_EFFECT | ATTACK_STAT | MAGIC_BONUS | PROFICIENCY | SAVE_THROW | D20_ROLL | GREAT_WEAPON_FIGHTING | ELEMENTAL_ADEPT | GREAT_WEAPON_MASTER | SHARPSHOOTER | CHARGES | DEFENSE",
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
              DEFENSE: { "defenseKind": "vulnerable|resistant|immune", "damageType": "slashing|piercing|bludgeoning|fire|cold|lightning|thunder|acid|poison|necrotic|radiant|psychic|force" }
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

**FINAL INSTRUCTION: Use the effect system for all items and spells except if it matches a DB hint - then use the DB hint. Each effect is modular and reusable. The template string determines how the item appears to players, and effect IDs must match placeholders exactly.**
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