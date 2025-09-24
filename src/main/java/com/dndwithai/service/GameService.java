package com.dndwithai.service;

import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.request.ChatRequest;
import com.dndwithai.model.save.SaveData;
import com.dndwithai.model.game.AdventureSummary;
import com.dndwithai.model.game.AdventureUnit;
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
    private final SavesService savesService;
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
            log.info("[Context] Req flags: prefsUpdated={}, synopsisUpdated={}",
                    Boolean.TRUE.equals(request.getPreferencesUpdated()), Boolean.TRUE.equals(request.getSynopsisUpdated()));
            log.info("[Context] Cache sizes before hydrate: prefsLen={}, synopsisLen={}",
                    cachedPreferences == null ? 0 : cachedPreferences.length(), cachedSynopsis == null ? 0 : cachedSynopsis.length());

            // Fallback hydration on first turn after restore/import: if caches are empty and
            // this request did not include updates, hydrate from the latest save for this session
            boolean noPrefsInReq = !Boolean.TRUE.equals(request.getPreferencesUpdated());
            boolean noSynopsisInReq = !Boolean.TRUE.equals(request.getSynopsisUpdated());
            if ((cachedPreferences == null || cachedPreferences.isBlank() || cachedSynopsis == null || cachedSynopsis.isBlank())
                    && (noPrefsInReq || noSynopsisInReq)) {
                try {
                    var saves = savesService.list(sessionId);
                    if (saves != null && !saves.isEmpty()) {
                        String latestId = saves.get(0).getId();
                        var latestOpt = savesService.read(sessionId, latestId);
                        if (latestOpt.isPresent()) {
                            SaveData latest = latestOpt.get();
                            if ((cachedPreferences == null || cachedPreferences.isBlank()) && noPrefsInReq) {
                                String fromSave = latest.getPreferences();
                                if (fromSave != null && !fromSave.isBlank()) {
                                    String normalized = normalizePreferences(fromSave);
                                    if (!normalized.isBlank()) {
                                        preferencesCache.put(sessionId, normalized);
                                        cachedPreferences = normalized;
                                        log.info("[Prefs] Hydrated cached preferences from latest save for session {} ({} chars)", sessionId, normalized.length());
                                    }
                                }
                            }
                            if ((cachedSynopsis == null || cachedSynopsis.isBlank()) && noSynopsisInReq) {
                                String fromSave = latest.getSynopsis();
                                if (fromSave != null && !fromSave.isBlank()) {
                                    String normalized = normalizeSynopsis(fromSave);
                                    if (!normalized.isBlank()) {
                                        synopsisCache.put(sessionId, normalized);
                                        cachedSynopsis = normalized;
                                        log.info("[Synopsis] Hydrated cached synopsis from latest save for session {} ({} chars)", sessionId, normalized.length());
                                    }
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("Failed to hydrate preferences/synopsis from save for session {}: {}", sessionId, e.toString());
                }
            }
            
            boolean isSessionZero = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
            // DM agent (schema-enforced) or Session 0 agent
            String narrativeJson = isSessionZero
                    ? aiService.callSessionZeroAI(sessionId, messages, cachedPreferences, cachedSynopsis, request.getCurrentPlayerCard())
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
                return sanitizeValidateAndDump(sessionId, isSessionZero, objectMapper.writeValueAsString(result), "chat");
            }

            // Editor call with client-provided currentPlayerCard (source of truth for now)
            String currentPlayerCard = request.getCurrentPlayerCard();
            if (currentPlayerCard == null || currentPlayerCard.isBlank()) currentPlayerCard = "{}";

            // Dump the natural-language editor request to logs
            dumpEditorRequest(sessionId, editRequestText);

            // Build short context: last 3 messages and optional adventure summary
            String summary = request.getSummary();
            // Exclude any system messages from the short context to avoid leaking frontend tasks
            List<ChatMessage> nonSystem = (messages == null)
                    ? java.util.Collections.emptyList()
                    : messages.stream()
                        .filter(m -> m != null && m.getRole() != null && !"system".equalsIgnoreCase(m.getRole().trim()))
                        .toList();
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
                var baseResult = buildResultNode(messageOut, playerCardNode, playerCardDeltaNode);
                String baseCombined = objectMapper.writeValueAsString(baseResult);
                String baseSanitized = responseSanitizer.sanitize(baseCombined, sessionId);
                objectMapper.readTree(baseSanitized); // validate

                if (degraded || isShittyEditorPayload(editorFixed, baseResult)) {
                    log.warn("Editor JSON appears degraded; applying salvage and invoking delta-only repair (temp=0)");
                    // Split into applied portion and broken tail
                    SplitParts parts = splitAppliedAndBroken(editorJson);
                    String appliedPortion = parts.appliedJson();
                    String brokenTail = parts.brokenTail();
                    if (appliedPortion == null || appliedPortion.isBlank()) {
                        appliedPortion = baseCombined; // fallback to already parsed base
                    }

                    String repaired = aiService.callEditorRepair(sessionId, currentPlayerCard, editRequestText, shortContext, appliedPortion, brokenTail,
                            buildEditorErrorSummary(editorJson, editorFixed));
                    try {
                        var repairedNode = objectMapper.readTree(repaired);
                        var merged = mergeDeltaOnly(baseResult, repairedNode);
                        String finalCombined = objectMapper.writeValueAsString(merged);
                        return sanitizeValidateAndDump(sessionId, isSessionZero, finalCombined, "chat");
                    } catch (JsonProcessingException ignore) {
                        log.error("Repair agent returned invalid JSON; salvaging deltas and warning");
                        // Attempt to salvage from repaired string as delta-only, else just warn
                        String salvaged = trySalvageDeltaAndWarn(messageOut, baseResult, repaired, sessionId);
                        return dumpAndReturn(sessionId, isSessionZero, salvaged, "chat");
                    }
                }

                return dumpAndReturn(sessionId, isSessionZero, baseSanitized, "chat");
            } catch (JsonProcessingException jsonEx) {
                log.error("Editor JSON validation failed", jsonEx);
                log.error("Fixed editor response that failed validation: {}", editorFixed);

                // Deterministic repair pass using AI at temperature 0
                String repaired = aiService.callJsonRepair(editorFixed, jsonEx.getMessage());
                try {
                    var repairedNode = objectMapper.readTree(repaired);
                    var playerCardNode = repairedNode.get("playerCard");
                    var playerCardDeltaNode = repairedNode.get("playerCardDelta");

                    var result = buildResultNode(messageOut, playerCardNode, playerCardDeltaNode);
                    String combined = objectMapper.writeValueAsString(result);
                    String sanitized = responseSanitizer.sanitize(combined, sessionId);
                    objectMapper.readTree(sanitized);
                    log.info("Editor JSON successfully repaired by AI repair pass");
                    return dumpAndReturn(sessionId, isSessionZero, sanitized, "chat");
                } catch (JsonProcessingException secondEx) {
                    log.error("AI repair pass failed to produce valid editor JSON", secondEx);
                    // Return message + warning if editor failed entirely
                    String minimal = String.format("{\n\"message\": %s,\n\"playerCard\": null\n}", objectMapper.writeValueAsString(appendWarning(messageOut)));
                    String sanitized = responseSanitizer.sanitize(minimal, sessionId);
                    return dumpAndReturn(sessionId, isSessionZero, sanitized, "chat");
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
        String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
        String fileName = String.format("editor_request_%s_%s.txt", sessionId, ts);
        writeDumpFile("editor request", fileName, editRequestText);
    }

    private void dumpEditorResponse(String sessionId, String editorJson) {
        String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
        String fileName = String.format("editor_response_%s_%s.json", sessionId, ts);
        writeDumpFile("editor response", fileName, editorJson);
    }
    
    public void markSessionZeroCompleted(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return;
        sessionZeroCompleted.put(sessionId, true);
        log.info("Marked Session 0 as completed for session {}", sessionId);
    }

    // Removed deprecated callSessionZeroAgent()

    private void dumpSanitizedResponse(String sessionId, String kind, String json) {
        String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
        String safeKind = kind == null || kind.isBlank() ? "general" : kind.toLowerCase();
        String fileName = String.format("sanitized_response_%s_%s_%s.json", safeKind, sessionId, ts);
        writeDumpFile("sanitized " + safeKind + " response", fileName, json);
    }

    private void writeDumpFile(String label, String fileName, String content) {
        try {
            Path dir = Paths.get("logs");
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            Path out = dir.resolve(fileName);
            Files.writeString(out, content == null ? "" : content);
            log.info("Dumped {} to {} ({} chars)", label, out.toAbsolutePath(), content == null ? 0 : content.length());
        } catch (Exception e) {
            log.warn("Failed to dump {}: {}", label, e.toString());
        }
    }
    
    public String generateSummary(String sessionId, List<ChatMessage> messages) {
        try {
            log.info("Generating summary for {} messages", messages == null ? 0 : messages.size());
            log.debug("Session ID for summary: {}", sessionId);
            if (messages != null && !messages.isEmpty()) {
                try {
            log.debug("First message role/content: {}/{}", messages.get(0).getRole(), messages.get(0).getContent().substring(0, Math.min(100, messages.get(0).getContent().length())));
                } catch (Exception ignored) {}
            }
            // If no messages, return fallback minimal object
            if (messages == null) messages = java.util.Collections.emptyList();

            // Try to load the most recent save for this session to maintain units
            AdventureSummary updated;
            SaveData saveToUpdate = null;
            try {
                var saves = savesService.list(sessionId);
                if (saves != null && !saves.isEmpty()) {
                    String latestId = saves.get(0).getId();
                    saveToUpdate = savesService.read(sessionId, latestId).orElse(null);
                }
            } catch (Exception e) {
                log.warn("Unable to read latest save for session {}: {}", sessionId, e.toString());
            }

            if (saveToUpdate == null) {
                // Fallback to old behavior (stateless summarize) if no save exists
                log.warn("No save found for session {}; generating stateless summary response", sessionId);
            String aiResponse = aiService.callSummarizeAI(sessionId, messages);
                String fixed = attemptJsonFix(aiResponse);
                String sanitized = responseSanitizer.sanitize(fixed, sessionId);
                try { objectMapper.readTree(sanitized); } catch (Exception ignore) {}
                return dumpAndReturn(sessionId, false, sanitized, "summary");
            }

            // Ensure summary object
            AdventureSummary current = saveToUpdate.getAdventureSummary();
            if (current == null) current = AdventureSummary.createEmptyV2();
            if (current.getVersion() == null) current.setVersion(2);
            if (current.getHistoryUnits() == null) current.setHistoryUnits(new java.util.ArrayList<>());
            if (current.getRelationshipsUnits() == null) current.setRelationshipsUnits(new java.util.ArrayList<>());
            if (current.getLastSummarizedMessageIndex() == null) current.setLastSummarizedMessageIndex(-1);

            int lastIdx = current.getLastSummarizedMessageIndex() == null ? -1 : current.getLastSummarizedMessageIndex();
            int total = messages.size();
            int nextStart = lastIdx + 1;
            int nextEnd = nextStart + 9; // 10 messages slice
            if (nextStart < 0) nextStart = 0;

            if (total - 1 < nextEnd) {
                log.info("Fewer than 10 new messages since last summary (lastIdx={}, total={}), returning current summary", lastIdx, total);
                updated = aggregateAndCap(current);
            } else {
                // Build slice messages
                List<ChatMessage> slice = messages.subList(nextStart, nextEnd + 1);

                // Build a thin context from most recent history aggregated text (last 1000 chars)
                String context = current.getAdventureHistory() == null ? "" : current.getAdventureHistory();
                if (context.length() > 1000) context = context.substring(context.length() - 1000);

                // Create synthetic message list for AI: one system context + user slice lines
                List<ChatMessage> aiInput = new java.util.ArrayList<>();
                aiInput.add(new ChatMessage("system", "Context (recent history excerpt):\n" + context));
                for (ChatMessage m : slice) {
                    String role = m.getRole() == null ? "user" : m.getRole();
                    String content = m.getContent() == null ? "" : m.getContent();
                    aiInput.add(new ChatMessage(role, content));
                }

                String aiResp = aiService.callSummarizeAI(sessionId, aiInput);
                String fixed = attemptJsonFix(aiResp);
                String sanitized = responseSanitizer.sanitize(fixed, sessionId);

                String histUnitText = null;
                String relUnitText = null;
                try {
                    var node = objectMapper.readTree(sanitized);
                    var container = node.path("summary").isMissingNode() ? node.path("summery") : node.path("summary");
                    histUnitText = container.path("adventureHistory").asText("");
                    relUnitText = container.path("keyRelationships").asText("");
                } catch (Exception e) {
                    log.warn("Failed to parse AI summary JSON; falling back to raw text extraction");
                }

                // Append units
                AdventureUnit newHist = new AdventureUnit();
                newHist.setId(java.util.UUID.randomUUID().toString());
                newHist.setTs(System.currentTimeMillis());
                newHist.setText(histUnitText == null ? "" : histUnitText);
                AdventureUnit.Range r = new AdventureUnit.Range();
                r.setStartMessageIndex(nextStart);
                r.setEndMessageIndex(nextEnd);
                newHist.setRange(r);
                current.getHistoryUnits().add(newHist);

                if (relUnitText != null && !relUnitText.trim().isEmpty()) {
                    AdventureUnit newRel = new AdventureUnit();
                    newRel.setId(java.util.UUID.randomUUID().toString());
                    newRel.setTs(System.currentTimeMillis());
                    newRel.setText(relUnitText);
                    current.getRelationshipsUnits().add(newRel);
                }

                current.setLastSummarizedMessageIndex(nextEnd);

                // Compress history if we reached 10 units: compress oldest 5 into one unit
                if (current.getHistoryUnits().size() == 10) {
                    current = compressOldestFiveIntoOne(sessionId, current);
                }

                updated = aggregateAndCap(current);
            }

            // Persist back to the latest save
            saveToUpdate.setAdventureSummary(updated);
            try {
                savesService.createOrUpdate(sessionId, saveToUpdate);
            } catch (Exception e) {
                log.warn("Failed to persist updated summary to save {}: {}", saveToUpdate.getId(), e.toString());
            }

            // Return combined object in expected schema
            var root = objectMapper.createObjectNode();
            var sNode = objectMapper.createObjectNode();
            sNode.put("version", updated.getVersion() == null ? 2 : updated.getVersion());
            sNode.put("adventureHistory", updated.getAdventureHistory() == null ? "" : updated.getAdventureHistory());
            sNode.put("keyRelationships", updated.getKeyRelationships() == null ? "" : updated.getKeyRelationships());
            // Include units for clients that can consume them
            var hu = objectMapper.createArrayNode();
            for (AdventureUnit u : updated.getHistoryUnits()) {
                var j = objectMapper.createObjectNode();
                j.put("id", u.getId());
                j.put("ts", u.getTs());
                j.put("text", u.getText());
                if (u.getRange() != null) {
                    var jr = objectMapper.createObjectNode();
                    jr.put("startMessageIndex", u.getRange().getStartMessageIndex());
                    jr.put("endMessageIndex", u.getRange().getEndMessageIndex());
                    j.set("range", jr);
                }
                hu.add(j);
            }
            var ru = objectMapper.createArrayNode();
            for (AdventureUnit u : updated.getRelationshipsUnits()) {
                var j = objectMapper.createObjectNode();
                j.put("id", u.getId());
                j.put("ts", u.getTs());
                j.put("text", u.getText());
                ru.add(j);
            }
            sNode.set("historyUnits", hu);
            sNode.set("relationshipsUnits", ru);
            sNode.put("lastSummarizedMessageIndex", updated.getLastSummarizedMessageIndex() == null ? -1 : updated.getLastSummarizedMessageIndex());
            // Emit canonical key 'summary' and legacy alias 'summery' for backward compatibility
            root.set("summary", sNode);
            root.set("summery", sNode.deepCopy());
            String jsonOut = objectMapper.writeValueAsString(root);
            String sanitized = responseSanitizer.sanitize(jsonOut, sessionId);
            return dumpAndReturn(sessionId, false, sanitized, "summary");
            
        } catch (JsonProcessingException e) {
            log.error("Invalid JSON response from summarize AI", e);
            return createSummaryErrorResponse();
        } catch (Exception e) {
            log.error("Error generating summary", e);
            return createSummaryErrorResponse();
        }
    }

    private AdventureSummary aggregateAndCap(AdventureSummary current) {
        if (current == null) current = AdventureSummary.createEmptyV2();
        String history = joinWithBlankLines(current.getHistoryUnits());
        String relations = joinWithBlankLines(current.getRelationshipsUnits());

        // Caps
        int HISTORY_CAP = 60_000;
        int RELS_CAP = 40_000;
        if (history.length() > HISTORY_CAP) {
            history = history.substring(history.length() - HISTORY_CAP);
        }
        if (relations.length() > RELS_CAP) {
            relations = relations.substring(relations.length() - RELS_CAP);
        }
        current.setAdventureHistory(history);
        current.setKeyRelationships(relations);
        if (current.getVersion() == null) current.setVersion(2);
        return current;
    }

    private String joinWithBlankLines(java.util.List<AdventureUnit> units) {
        if (units == null || units.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < units.size(); i++) {
            String t = units.get(i).getText();
            if (t != null && !t.isBlank()) {
                if (sb.length() > 0) sb.append("\n\n");
                sb.append(t.trim());
            }
        }
        return sb.toString();
    }

    private AdventureSummary compressOldestFiveIntoOne(String sessionId, AdventureSummary current) {
        try {
            if (current.getHistoryUnits() == null || current.getHistoryUnits().size() < 10) return current;
            // Take first 5
            var oldestFive = new java.util.ArrayList<>(current.getHistoryUnits().subList(0, 5));
            // Build AI input: just the five unit texts
            java.util.List<ChatMessage> aiInput = new java.util.ArrayList<>();
            aiInput.add(new ChatMessage("system", "Combine the following five narrative units into one concise unit capturing long-term story beats. Output in JSON {\"summary\":{\"adventureHistory\":\"...\",\"keyRelationships\":\"...\"}}. Keep relationships minimal."));
            for (int i = 0; i < oldestFive.size(); i++) {
                String content = (i+1) + ") " + (oldestFive.get(i).getText() == null ? "" : oldestFive.get(i).getText());
                aiInput.add(new ChatMessage("user", content));
            }
            String aiResp = aiService.callSummarizeAI(sessionId, aiInput);
            String fixed = attemptJsonFix(aiResp);
            String summarized = fixed;
            try { summarized = responseSanitizer.sanitize(fixed, sessionId); } catch (Exception ignored) {}
            String text = null;
            try { var node = objectMapper.readTree(summarized); var c = node.path("summary").isMissingNode()? node.path("summery") : node.path("summary"); text = c.path("adventureHistory").asText(""); } catch (Exception ignored) {}
            AdventureUnit merged = new AdventureUnit();
            merged.setId(java.util.UUID.randomUUID().toString());
            merged.setTs(System.currentTimeMillis());
            merged.setText(text == null ? joinWithBlankLines(oldestFive) : text);
            // Range: from first.start to fifth.end
            AdventureUnit.Range range = new AdventureUnit.Range();
            range.setStartMessageIndex(oldestFive.get(0).getRange() == null ? 0 : oldestFive.get(0).getRange().getStartMessageIndex());
            range.setEndMessageIndex(oldestFive.get(4).getRange() == null ? range.getStartMessageIndex() : oldestFive.get(4).getRange().getEndMessageIndex());
            merged.setRange(range);

            // Replace first 5 with merged
            var rest = new java.util.ArrayList<>(current.getHistoryUnits().subList(5, current.getHistoryUnits().size()));
            java.util.List<AdventureUnit> next = new java.util.ArrayList<>();
            next.add(merged);
            next.addAll(rest);
            current.setHistoryUnits(next);
            return current;
        } catch (Exception e) {
            log.warn("Compression failed; keeping units uncompressed: {}", e.toString());
            return current;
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
                "summary": {
                    "adventureHistory": "Unable to generate summary at this time.",
                    "keyRelationships": ""
                },
                "summery": {
                    "adventureHistory": "Unable to generate summary at this time.",
                    "keyRelationships": ""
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
        
        // Normalize stray backticks using shared helper
        trimmed = normalizeQuotesAndBackticks(trimmed);
        
        // Fix common issue where Gemini adds extra quotes and braces at the end
        // We should only fix VERY specific patterns and leave most JSON untouched
        String fixed = trimmed;
        
        // Pattern 1: ...}}"} -> ...}} (extra quote and brace after double closing braces)
        if (fixed.length() > 4 && 
            fixed.endsWith("\"}") && 
            charFromEndIs(fixed, 3, '}') && 
            charFromEndIs(fixed, 4, '}')) {
            
            fixed = cutFromEnd(fixed, 2);
            log.info("Fixed JSON ending: removed extra quote and brace after double closing");
        }
        // Pattern 2: ...}"}}  -> ...}} (quote between closing braces)
        else if (fixed.length() > 4 && 
            fixed.endsWith("}") && 
            charFromEndIs(fixed, 2, '}') &&
            charFromEndIs(fixed, 3, '"') &&
            charFromEndIs(fixed, 4, '}')) {
            
            fixed = cutFromEnd(fixed, 3) + "}}";
            log.info("Fixed JSON ending: removed quote between closing braces");
        }
        // Pattern 3: ...}}"} -> ...}} (single quote after proper closing, but no double brace before)
        else if (fixed.length() > 3 && fixed.endsWith("\"}") && charFromEndIs(fixed, 3, '}')) {
            fixed = cutFromEnd(fixed, 2) + "}";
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
        out = out.replace('“', '"').replace('”', '"').replace('‘', '\'').replace('’', '\'');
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
            for (int i = lastQuote - 1; i >= 0; i--) {
                if (json.charAt(i) == '"' && (i == 0 || json.charAt(i-1) != '\\')) {
                    // Check if this looks like a complete field: value pair
                    String segment = json.substring(i, lastQuote + 1);
                    if (segment.contains(":")) {
                        return lastQuote + 1;
                    }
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
        char prev = 0;
        
        // Track the position for detailed error analysis
        int position = 0;
        for (char c : partialJson.toCharArray()) {
            position++;
            if (!(c == '"' && prev != '\\')) {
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
        if (prev == '"') {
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

    private record SplitParts(String appliedJson, String brokenTail) {}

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
        if (add == null || add.isNull() || !add.isArray() || add.isEmpty()) return;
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
        return fixed.contains("JSON structure repair completed") || fixed.contains("Response was truncated");
    }

    private boolean isShittyEditorPayload(String fixed, com.fasterxml.jackson.databind.node.ObjectNode combinedResult) {
        try {
            // Require at least one of playerCard or playerCardDelta keys present (may be null)
            boolean hasPlayer = combinedResult.has("playerCard");
            boolean hasDelta = combinedResult.has("playerCardDelta");
            if (!hasPlayer && !hasDelta) return true;

            // Look for obviously cut arrays/objects
            return fixed != null && (fixed.endsWith(",") || (fixed.contains("\"lootUpsert\":[{") && !fixed.contains("}]")));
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

    private com.fasterxml.jackson.databind.node.ObjectNode buildResultNode(String messageOut,
                                                                          com.fasterxml.jackson.databind.JsonNode playerCardNode,
                                                                          com.fasterxml.jackson.databind.JsonNode playerCardDeltaNode) {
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
        return result;
    }

    private static boolean charFromEndIs(String s, int fromEnd, char ch) {
        int idx = s.length() - fromEnd;
        return idx >= 0 && s.charAt(idx) == ch;
    }

    private static String cutFromEnd(String s, int n) {
        return s.length() >= n ? s.substring(0, s.length() - n) : "";
    }

    private String sanitizeValidateAndDump(String sessionId, boolean isSessionZero, String combinedJson, String kind) throws JsonProcessingException {
        String sanitized = responseSanitizer.sanitize(combinedJson, sessionId);
        objectMapper.readTree(sanitized);
        dumpSanitizedResponse(sessionId, isSessionZero ? "session0" : kind, sanitized);
        return sanitized;
    }

    private String dumpAndReturn(String sessionId, boolean isSessionZero, String json, String kind) {
        dumpSanitizedResponse(sessionId, isSessionZero ? "session0" : kind, json);
        return json;
    }
}