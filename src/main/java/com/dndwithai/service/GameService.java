package com.dndwithai.service;

import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.request.ChatRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

@Service
@Slf4j
@RequiredArgsConstructor
public class GameService {
    
    private final AIService aiService;
    private final ObjectMapper objectMapper;
    private final ResponseSanitizer responseSanitizer;
    private final OnboardingService onboardingService;
    private static final int MAX_PREFERENCES_LEN = 60_000; // shared cap per tab
    private static final int MAX_SYNOPSIS_LEN = 60_000; // shared cap per tab
    private final Map<String, String> preferencesCache = new ConcurrentHashMap<>();
    private final Map<String, String> synopsisCache = new ConcurrentHashMap<>();
    private final Map<String, Boolean> sessionZeroCompleted = new ConcurrentHashMap<>();
    
    public String processGameChat(ChatRequest request) {
        try {
            String sessionId = request.getSessionId();
            List<ChatMessage> messages = request.getMessages();
            log.info("Processing game chat for session: {}", sessionId);

            // Handle preferences update/clear
            if (Boolean.TRUE.equals(request.getPreferencesUpdated())) {
                String incoming = request.getPreferences() == null ? "" : request.getPreferences();
                String normalized = normalizePreferences(incoming);
                if (normalized.isEmpty()) {
                    preferencesCache.remove(sessionId);
                    log.info("[Prefs] Cleared cached preferences for session {}", sessionId);
                } else {
                    preferencesCache.put(sessionId, normalized);
                    log.info("[Prefs] Updated cached preferences for session {}:\n{}", sessionId, normalized);
                }
            }

            // Handle synopsis update/clear (narrative-only context)
            if (Boolean.TRUE.equals(request.getSynopsisUpdated())) {
                String incoming = request.getSynopsis() == null ? "" : request.getSynopsis();
                String normalized = normalizeSynopsis(incoming);
                if (normalized.isEmpty()) {
                    synopsisCache.remove(sessionId);
                    log.info("[Synopsis] Cleared cached synopsis for session {}", sessionId);
                } else {
                    synopsisCache.put(sessionId, normalized);
                    log.info("[Synopsis] Updated cached synopsis for session {} ({} chars)", sessionId, normalized.length());
                }
            }

            String cachedPreferences = preferencesCache.get(sessionId);
            String cachedSynopsis = synopsisCache.get(sessionId);
            
            boolean isSessionZero = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
            // DM agent (schema-enforced) or Session 0 agent
            String narrativeJson = isSessionZero
                    ? aiService.callSessionZeroAI(sessionId, messages, cachedPreferences, cachedSynopsis)
                    : aiService.callNarrativeAI(sessionId, messages, cachedPreferences, cachedSynopsis);
            log.debug("Narrative response: {}", narrativeJson);

            // Fix/sanitize narrative JSON, then parse
            String narrativeFixed = attemptJsonFix(normalizeQuotesAndBackticks(narrativeJson));
            objectMapper.readTree(narrativeFixed); // validate

            String messageOut;
            String editRequestText = null;
            try {
                var node = objectMapper.readTree(narrativeFixed);
                messageOut = node.path("message").asText("");
                if (node.has("editRequest") && !node.get("editRequest").isNull()) {
                    editRequestText = node.get("editRequest").asText();
                }
            } catch (Exception parseEx) {
                log.error("Failed parsing narrative JSON", parseEx);
                return createErrorResponse("Unable to parse DM response");
            }

            // Sanitize edit request to prevent accidental structured payloads breaking downstream prompts
            editRequestText = sanitizeEditRequestForEditor(editRequestText);
            boolean hasEdit = editRequestText != null && !editRequestText.trim().isEmpty() && !"none".equalsIgnoreCase(editRequestText.trim());

            // Only call the Editor when a non-empty, non-"none" edit request exists
            if (!hasEdit) {
                var result = objectMapper.createObjectNode();
                result.put("message", messageOut);
                result.putNull("playerCard");
                String combined = objectMapper.writeValueAsString(result);
                String sanitized = responseSanitizer.sanitize(combined, sessionId);
                objectMapper.readTree(sanitized);
                boolean isSessionZeroLocal = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
                dumpSanitizedResponse(sessionId, isSessionZeroLocal ? "session0" : "chat", sanitized);
                return sanitized;
            }

            // Editor call with client-provided currentPlayerCard (source of truth for now)
            String currentPlayerCard = request.getCurrentPlayerCard();
            if (currentPlayerCard == null || currentPlayerCard.isBlank()) currentPlayerCard = "{}";

            // Dump the natural-language editor request to logs
            dumpEditorRequest(sessionId, editRequestText);

            // Build short context: last 3 messages and optional adventure summary
            String summary = request.getSummery();
            // Exclude any system messages from the short context to avoid leaking frontend tasks
            List<ChatMessage> nonSystem = (messages == null)
                    ? java.util.Collections.emptyList()
                    : messages.stream()
                        .filter(m -> m != null && m.getRole() != null && !"system".equalsIgnoreCase(m.getRole().trim()))
                        .collect(java.util.stream.Collectors.toList());
            List<ChatMessage> last3 = nonSystem.size() > 3 ? nonSystem.subList(nonSystem.size() - 3, nonSystem.size()) : nonSystem;
            StringBuilder contextBuilder = new StringBuilder();
            contextBuilder.append("Recent messages (last 3):\n");
            for (ChatMessage m : last3) {
                contextBuilder.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
            }
            if (summary != null && !summary.isBlank()) {
                contextBuilder.append("---\nAdventure summary:\n").append(summary).append("\n");
            }

            String shortContext = contextBuilder.toString();
            String editorJson = aiService.callCharacterEditorAI(sessionId, currentPlayerCard, editRequestText, shortContext);
            log.debug("Editor response: {}", editorJson);

            // Dump raw editor JSON response to logs
            dumpEditorResponse(sessionId, editorJson);

            String editorFixed = attemptJsonFix(editorJson);
            // Detect degraded fixes (parsed but likely truncated or missing critical data)
            boolean degraded = isDegradedEditorJson(editorJson, editorFixed);
            try {
                var editorNode = objectMapper.readTree(editorFixed);
                var playerCardNode = editorNode.get("playerCard");
                var playerCardDeltaNode = editorNode.get("playerCardDelta");

                var baseResult = objectMapper.createObjectNode();
                baseResult.put("message", messageOut);
                if (playerCardNode == null || playerCardNode.isNull()) {
                    baseResult.putNull("playerCard");
                } else {
                    baseResult.set("playerCard", playerCardNode);
                }
                if (playerCardDeltaNode != null && !playerCardDeltaNode.isNull()) {
                    baseResult.set("playerCardDelta", playerCardDeltaNode);
                } else {
                    baseResult.putNull("playerCardDelta");
                }
                String baseCombined = objectMapper.writeValueAsString(baseResult);
                String baseSanitized = responseSanitizer.sanitize(baseCombined, sessionId);
                objectMapper.readTree(baseSanitized); // validate

                if (degraded || isShittyEditorPayload(editorJson, editorFixed, baseResult)) {
                    log.warn("Editor JSON appears degraded; applying salvage and invoking delta-only repair (temp=0)");
                    // Split into applied portion and broken tail
                    SplitParts parts = splitAppliedAndBroken(editorJson);
                    String appliedPortion = parts.appliedJson;
                    String brokenTail = parts.brokenTail;
                    if (appliedPortion == null || appliedPortion.isBlank()) {
                        appliedPortion = baseCombined; // fallback to already parsed base
                    }

                    String repaired = aiService.callEditorRepair(sessionId, currentPlayerCard, editRequestText, shortContext, appliedPortion, brokenTail,
                            buildEditorErrorSummary(editorJson, editorFixed));
                    try {
                        var repairedNode = objectMapper.readTree(repaired);
                        var merged = mergeDeltaOnly(baseResult, repairedNode);
                        String finalCombined = objectMapper.writeValueAsString(merged);
                        String finalSanitized = responseSanitizer.sanitize(finalCombined, sessionId);
                        objectMapper.readTree(finalSanitized);
                        boolean isSessionZeroLocal = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
                        dumpSanitizedResponse(sessionId, isSessionZeroLocal ? "session0" : "chat", finalSanitized);
                        return finalSanitized;
                    } catch (JsonProcessingException ignore) {
                        log.error("Repair agent returned invalid JSON; salvaging deltas and warning");
                        // Attempt to salvage from repaired string as delta-only, else just warn
                        String salvaged = trySalvageDeltaAndWarn(messageOut, baseResult, repaired, sessionId);
                        boolean isSessionZeroLocal2 = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
                        dumpSanitizedResponse(sessionId, isSessionZeroLocal2 ? "session0" : "chat", salvaged);
                        return salvaged;
                    }
                }

                boolean isSessionZeroLocal3 = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
                dumpSanitizedResponse(sessionId, isSessionZeroLocal3 ? "session0" : "chat", baseSanitized);
                return baseSanitized;
            } catch (JsonProcessingException jsonEx) {
                log.error("Editor JSON validation failed", jsonEx);
                log.error("Fixed editor response that failed validation: {}", editorFixed);

                // Deterministic repair pass using AI at temperature 0
                String repaired = aiService.callJsonRepair(editorFixed, jsonEx.getMessage());
                try {
                    var repairedNode = objectMapper.readTree(repaired);
                    var playerCardNode = repairedNode.get("playerCard");
                    var playerCardDeltaNode = repairedNode.get("playerCardDelta");

                    var result = objectMapper.createObjectNode();
                    result.put("message", messageOut);
                    if (playerCardNode == null || playerCardNode.isNull()) {
                        result.putNull("playerCard");
                    } else {
                        result.set("playerCard", playerCardNode);
                    }
                    if (playerCardDeltaNode != null && !playerCardDeltaNode.isNull()) {
                        result.set("playerCardDelta", playerCardDeltaNode);
                    } else {
                        result.putNull("playerCardDelta");
                    }
                    String combined = objectMapper.writeValueAsString(result);
                    String sanitized = responseSanitizer.sanitize(combined, sessionId);
                    objectMapper.readTree(sanitized);
                    log.info("Editor JSON successfully repaired by AI repair pass");
                    boolean isSessionZeroLocal4 = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
                    dumpSanitizedResponse(sessionId, isSessionZeroLocal4 ? "session0" : "chat", sanitized);
                    return sanitized;
                } catch (JsonProcessingException secondEx) {
                    log.error("AI repair pass failed to produce valid editor JSON", secondEx);
                    // Return message + warning if editor failed entirely
                    String minimal = String.format("{\n\"message\": %s,\n\"playerCard\": null\n}", objectMapper.writeValueAsString(appendWarning(messageOut)));
                    String sanitized = responseSanitizer.sanitize(minimal, sessionId);
                    dumpSanitizedResponse(sessionId, "chat", sanitized);
                    return sanitized;
                }
            }
            
        } catch (JsonProcessingException e) {
            log.error("Invalid JSON response from AI", e);
            // Return a fallback error response in the expected format
            return createErrorResponse("Unfortunately, an error occurred. Please try again.");
        } catch (Exception e) {
            log.error("Error processing game chat", e);
            return createErrorResponse("An unexpected error occurred. Please try again.");
        }
    }

    private void dumpEditorRequest(String sessionId, String editRequestText) {
        try {
            String dirName = "logs";
            Path dir = Paths.get(dirName);
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String fileName = String.format("editor_request_%s_%s.txt", sessionId, ts);
            Path out = dir.resolve(fileName);
            Files.writeString(out, editRequestText == null ? "" : editRequestText);
            log.info("Dumped editor request to {} ({} chars)", out.toAbsolutePath(), editRequestText == null ? 0 : editRequestText.length());
        } catch (Exception e) {
            log.warn("Failed to dump editor request: {}", e.toString());
        }
    }

    private void dumpEditorResponse(String sessionId, String editorJson) {
        try {
            String dirName = "logs";
            Path dir = Paths.get(dirName);
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String fileName = String.format("editor_response_%s_%s.json", sessionId, ts);
            Path out = dir.resolve(fileName);
            Files.writeString(out, editorJson == null ? "" : editorJson);
            log.info("Dumped editor response to {} ({} chars)", out.toAbsolutePath(), editorJson == null ? 0 : editorJson.length());
        } catch (Exception e) {
            log.warn("Failed to dump editor response: {}", e.toString());
        }
    }
    
    public void markSessionZeroCompleted(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return;
        sessionZeroCompleted.put(sessionId, true);
        log.info("Marked Session 0 as completed for session {}", sessionId);
    }

    private String callSessionZeroAgent(String sessionId, List<ChatMessage> messages, String cachedPreferences, String synopsis) {
        // Deprecated: replaced by AIService.callSessionZeroAI; keep for compatibility if referenced
        return aiService.callSessionZeroAI(sessionId, messages, cachedPreferences, synopsis);
    }

    private void dumpSanitizedResponse(String sessionId, String kind, String json) {
        try {
            String dirName = "logs";
            Path dir = Paths.get(dirName);
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String safeKind = kind == null || kind.isBlank() ? "general" : kind.toLowerCase();
            String fileName = String.format("sanitized_response_%s_%s_%s.json", safeKind, sessionId, ts);
            Path out = dir.resolve(fileName);
            Files.writeString(out, json == null ? "" : json);
            log.info("Dumped sanitized {} response to {} ({} chars)", safeKind, out.toAbsolutePath(), json == null ? 0 : json.length());
        } catch (Exception e) {
            log.warn("Failed to dump sanitized response: {}", e.toString());
        }
    }
    
    public String generateSummary(String sessionId, List<ChatMessage> messages) {
        try {
            log.info("Generating summary for {} messages", messages.size());
            
            // Call AI service to generate summary
            String aiResponse = aiService.callSummarizeAI(sessionId, messages);
            
            // Log response size for debugging (avoid dumping large payloads)
            log.debug("Summary AI response length: {}", aiResponse.length());
            
            // Attempt the same JSON fixups we use for chat
            String fixedResponse = attemptJsonFix(aiResponse);
            String sanitized = responseSanitizer.sanitize(fixedResponse, sessionId);
            
            log.debug("Fixed summary response length: {}", sanitized.length());
            
            log.debug("Attempting to validate summary JSON...");
            try {
                objectMapper.readTree(sanitized); // Validate JSON
                log.debug("Summary JSON validation successful");
                dumpSanitizedResponse(sessionId, "summary", sanitized);
                return sanitized;
            } catch (JsonProcessingException jsonEx) {
                log.error("Summary JSON validation failed even after attempted fix", jsonEx);
                log.error("Fixed summary response that failed validation: {}", fixedResponse);
                
                // Deterministic repair pass using AI at temperature 0
                String repaired = aiService.callJsonRepair(fixedResponse, jsonEx.getMessage());
                try {
                    repaired = responseSanitizer.sanitize(repaired, sessionId);
                    objectMapper.readTree(repaired);
                    log.info("Summary JSON successfully repaired by AI repair pass");
                    dumpSanitizedResponse(sessionId, "summary", repaired);
                    return repaired;
                } catch (JsonProcessingException secondEx) {
                    log.error("AI repair pass failed to produce valid summary JSON", secondEx);
                    throw secondEx;
                }
            }
            
        } catch (JsonProcessingException e) {
            log.error("Invalid JSON response from summarize AI", e);
            return createSummaryErrorResponse();
        } catch (Exception e) {
            log.error("Error generating summary", e);
            return createSummaryErrorResponse();
        }
    }
    
    private String createErrorResponse(String errorMessage) {
        // Create a minimal valid game response for errors that doesn't override player data
        // Ensure a visible warning prefix and proper JSON string escaping
        String safe = errorMessage == null ? "" : errorMessage.trim();
        if (!safe.startsWith("⚠️")) {
            safe = "⚠️ " + safe;
        }
        try {
            String messageJson = objectMapper.writeValueAsString(safe);
            return String.format("{\n    \"message\": %s,\n    \"playerCard\": null\n}\n", messageJson);
        } catch (Exception e) {
            // Fallback simple escaping
            String escaped = safe.replace("\\", "\\\\").replace("\"", "\\\"");
            String errorJson = """
                {
                    "message": "%s",
                    "playerCard": null
                }
                """;
            return String.format(errorJson, escaped);
        }
    }
    
    private String createSummaryErrorResponse() {
        return """
            {
                "summery": {
                    "adventureHistory": "Unable to generate summary at this time.",
                    "keyRelationships": "",
                    "importantDecisions": ""
                }
            }
            """;
    }
    
    private String normalizePreferences(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.length() > MAX_PREFERENCES_LEN) {
            return trimmed.substring(0, MAX_PREFERENCES_LEN);
        }
        return trimmed;
    }

    private String normalizeSynopsis(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.length() > MAX_SYNOPSIS_LEN) {
            return trimmed.substring(0, MAX_SYNOPSIS_LEN);
        }
        return trimmed;
    }
    
    private String attemptJsonFix(String jsonResponse) {
        if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
            log.warn("Empty or null JSON response received");
            return jsonResponse;
        }
        
        String trimmed = jsonResponse.trim();
        
        // Remove markdown code blocks if present (e.g., ```json ... ```)
        if (trimmed.startsWith("```json") || trimmed.startsWith("```")) {
            log.info("Detected markdown code block, removing...");
            
            // Find the first newline after the opening ```
            int startIndex = trimmed.indexOf('\n');
            if (startIndex == -1) startIndex = trimmed.indexOf("```json") + 7; // Skip ```json
            else startIndex++; // Skip the newline
            
            // Find the last ``` before the end
            int endIndex = trimmed.lastIndexOf("```");
            
            if (startIndex > 0 && endIndex > startIndex) {
                trimmed = trimmed.substring(startIndex, endIndex).trim();
                log.info("Removed markdown code blocks, new length: {}", trimmed.length());
            } else {
                log.warn("Could not properly parse markdown code block structure");
            }
        }
        
        // Strip stray leading/trailing single backticks around JSON (e.g., `{"a":1}`)
        if ((trimmed.startsWith("`") && !trimmed.startsWith("```")) || trimmed.endsWith("`")) {
            log.info("Detected stray backticks, stripping from ends...");
            int start = 0;
            while (start < trimmed.length() && trimmed.charAt(start) == '`') start++;
            int end = trimmed.length() - 1;
            while (end >= start && trimmed.charAt(end) == '`') end--;
            if (end >= start) {
                trimmed = trimmed.substring(start, end + 1).trim();
                log.info("Removed stray backticks, new length: {}", trimmed.length());
            }
        }
        
        // Fix common issue where Gemini adds extra quotes and braces at the end
        // We should only fix VERY specific patterns and leave most JSON untouched
        String fixed = trimmed;
        
        // Pattern 1: ...}}"} -> ...}} (extra quote and brace after double closing braces)
        if (fixed.length() > 4 && 
            fixed.endsWith("\"}") && 
            fixed.charAt(fixed.length() - 3) == '}' && 
            fixed.charAt(fixed.length() - 4) == '}') {
            
            fixed = fixed.substring(0, fixed.length() - 2);
            log.info("Fixed JSON ending: removed extra quote and brace after double closing");
        }
        // Pattern 2: ...}"}}  -> ...}} (quote between closing braces)
        else if (fixed.length() > 4 && 
            fixed.endsWith("}") && 
            fixed.charAt(fixed.length() - 2) == '}' &&
            fixed.charAt(fixed.length() - 3) == '"' &&
            fixed.charAt(fixed.length() - 4) == '}') {
            
            fixed = fixed.substring(0, fixed.length() - 3) + "}}";
            log.info("Fixed JSON ending: removed quote between closing braces");
        }
        // Pattern 3: ...}}"} -> ...}} (single quote after proper closing, but no double brace before)
        else if (fixed.length() > 3 && fixed.endsWith("\"}") && fixed.charAt(fixed.length() - 3) == '}') {
            fixed = fixed.substring(0, fixed.length() - 2) + "}";
            log.info("Fixed JSON ending: removed extra quote after closing brace");
        }
        
        // All other patterns including ...world?"} are VALID and should not be touched!
        
        if (!fixed.equals(trimmed)) {
            log.info("JSON ending fixed: '{}' -> '{}'", 
                trimmed.substring(Math.max(0, trimmed.length() - 10)),
                fixed.substring(Math.max(0, fixed.length() - 10)));
            trimmed = fixed;
        }
        
        // Check for bracket/brace imbalances even in seemingly complete JSON
        try {
            // Try a quick parse to see if there are structure issues
            objectMapper.readTree(trimmed);
            return trimmed; // JSON is valid, return as-is
        } catch (JsonProcessingException e) {
            log.warn("JSON has structural issues, attempting repair: {}", e.getMessage());
            
            // Try to fix structural issues
            String structurallyFixed = fixJsonStructuralIssues(trimmed);
            
            try {
                // Validate the fix
                objectMapper.readTree(structurallyFixed);
                log.info("Successfully repaired JSON structural issues");
                return structurallyFixed;
            } catch (JsonProcessingException e2) {
                log.error("Could not repair JSON structural issues, falling back to truncation repair");
                
                // Fallback to original truncation logic
                if (!trimmed.endsWith("}")) {
                    log.warn("JSON appears to be truncated, attempting to fix");
                    
                    // Find the last valid JSON structure we can work with
                    int lastValidPosition = findLastValidJsonPosition(trimmed);
                    if (lastValidPosition > 0) {
                        String truncatedJson = trimmed.substring(0, lastValidPosition);
                        log.info("Truncated JSON to last valid position: {} characters", lastValidPosition);
                        
                        // Now properly close the JSON structure
                        String fixedStructure = closeJsonStructure(truncatedJson);
                        log.info("Attempted JSON fix by truncating and closing structure");
                        return fixedStructure;
                    }
                }
                
                // Final fallback: create minimal valid response
                log.warn("Could not repair JSON, using fallback response");
                return createErrorResponse("Response was truncated and could not be repaired");
            }
        }
    }

    private String normalizeQuotesAndBackticks(String json) {
        if (json == null) return null;
        String s = json.trim();
        // Remove outer single backticks if present
        if ((s.startsWith("`") && !s.startsWith("```")) || s.endsWith("`")) {
            int start = 0; while (start < s.length() && s.charAt(start) == '`') start++;
            int end = s.length() - 1; while (end >= start && s.charAt(end) == '`') end--;
            if (end >= start) s = s.substring(start, end + 1).trim();
        }
        return s;
    }

    private String sanitizeEditRequestForEditor(String edit) {
        if (edit == null) return null;
        String out = edit;
        // Replace smart quotes with plain quotes
        out = out.replace('\u201C', '"').replace('\u201D', '"').replace('\u2018', '\'').replace('\u2019', '\'');
        // If the string appears to contain a JSON or object literal, strip braces/brackets to plain text cues
        if (out.contains("{") || out.contains("[") || out.contains("}") || out.contains("]")) {
            // Replace braces/brackets with parentheses to avoid breaking JSON contexts downstream
            out = out.replace('{', '(').replace('}', ')').replace('[', '(').replace(']', ')');
        }
        // Collapse multiple spaces
        out = out.replaceAll("\\s+", " ").trim();
        return out;
    }
    
    private int findLastValidJsonPosition(String json) {
        // Work backwards to find the last complete field or value
        int braceCount = 0;
        int lastComma = -1;
        int lastCompleteField = -1;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            
            if (c == '{') {
                braceCount++;
            } else if (c == '}') {
                braceCount--;
            } else if (c == ',' && braceCount == 1) {
                lastComma = i;
            }
        }
        
        // If we found a comma at the top level, truncate after it
        if (lastComma > 0) {
            return lastComma;
        }
        
        // Otherwise, find the last complete string value
        int lastQuote = json.lastIndexOf("\"");
        if (lastQuote > 0) {
            // Find the matching opening quote
            boolean inString = false;
            for (int i = lastQuote - 1; i >= 0; i--) {
                if (json.charAt(i) == '"' && (i == 0 || json.charAt(i-1) != '\\')) {
                    // Check if this looks like a complete field: value pair
                    String segment = json.substring(i, lastQuote + 1);
                    if (segment.contains(":")) {
                        return lastQuote + 1;
                    }
                    lastQuote = i;
                    break;
                }
            }
        }
        
        return -1;
    }
    
    private String closeJsonStructure(String partialJson) {
        // Count open braces and brackets to close them properly
        int braceCount = 0;
        int bracketCount = 0;
        boolean inString = false;
        char prev = 0;
        
        // Track the position for detailed error analysis
        int position = 0;
        for (char c : partialJson.toCharArray()) {
            position++;
            if (c == '"' && prev != '\\') {
                inString = !inString;
            } else if (!inString) {
                if (c == '{') braceCount++;
                else if (c == '}') {
                    braceCount--;
                    // Check for unbalanced braces
                    if (braceCount < 0) {
                        log.warn("Unbalanced closing brace at position {}", position);
                        braceCount = 0; // Reset to prevent negative count
                    }
                }
                else if (c == '[') bracketCount++;
                else if (c == ']') {
                    bracketCount--;
                    // Check for unbalanced brackets  
                    if (bracketCount < 0) {
                        log.warn("Unbalanced closing bracket at position {}", position);
                        bracketCount = 0; // Reset to prevent negative count
                    }
                }
            }
            prev = c;
        }
        
        StringBuilder result = new StringBuilder(partialJson);
        
        // If we're in the middle of a string, close it
        if (inString) {
            result.append("\"");
            log.info("Closed unclosed string");
        }
        
        // Handle specific array/object structure issues
        // Look for common patterns that might cause bracket mismatches
        String jsonStr = result.toString();
        
        // Find incomplete array structures and try to fix them
        if (bracketCount > 0) {
            // Look for the last incomplete array
            int lastOpenBracket = jsonStr.lastIndexOf('[');
            if (lastOpenBracket > 0) {
                // Check if there's content after the bracket that needs closing
                String afterBracket = jsonStr.substring(lastOpenBracket + 1);
                if (afterBracket.contains("{") && !afterBracket.trim().endsWith("}")) {
                    // Incomplete object in array - close object first
                    if (!result.toString().endsWith("}")) {
                        result.append("}");
                        log.info("Closed incomplete object in array");
                    }
                }
            }
        }
        
        // Add missing playerCard field if we're inside the main object
        if (braceCount > 0 && !partialJson.contains("\"playerCard\"")) {
            if (!partialJson.endsWith(",") && !partialJson.endsWith("{")) {
                result.append(",");
            }
            result.append(" \"playerCard\": null");
        }
        
        // Close any open brackets
        for (int i = 0; i < bracketCount; i++) {
            result.append("]");
            log.info("Added missing closing bracket #{}", i + 1);
        }
        
        // Close any open braces
        for (int i = 0; i < braceCount; i++) {
            result.append("}");
            log.info("Added missing closing brace #{}", i + 1);
        }
        
        log.info("JSON structure repair completed: {} brackets, {} braces added", bracketCount, braceCount);
        
        return result.toString();
    }
    
    private String fixJsonStructuralIssues(String json) {
        StringBuilder fixed = new StringBuilder();
        boolean inString = false;
        char prev = 0;
        int braceCount = 0;
        int bracketCount = 0;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            
            if (c == '"' && prev != '\\') {
                inString = !inString;
            } else if (!inString) {
                if (c == '{') {
                    braceCount++;
                } else if (c == '}') {
                    braceCount--;
                    // If we have negative brace count, we have extra closing braces
                    if (braceCount < 0) {
                        log.warn("Skipping extra closing brace at position {}", i);
                        prev = c;
                        continue; // Skip this extra closing brace
                    }
                } else if (c == '[') {
                    bracketCount++;
                } else if (c == ']') {
                    bracketCount--;
                    // If we have negative bracket count, we have extra closing brackets
                    if (bracketCount < 0) {
                        log.warn("Skipping extra closing bracket at position {}", i);
                        prev = c;
                        continue; // Skip this extra closing bracket
                    }
                }
            }
            
            fixed.append(c);
            prev = c;
        }
        
        // Add missing closing brackets and braces
        for (int i = 0; i < bracketCount; i++) {
            fixed.append(']');
            log.info("Added missing closing bracket");
        }
        
        for (int i = 0; i < braceCount; i++) {
            fixed.append('}');
            log.info("Added missing closing brace");
        }
        
        return fixed.toString();
    }

    private static final class SplitParts { final String appliedJson; final String brokenTail; SplitParts(String a, String b){ this.appliedJson=a; this.brokenTail=b; } }

    private SplitParts splitAppliedAndBroken(String raw) {
        if (raw == null || raw.isBlank()) return new SplitParts("{\n\"playerCard\": null, \n\"playerCardDelta\": null\n}", "");
        String trimmed = raw.trim();
        // Walk back to find last likely safe position (closing brace of top-level or of an array/object entry)
        for (int i = trimmed.length(); i > 0; i--) {
            String candidate = trimmed.substring(0, i);
            try {
                var node = objectMapper.readTree(candidate);
                // Normalize to just the two fields if present
                var out = objectMapper.createObjectNode();
                if (node.has("playerCard")) out.set("playerCard", node.get("playerCard")); else out.putNull("playerCard");
                if (node.has("playerCardDelta")) out.set("playerCardDelta", node.get("playerCardDelta")); else out.putNull("playerCardDelta");
                String applied = objectMapper.writeValueAsString(out);
                String tail = trimmed.substring(i);
                return new SplitParts(applied, tail);
            } catch (Exception ignored) { /* keep searching */ }
        }
        return new SplitParts("{\n\"playerCard\": null, \n\"playerCardDelta\": null\n}", trimmed);
    }

    private com.fasterxml.jackson.databind.node.ObjectNode mergeDeltaOnly(com.fasterxml.jackson.databind.node.ObjectNode base, com.fasterxml.jackson.databind.JsonNode deltaOnly) {
        var merged = base.deepCopy();
        if (deltaOnly == null || deltaOnly.isNull() || !deltaOnly.isObject()) return merged;
        var deltaPlayer = deltaOnly.get("playerCard");
        var deltaDelta = deltaOnly.get("playerCardDelta");

        if (deltaPlayer != null && !deltaPlayer.isNull()) {
            if (!merged.has("playerCard") || merged.get("playerCard").isNull()) {
                merged.set("playerCard", deltaPlayer);
            } else if (deltaPlayer.isObject() && merged.get("playerCard").isObject()) {
                // Only add keys that don't already exist in base
                var baseObj = (com.fasterxml.jackson.databind.node.ObjectNode) merged.get("playerCard");
                deltaPlayer.fieldNames().forEachRemaining(fn -> {
                    if (!baseObj.has(fn)) baseObj.set(fn, deltaPlayer.get(fn));
                });
            }
        }

        if (deltaDelta != null && !deltaDelta.isNull()) {
            if (!merged.has("playerCardDelta") || merged.get("playerCardDelta").isNull()) {
                merged.set("playerCardDelta", deltaDelta);
            } else if (deltaDelta.isObject() && merged.get("playerCardDelta").isObject()) {
                var baseDelta = (com.fasterxml.jackson.databind.node.ObjectNode) merged.get("playerCardDelta");
                mergeArrayAppend(baseDelta, deltaDelta, "lootUpsert");
                mergeArrayAppend(baseDelta, deltaDelta, "spellsUpsert");
                mergeArrayAppend(baseDelta, deltaDelta, "lootDeleteIds");
                mergeArrayAppend(baseDelta, deltaDelta, "spellsDeleteIds");
            }
        }
        return merged;
    }

    private void mergeArrayAppend(com.fasterxml.jackson.databind.node.ObjectNode baseDelta, com.fasterxml.jackson.databind.JsonNode deltaDelta, String field) {
        var add = deltaDelta.get(field);
        if (add == null || add.isNull() || !add.isArray() || add.size() == 0) return;
        var baseArr = baseDelta.get(field);
        if (baseArr == null || baseArr.isNull() || !baseArr.isArray()) {
            baseDelta.set(field, add);
            return;
        }
        for (com.fasterxml.jackson.databind.JsonNode el : add) {
            ((com.fasterxml.jackson.databind.node.ArrayNode) baseArr).add(el);
        }
    }

    private String trySalvageDeltaAndWarn(String messageOut, com.fasterxml.jackson.databind.node.ObjectNode baseResult, String repaired, String sessionId) {
        try {
            var repairedNode = objectMapper.readTree(repaired);
            var merged = mergeDeltaOnly(baseResult, repairedNode);
            merged.put("message", appendWarning(messageOut));
            String combined = objectMapper.writeValueAsString(merged);
            String sanitized = responseSanitizer.sanitize(combined, sessionId);
            objectMapper.readTree(sanitized);
            return sanitized;
        } catch (Exception e) {
            return buildSalvagedWithWarning(messageOut, baseResult.toString(), sessionId);
        }
    }
    private boolean isDegradedEditorJson(String original, String fixed) {
        if (original == null || fixed == null) return true;
        int origLen = original.length();
        int fixLen = fixed.length();
        // If we had to shrink by more than 20%, likely truncated
        if (fixLen < origLen * 0.8) return true;
        // If fixed contains our truncation/closure hints
        if (fixed.contains("JSON structure repair completed") || fixed.contains("Response was truncated")) return true;
        return false;
    }

    private boolean isShittyEditorPayload(String raw, String fixed, com.fasterxml.jackson.databind.node.ObjectNode combinedResult) {
        try {
            // Require at least one of playerCard or playerCardDelta keys present (may be null)
            boolean hasPlayer = combinedResult.has("playerCard");
            boolean hasDelta = combinedResult.has("playerCardDelta");
            if (!hasPlayer && !hasDelta) return true;

            // Look for obviously cut arrays/objects
            if (fixed != null && (fixed.endsWith(",") || fixed.contains("\"lootUpsert\":[{") && !fixed.contains("}]"))) {
                return true;
            }
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    private String buildEditorErrorSummary(String raw, String fixed) {
        StringBuilder sb = new StringBuilder();
        sb.append("Detected degraded editor JSON. ");
        if (raw != null && fixed != null) {
            int delta = raw.length() - fixed.length();
            if (delta > 0) sb.append("Shrank by ").append(delta).append(" chars. ");
        }
        if (fixed != null && fixed.contains("Attempted JSON fix by truncating and closing structure")) {
            sb.append("Truncation + closure applied. ");
        }
        return sb.toString().trim();
    }

    private String buildSalvagedWithWarning(String messageOut, String editorFixed, String sessionId) {
        try {
            var node = objectMapper.readTree(editorFixed);
            var result = objectMapper.createObjectNode();
            result.put("message", appendWarning(messageOut));
            var playerCardNode = node.get("playerCard");
            var playerCardDeltaNode = node.get("playerCardDelta");
            result.set("playerCard", playerCardNode == null || playerCardNode.isNull() ? objectMapper.nullNode() : playerCardNode);
            result.set("playerCardDelta", playerCardDeltaNode == null || playerCardDeltaNode.isNull() ? objectMapper.nullNode() : playerCardDeltaNode);
            String combined = objectMapper.writeValueAsString(result);
            String sanitized = responseSanitizer.sanitize(combined, sessionId);
            objectMapper.readTree(sanitized);
            return sanitized;
        } catch (Exception e) {
            String minimal = String.format("{\n\"message\": %s,\n\"playerCard\": null\n}", safeJsonString(appendWarning(messageOut)));
            return responseSanitizer.sanitize(minimal, sessionId);
        }
    }

    private String appendWarning(String messageOut) {
        String warning = "\n\nSystem: error in editing character sheet. Some changes may be missing.";
        if (messageOut == null || messageOut.isBlank()) return warning.trim();
        return messageOut + warning;
    }

    private String safeJsonString(String s) {
        try {
            return objectMapper.writeValueAsString(s);
        } catch (Exception e) {
            return "\"" + (s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"")) + "\"";
        }
    }
}