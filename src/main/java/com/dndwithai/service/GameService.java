package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.ChatMessageEntity;
import com.dndwithai.model.request.ChatRequest;
import com.dndwithai.model.save.SaveData;
import com.dndwithai.model.game.AdventureSummary;
import com.dndwithai.model.game.AdventureUnit;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.game.Item;
import com.dndwithai.repository.ChatMessageRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.dndwithai.service.logging.AppLogService;

import jakarta.annotation.PostConstruct;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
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
    private final LightPlayerCardService lightPlayerCardService;
    private final CampaignService campaignService;
    private final ChatMessageRepository chatMessageRepository;
    private final ItemService itemService;
    private final AppLogService appLogService;
    private final ChatJobService chatJobService;
    private static final int MAX_PREFERENCES_LEN = 60_000; // shared cap per tab
    private static final int MAX_SYNOPSIS_LEN = 60_000; // shared cap per tab
    private static final int MAX_STORY_NOTES_LEN = 2_000; // story notes for DM
    private final Map<String, String> preferencesCache = new ConcurrentHashMap<>();
    private final Map<String, String> synopsisCache = new ConcurrentHashMap<>();
    private final Map<String, String> storyNotesCache = new ConcurrentHashMap<>();
    private final Map<String, Boolean> sessionZeroCompleted = new ConcurrentHashMap<>();
    
    private final EffectSchemaValidator effectSchemaValidator;

    @PostConstruct
    public void init() {
        // Register handler for creator-only retry via WebSocket
        chatJobService.setCreatorRetryHandler(this::handleCreatorRetry);
    }

    @Transactional
    public String processGameChat(ChatRequest request, String username) {
        try {
            String sessionId = request.getSessionId();
            List<ChatMessage> messages = request.getMessages();
            

            // Handle preferences update/clear
            if (Boolean.TRUE.equals(request.getPreferencesUpdated())) {
                String incoming = request.getPreferences() == null ? "" : request.getPreferences();
                String normalized = normalizePreferences(incoming);
                log.info("[Chat] sessionId={}, prefsUpdated=true, incomingLen={}, normalizedLen={}",
                        sessionId, incoming == null ? "null" : incoming.length(), normalized.length());
                if (normalized.isEmpty()) {
                    preferencesCache.remove(sessionId);
                } else {
                    preferencesCache.put(sessionId, normalized);
                }
                // Persist to campaign immediately to avoid losing edits between saves
                try {
                    campaignService.updatePreferences(sessionId, normalized);
                } catch (Exception e) {
                    log.warn("[Chat] Failed to persist preferences for session {}", sessionId, e);
                }
            }

            // Handle synopsis update/clear (narrative-only context)
            // PROTECTION: Synopsis should only change via explicit user edits, never mid-game
            if (Boolean.TRUE.equals(request.getSynopsisUpdated())) {
                String incoming = request.getSynopsis() == null ? "" : request.getSynopsis();
                String normalized = normalizeSynopsis(incoming);
                log.info("[Chat] sessionId={}, synopsisUpdated=true, incomingLen={}, normalizedLen={}",
                        sessionId, incoming == null ? "null" : incoming.length(), normalized.length());
                
                // PROTECTION: Never clear synopsis if it already has content
                // This prevents accidental erasure via race conditions or bugs
                String existingCached = synopsisCache.get(sessionId);
                if (normalized.isEmpty() && existingCached != null && !existingCached.isEmpty()) {
                    log.warn("[Chat] BLOCKED attempt to clear non-empty synopsis from cache for sessionId={}, existingLen={}", 
                            sessionId, existingCached.length());
                    // Don't clear cache or persist - keep existing synopsis
                } else {
                    if (normalized.isEmpty()) {
                        synopsisCache.remove(sessionId);
                    } else {
                        synopsisCache.put(sessionId, normalized);
                    }
                    // Persist to campaign immediately to avoid losing synopsis between saves
                    // Note: CampaignServiceImpl.updateSynopsis also has protection against empty overwrites
                    try {
                        campaignService.updateSynopsis(sessionId, normalized);
                    } catch (Exception e) {
                        log.warn("[Chat] Failed to persist synopsis for session {}", sessionId, e);
                    }
                }
            }

            // Handle story notes update/clear (player notes for DM context)
            if (Boolean.TRUE.equals(request.getStoryNotesUpdated())) {
                String incoming = request.getStoryNotes() == null ? "" : request.getStoryNotes();
                String normalized = normalizeStoryNotes(incoming);
                log.info("[Chat] sessionId={}, storyNotesUpdated=true, incomingLen={}, normalizedLen={}",
                        sessionId, incoming == null ? "null" : incoming.length(), normalized.length());
                if (normalized.isEmpty()) {
                    storyNotesCache.remove(sessionId);
                } else {
                    storyNotesCache.put(sessionId, normalized);
                }
                // Persist to campaign immediately
                try {
                    campaignService.updateStoryNotes(sessionId, normalized);
                } catch (Exception e) {
                    log.warn("[Chat] Failed to persist story notes for session {}", sessionId, e);
                }
            }

            String cachedPreferences = preferencesCache.get(sessionId);
            String cachedSynopsis = synopsisCache.get(sessionId);
            String cachedStoryNotes = storyNotesCache.get(sessionId);
            log.info("[Chat] sessionId={}, cachedPrefLen={}, cachedSynopsisLen={}",
                    sessionId,
                    cachedPreferences == null ? "null" : cachedPreferences.length(),
                    cachedSynopsis == null ? "null" : cachedSynopsis.length());
            

            // Fallback hydration on first turn after restore/import: if caches are empty and
            // this request did not include updates, hydrate from the campaign
            boolean noPrefsInReq = !Boolean.TRUE.equals(request.getPreferencesUpdated());
            boolean noSynopsisInReq = !Boolean.TRUE.equals(request.getSynopsisUpdated());
            if ((cachedPreferences == null || cachedPreferences.isBlank() || cachedSynopsis == null || cachedSynopsis.isBlank())
                    && (noPrefsInReq || noSynopsisInReq)) {
                try {
                    Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
                    if (campaignOpt.isPresent()) {
                        Campaign campaign = campaignOpt.get();
                        if ((cachedPreferences == null || cachedPreferences.isBlank()) && noPrefsInReq) {
                            String fromCampaign = campaign.getPreferences();
                            if (fromCampaign != null && !fromCampaign.isBlank()) {
                                String normalized = normalizePreferences(fromCampaign);
                                if (!normalized.isBlank()) {
                                    preferencesCache.put(sessionId, normalized);
                                    cachedPreferences = normalized;
                                }
                            }
                        }
                        if ((cachedSynopsis == null || cachedSynopsis.isBlank()) && noSynopsisInReq) {
                            String fromCampaign = campaign.getSynopsis();
                            if (fromCampaign != null && !fromCampaign.isBlank()) {
                                String normalized = normalizeSynopsis(fromCampaign);
                                if (!normalized.isBlank()) {
                                    synopsisCache.put(sessionId, normalized);
                                    cachedSynopsis = normalized;
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                }
            }
            
            boolean isSessionZero = Boolean.TRUE.equals(request.getSessionZero()) && !Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
            // DM agent (schema-enforced) or Session 0 agent

            // Build light player card JSON once per turn (reuse for narrative and editor)
            String fullPlayerCardFromClient = request.getCurrentPlayerCard();
            String lightMin = null;
            if (fullPlayerCardFromClient != null && !fullPlayerCardFromClient.isBlank()) {
                var lightNode = lightPlayerCardService.buildLightNode(fullPlayerCardFromClient);
                lightMin = lightPlayerCardService.toMinified(lightNode);
                // Dev logs: pretty version to aid debugging (model will still get minified)
                try {
                    // Also log the exact minified string we intend to send
                    appLogService.logSanitizedResponse(sessionId, "light_playercard_minified", lightMin);
                    String pretty = lightPlayerCardService.toPretty(lightNode);
                    appLogService.logSanitizedResponse(sessionId, "light_playercard_pretty", pretty);
                } catch (Exception ignore) {}
            } else {
                lightMin = "{}";
            }

            String narrativeJson = isSessionZero
                    ? aiService.callSessionZeroAI(sessionId, messages, cachedPreferences, cachedSynopsis, cachedStoryNotes, lightMin)
                    : aiService.callNarrativeAI(sessionId, messages, cachedPreferences, cachedSynopsis, cachedStoryNotes, lightMin);
            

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
                result.put("narrativeMessage", messageOut);
                result.putNull("jobId");
                result.putNull("playerCard");
                result.putNull("playerCardDelta");
                return sanitizeValidateAndDump(sessionId, isSessionZero, objectMapper.writeValueAsString(result), "chat");
            }

            String currentPlayerCard = request.getCurrentPlayerCard();
            if (currentPlayerCard == null || currentPlayerCard.isBlank()) currentPlayerCard = "{}";
            String editorContextPlayerCard = lightMin == null || lightMin.isBlank() ? "{}" : lightMin;

            String editRequestWithHints = appendDbHints(sessionId, editRequestText);
            dumpEditorRequest(sessionId, username, editRequestWithHints);

            String summary = request.getSummary();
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

            EditorJobPayload payload = new EditorJobPayload(
                    sessionId,
                    username,
                    isSessionZero,
                    messageOut,
                    currentPlayerCard,
                    editorContextPlayerCard,
                    editRequestText,
                    editRequestWithHints,
                    shortContext
            );

            String jobId = chatJobService.enqueue(sessionId, jobContext -> {
                try {
                    String finalResult = runEditorChain(payload, jobContext);
                    jobContext.complete(finalResult);
                } catch (CancellationException cancelEx) {
                    jobContext.cancel("cancelled");
                } catch (Exception ex) {
                    log.error("Async editor/itemcreator job failed for session {}", sessionId, ex);
                    jobContext.fail(createErrorResponse("Unfortunately, an error occurred. Please try again."));
                }
            });

            var response = objectMapper.createObjectNode();
            response.put("message", messageOut);
            response.put("narrativeMessage", messageOut);
            if (jobId == null) {
                response.putNull("jobId");
            } else {
                response.put("jobId", jobId);
            }
            response.putNull("playerCard");
            response.putNull("playerCardDelta");
            return sanitizeValidateAndDump(sessionId, isSessionZero, objectMapper.writeValueAsString(response), "chat");
        } catch (JsonProcessingException e) {
            log.error("Invalid JSON response from AI", e);
            return createErrorResponse("Unfortunately, an error occurred. Please try again.");
        } catch (Exception e) {
            log.error("Error processing game chat", e);
            return createErrorResponse("An unexpected error occurred. Please try again.");
        }
    }


    private String runEditorChain(EditorJobPayload payload, ChatJobService.JobContext jobContext) {
        String sessionId = payload.sessionId();
        String username = payload.username();
        boolean isSessionZero = payload.sessionZero();
        String currentPlayerCard = payload.currentPlayerCard();
        String editorContextPlayerCard = payload.editorContextPlayerCard();
        String editRequestText = payload.editRequestText();
        String editRequestWithHints = payload.editRequestWithHints();
        String shortContext = payload.shortContext();
        String narrativeMessage = payload.messageOut();

        try {
            ensureJobNotCancelled(jobContext);
            log.info("[ChatJob] jobId={} sessionId={} invoking editor (requestLen={} chars)", jobContext.jobId(), sessionId, safeLength(editRequestWithHints));
            jobContext.updateStage(ChatJobService.JobStage.EDITOR);
            String editorJson = aiService.callCharacterEditorAI(sessionId, editorContextPlayerCard, editRequestWithHints, shortContext);
            dumpEditorResponse(sessionId, username, editorJson);
            log.info("[ChatJob] jobId={} sessionId={} editor response len={}", jobContext.jobId(), sessionId, safeLength(editorJson));

            String editorFixed = attemptJsonFix(editorJson);
            boolean degraded = isDegradedEditorJson(editorJson, editorFixed);
            try {
                var editorNode = objectMapper.readTree(editorFixed);
                try {
                    var err = editorNode.get("editorError");
                    if (err != null && err.isBoolean() && err.asBoolean()) {
                        narrativeMessage = appendWarning(narrativeMessage);
                    }
                } catch (Exception ignore) {}
                try {
                    materializeDbItemReferences(sessionId, editorNode);
                } catch (Exception e) {
                    
                }
                try {
                    materializeDbSpellReferences(sessionId, editorNode);
                } catch (Exception e) {
                    
                }
                var playerCardNode = editorNode.get("playerCard");
                var playerCardDeltaNode = editorNode.has("playerCardDelta") ? editorNode.get("playerCardDelta") : null;
                var baseResult = buildResultNode(narrativeMessage, playerCardNode, playerCardDeltaNode);
                String baseCombined = objectMapper.writeValueAsString(baseResult);
                String baseSanitized = responseSanitizer.sanitize(baseCombined, sessionId);
                objectMapper.readTree(baseSanitized);

                if (degraded || isShittyEditorPayload(editorFixed, baseResult)) {
                    ensureJobNotCancelled(jobContext);
                    SplitParts parts = splitAppliedAndBroken(editorJson);
                    String appliedPortion = parts.appliedJson();
                    String brokenTail = parts.brokenTail();
                    if (appliedPortion == null || appliedPortion.isBlank()) {
                        appliedPortion = baseCombined;
                    }

                    ensureJobNotCancelled(jobContext);
                    String repaired = aiService.callEditorRepair(sessionId, currentPlayerCard, editRequestText, shortContext, appliedPortion, brokenTail,
                            buildEditorErrorSummary(editorJson, editorFixed));
                    dumpEditorRepairResponse(sessionId, username, repaired);
                    try {
                        var repairedNode = objectMapper.readTree(repaired);
                        var merged = mergeDeltaOnly(baseResult, repairedNode);
                        String finalCombined = objectMapper.writeValueAsString(merged);
                        return sanitizeValidateAndDump(sessionId, isSessionZero, finalCombined, "chat");
                    } catch (JsonProcessingException ignore) {
                        log.error("Repair agent returned invalid JSON; salvaging deltas and warning");
                        String salvaged = trySalvageDeltaAndWarn(narrativeMessage, baseResult, repaired, sessionId);
                        return dumpAndReturn(sessionId, isSessionZero, salvaged, "chat");
                    }
                }

                String further = null;
                try {
                    var fer = editorNode.get("furtherEditRequest");
                    if (fer != null && fer.isTextual()) further = fer.asText();
                } catch (Exception ignore) {}

                boolean hasFurther = further != null && !further.trim().isEmpty() && !"none".equalsIgnoreCase(further.trim());
                
                // Push editor result to WebSocket immediately (before creator starts)
                jobContext.pushEditorResult(baseSanitized);
                
                if (!hasFurther) {
                    log.info("[ChatJob] jobId={} sessionId={} editor finished without further edit request", jobContext.jobId(), sessionId);
                    return dumpAndReturn(sessionId, isSessionZero, baseSanitized, "chat");
                }

                String updatedPlayerCardJson = applyDeltaToPlayerCardJson(currentPlayerCard, playerCardNode, playerCardDeltaNode);
                dumpCreatorRequest(sessionId, username, updatedPlayerCardJson, further);
                log.info("[ChatJob] jobId={} sessionId={} invoking item creator (ferLen={} chars)", jobContext.jobId(), sessionId, safeLength(further));

                // Save editor state for potential creator-only retry
                jobContext.saveEditorState(baseSanitized, further, updatedPlayerCardJson, shortContext, isSessionZero);

                ensureJobNotCancelled(jobContext);
                jobContext.updateStage(ChatJobService.JobStage.ITEMCREATOR);
                String creatorJson = aiService.callItemCreatorAI(sessionId, updatedPlayerCardJson, further, shortContext);
                dumpCreatorResponse(sessionId, username, creatorJson);
                log.info("[ChatJob] jobId={} sessionId={} item creator response len={}", jobContext.jobId(), sessionId, safeLength(creatorJson));
                String creatorFixed = attemptJsonFix(creatorJson);
                try {
                    var creatorNode = objectMapper.readTree(creatorFixed);
                    var creatorDelta = creatorNode.get("playerCardDelta");
                    if (creatorDelta != null && !creatorDelta.isNull()) {
                        List<String> schemaErrors = effectSchemaValidator.validateDelta(creatorDelta);
                        if (!schemaErrors.isEmpty()) {
                            String errorSummary = "Validation failed:\n- " + String.join("\n- ", schemaErrors);
                            throw new IllegalArgumentException(errorSummary);
                        }
                    }

                    var creatorPlayer = creatorNode.get("playerCard");
                    var merged = mergeDeltaOnly(baseResult, buildResultNode(null, creatorPlayer, creatorDelta));
                    String finalCombined = objectMapper.writeValueAsString(merged);
                    String finalSanitized = responseSanitizer.sanitize(finalCombined, sessionId);
                    objectMapper.readTree(finalSanitized);
                    // Push creator result to WebSocket
                    jobContext.pushCreatorResult(finalSanitized);
                    return dumpAndReturn(sessionId, isSessionZero, finalSanitized, "chat");
                } catch (JsonProcessingException e) {
                    ensureJobNotCancelled(jobContext);
                    String repaired = aiService.callItemCreatorRepair(sessionId, updatedPlayerCardJson, further, shortContext, baseCombined, creatorFixed, "creator invalid JSON");
                    dumpCreatorRepairResponse(sessionId, username, repaired);
                    try {
                        var repairedNode = objectMapper.readTree(repaired);
                        var merged = mergeDeltaOnly(baseResult, repairedNode);
                        String finalCombined = objectMapper.writeValueAsString(merged);
                        String finalSanitized = sanitizeValidateAndDump(sessionId, isSessionZero, finalCombined, "chat");
                        jobContext.pushCreatorResult(finalSanitized);
                        return finalSanitized;
                    } catch (JsonProcessingException ignore) {
                        String salvaged = trySalvageDeltaAndWarn(narrativeMessage, baseResult, repaired, sessionId);
                        jobContext.pushStageFailed("creator", "Item creation partially failed", false);
                        return dumpAndReturn(sessionId, isSessionZero, salvaged, "chat");
                    }
                } catch (IllegalArgumentException schemaEx) {
                    log.warn("Creator JSON schema validation failed: {}", schemaEx.getMessage());
                    ensureJobNotCancelled(jobContext);
                    String repaired = aiService.callItemCreatorRepair(sessionId, updatedPlayerCardJson, further, shortContext, baseCombined, creatorFixed, schemaEx.getMessage());
                    dumpCreatorRepairResponse(sessionId, username, repaired);
                    try {
                        var repairedNode = objectMapper.readTree(repaired);
                        var merged = mergeDeltaOnly(baseResult, repairedNode);
                        String finalCombined = objectMapper.writeValueAsString(merged);
                        String finalSanitized = sanitizeValidateAndDump(sessionId, isSessionZero, finalCombined, "chat");
                        jobContext.pushCreatorResult(finalSanitized);
                        return finalSanitized;
                    } catch (Exception ignore) {
                        jobContext.pushStageFailed("creator", "Item creation failed after repair", false);
                        return dumpAndReturn(sessionId, isSessionZero, baseSanitized, "chat");
                    }
                }
            } catch (JsonProcessingException jsonEx) {
                log.error("Editor JSON validation failed", jsonEx);
                log.error("Fixed editor response that failed validation: {}", editorFixed);

                ensureJobNotCancelled(jobContext);
                String repaired = aiService.callJsonRepair(editorFixed, jsonEx.getMessage());
                try {
                    var repairedNode = objectMapper.readTree(repaired);
                    var playerCardNode = repairedNode.get("playerCard");
                    var playerCardDeltaNode = repairedNode.get("playerCardDelta");

                    var result = buildResultNode(narrativeMessage, playerCardNode, playerCardDeltaNode);
                    String combined = objectMapper.writeValueAsString(result);
                    String sanitized = responseSanitizer.sanitize(combined, sessionId);
                    objectMapper.readTree(sanitized);
                    
                    return dumpAndReturn(sessionId, isSessionZero, sanitized, "chat");
                } catch (JsonProcessingException secondEx) {
                    log.error("AI repair pass failed to produce valid editor JSON", secondEx);
                    String minimal = String.format("{\n\"message\": %s,\n\"playerCard\": null\n}", objectMapper.writeValueAsString(appendWarning(narrativeMessage)));
                    String sanitized = responseSanitizer.sanitize(minimal, sessionId);
                    return dumpAndReturn(sessionId, isSessionZero, sanitized, "chat");
                }
            }
        } catch (JsonProcessingException e) {
            log.error("Invalid JSON response from AI", e);
            return createErrorResponse("Unfortunately, an error occurred. Please try again.");
        } catch (Exception e) {
            if (e instanceof CancellationException) {
                throw (CancellationException) e;
            }
            log.error("Error processing async editor chain", e);
            return createErrorResponse("An unexpected error occurred. Please try again.");
        }
    }

    private void ensureJobNotCancelled(ChatJobService.JobContext context) {
        if (context != null && context.isCancellationRequested()) {
            throw new CancellationException("cancelled");
        }
    }

    /**
     * Handle creator-only retry when called via WebSocket.
     * Re-runs just the item creator with saved editor state.
     */
    private void handleCreatorRetry(ChatJobService.CreatorRetryContext ctx) {
        String sessionId = ctx.sessionId();
        ChatJobService.JobContext jobContext = ctx.jobContext();
        
        try {
            log.info("[ChatJob] Creator retry starting for sessionId={}, jobId={}", sessionId, ctx.jobId());
            
            // Parse the saved editor result to get the base result node
            var editorResultNode = objectMapper.readTree(ctx.editorResultJson());
            String narrativeMessage = editorResultNode.path("message").asText("");
            var playerCardNode = editorResultNode.get("playerCard");
            var playerCardDeltaNode = editorResultNode.get("playerCardDelta");
            var baseResult = buildResultNode(narrativeMessage, playerCardNode, playerCardDeltaNode);
            String baseCombined = objectMapper.writeValueAsString(baseResult);
            
            ensureJobNotCancelled(jobContext);
            
            // Call item creator
            String creatorJson = aiService.callItemCreatorAI(sessionId, ctx.updatedPlayerCardJson(), ctx.furtherEditRequest(), ctx.shortContext());
            log.info("[ChatJob] Creator retry response len={} for sessionId={}", safeLength(creatorJson), sessionId);
            
            String creatorFixed = attemptJsonFix(creatorJson);
            try {
                var creatorNode = objectMapper.readTree(creatorFixed);
                var creatorDelta = creatorNode.get("playerCardDelta");
                if (creatorDelta != null && !creatorDelta.isNull()) {
                    List<String> schemaErrors = effectSchemaValidator.validateDelta(creatorDelta);
                    if (!schemaErrors.isEmpty()) {
                        String errorSummary = "Validation failed:\n- " + String.join("\n- ", schemaErrors);
                        throw new IllegalArgumentException(errorSummary);
                    }
                }
                
                var creatorPlayer = creatorNode.get("playerCard");
                var merged = mergeDeltaOnly(baseResult, buildResultNode(null, creatorPlayer, creatorDelta));
                String finalCombined = objectMapper.writeValueAsString(merged);
                String finalSanitized = responseSanitizer.sanitize(finalCombined, sessionId);
                objectMapper.readTree(finalSanitized);
                
                // Push creator result and complete
                jobContext.pushCreatorResult(finalSanitized);
                jobContext.complete(finalSanitized);
                dumpAndReturn(sessionId, ctx.isSessionZero(), finalSanitized, "chat");
                log.info("[ChatJob] Creator retry completed successfully for sessionId={}", sessionId);
                
            } catch (JsonProcessingException | IllegalArgumentException ex) {
                log.warn("[ChatJob] Creator retry validation failed, attempting repair: {}", ex.getMessage());
                ensureJobNotCancelled(jobContext);
                
                String repaired = aiService.callItemCreatorRepair(sessionId, ctx.updatedPlayerCardJson(), 
                    ctx.furtherEditRequest(), ctx.shortContext(), baseCombined, creatorFixed, ex.getMessage());
                try {
                    var repairedNode = objectMapper.readTree(repaired);
                    var merged = mergeDeltaOnly(baseResult, repairedNode);
                    String finalCombined = objectMapper.writeValueAsString(merged);
                    String finalSanitized = responseSanitizer.sanitize(finalCombined, sessionId);
                    
                    jobContext.pushCreatorResult(finalSanitized);
                    jobContext.complete(finalSanitized);
                    dumpAndReturn(sessionId, ctx.isSessionZero(), finalSanitized, "chat");
                } catch (Exception repairEx) {
                    // Fall back to editor result only
                    log.error("[ChatJob] Creator retry repair failed, using editor result only", repairEx);
                    jobContext.pushStageFailed("creator", "Item creation failed after repair", false);
                    jobContext.complete(ctx.editorResultJson());
                }
            }
        } catch (CancellationException cancelEx) {
            log.info("[ChatJob] Creator retry cancelled for sessionId={}", sessionId);
            jobContext.cancel("cancelled");
        } catch (Exception ex) {
            log.error("[ChatJob] Creator retry failed for sessionId={}", sessionId, ex);
            jobContext.pushStageFailed("creator", ex.getMessage(), true);
            jobContext.fail("creator_retry_failed");
        }
    }

    private record EditorJobPayload(
            String sessionId,
            String username,
            boolean sessionZero,
            String messageOut,
            String currentPlayerCard,
            String editorContextPlayerCard,
            String editRequestText,
            String editRequestWithHints,
            String shortContext
    ) {}

    private void dumpEditorRequest(String sessionId, String username, String editRequestText) {
        appLogService.logSanitizedResponse(sessionId, username, "editor_request", editRequestText);
    }

    private void dumpEditorResponse(String sessionId, String username, String editorJson) {
        appLogService.logSanitizedResponse(sessionId, username, "editor_response", editorJson);
    }

    private void dumpEditorRepairResponse(String sessionId, String username, String editorJson) {
        appLogService.logSanitizedResponse(sessionId, username, "editor_response_repair", editorJson);
    }

    private void dumpCreatorRequest(String sessionId, String username, String updatedPlayerCardJson, String furtherEditRequest) {
        StringBuilder sb = new StringBuilder();
        sb.append("FURTHER EDIT REQUEST (natural language):\n");
        sb.append(furtherEditRequest == null ? "none" : furtherEditRequest).append("\n\n");
        sb.append("UPDATED PLAYER CARD (pre-creator):\n");
        String card = updatedPlayerCardJson == null ? "{}" : updatedPlayerCardJson;
        // limit preview to avoid huge files
        String preview = card.length() > 4000 ? card.substring(0, 4000) + "\n... (truncated)" : card;
        sb.append(preview);
        appLogService.logSanitizedResponse(sessionId, username, "creator_request", sb.toString());
    }

    private void dumpCreatorResponse(String sessionId, String username, String creatorJson) {
        appLogService.logSanitizedResponse(sessionId, username, "creator_response", creatorJson);
    }

    private void dumpCreatorRepairResponse(String sessionId, String username, String creatorJson) {
        appLogService.logSanitizedResponse(sessionId, username, "creator_response_repair", creatorJson);
    }
    
    public void markSessionZeroCompleted(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return;
        sessionZeroCompleted.put(sessionId, true);
        
        // Transition Logic: Extract Backstory from Session 0
        try {
            Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            if (campaignOpt.isPresent()) {
                Campaign campaign = campaignOpt.get();
                AdventureSummary current = campaign.getAdventureSummary();
                
                // Only run if summary is effectively empty (no history units yet)
                boolean isEmpty = current == null || current.getHistoryUnits() == null || current.getHistoryUnits().isEmpty();
                
                if (isEmpty) {
                    log.info("Session 0 completed for {}, running backstory extraction...", sessionId);
                    // Fetch all messages for context
                    List<ChatMessageEntity> entities = chatMessageRepository.findByCampaignOrderByMessageIndexAsc(campaign);
                    if (entities != null && !entities.isEmpty()) {
                        List<ChatMessage> allMessages = new java.util.ArrayList<>();
                        for (ChatMessageEntity e : entities) {
                            allMessages.add(new ChatMessage(e.getRole(), e.getContent()));
                        }
                        
                        // Call Special AI
                        String aiResp = aiService.callBackstoryExtractionAI(sessionId, allMessages);
                        String fixed = attemptJsonFix(aiResp);
                        String sanitized = responseSanitizer.sanitize(fixed, sessionId);
                        
                        String histUnitText = null;
                        String relUnitText = null;
                        try {
                            var node = objectMapper.readTree(sanitized);
                            var container = node.path("summary").isMissingNode() ? node.path("summery") : node.path("summary");
                            histUnitText = container.path("adventureHistory").asText("");
                            relUnitText = container.path("keyRelationships").asText("");
                        } catch (Exception ignored) {}
                        
                        if (!isSummaryErrorText(histUnitText)) {
                            if (current == null) current = AdventureSummary.createEmptyV2();
                            if (current.getHistoryUnits() == null) current.setHistoryUnits(new java.util.ArrayList<>());
                            if (current.getRelationshipsUnits() == null) current.setRelationshipsUnits(new java.util.ArrayList<>());

                            // Create Unit 1
                            AdventureUnit backstoryUnit = new AdventureUnit();
                            backstoryUnit.setId(java.util.UUID.randomUUID().toString());
                            backstoryUnit.setTs(System.currentTimeMillis());
                            backstoryUnit.setText(histUnitText == null ? "" : histUnitText);
                            
                            // Range covers all messages up to now
                            AdventureUnit.Range r = new AdventureUnit.Range();
                            r.setStartMessageIndex(0);
                            r.setEndMessageIndex(entities.size() - 1);
                            backstoryUnit.setRange(r);
                            
                            current.getHistoryUnits().add(backstoryUnit);
                            
                            // Create Rel Unit if exists
                            if (relUnitText != null && !relUnitText.trim().isEmpty()) {
                                AdventureUnit relUnit = new AdventureUnit();
                                relUnit.setId(java.util.UUID.randomUUID().toString());
                                relUnit.setTs(System.currentTimeMillis());
                                relUnit.setText(relUnitText);
                                java.util.List<AdventureUnit> relList = new java.util.ArrayList<>();
                                relList.add(relUnit);
                                current.setRelationshipsUnits(relList);
                            }
                            
                            // Important: Set last index so next summary starts AFTER these messages
                            current.setLastSummarizedMessageIndex(entities.size() - 1);
                            
                            // Update text blob
                            AdventureSummary updated = aggregateAndCap(current);
                            campaign.setAdventureSummary(updated);
                            campaignService.updateCampaign(campaign);
                            log.info("Backstory extracted and saved for session {}", sessionId);
                        }
                    }
                } else {
                    // Summary already exists, just ensure index is synced if needed (though unlikely for session 0)
                    log.info("Session 0 completed for {}, summary already exists, skipping extraction.", sessionId);
                }
            }
        } catch (Exception e) {
            log.error("Error running session 0 backstory extraction", e);
        }
    }

    // Removed deprecated callSessionZeroAgent()

    private void dumpSanitizedResponse(String sessionId, String kind, String json) {
        appLogService.logSanitizedResponse(sessionId, kind, json);
    }
    
    @Transactional
    public String generateSummary(String sessionId, List<ChatMessage> messages) {
        try {
            
            // If no messages, return fallback minimal object
            if (messages == null) messages = java.util.Collections.emptyList();

            // Try to load the campaign for this session to maintain units
            AdventureSummary updated;
            Campaign campaignToUpdate = null;
            try {
                Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionId(sessionId);
                if (campaignOpt.isPresent()) {
                    campaignToUpdate = campaignOpt.get();
                }
            } catch (Exception e) {
                
            }

            if (campaignToUpdate == null) {
                // Fallback to old behavior (stateless summarize) if no campaign exists
                
            String aiResponse = aiService.callSummarizeAI(sessionId, messages);
                String fixed = attemptJsonFix(aiResponse);
                String sanitized = responseSanitizer.sanitize(fixed, sessionId);
                try { objectMapper.readTree(sanitized); } catch (Exception ignore) {}
                return dumpAndReturn(sessionId, false, sanitized, "summary");
            }
            
            // Skip summarization during session zero / onboarding
            boolean s0Completed = Boolean.TRUE.equals(sessionZeroCompleted.get(sessionId));
            if (!s0Completed && campaignToUpdate != null) {
                s0Completed = Boolean.TRUE.equals(campaignToUpdate.getSessionZeroCompleted());
                if (s0Completed) sessionZeroCompleted.put(sessionId, true);
            }

            if (!s0Completed) {
                AdventureSummary current = campaignToUpdate.getAdventureSummary();
                if (current == null) {
                     current = AdventureSummary.createEmptyV2();
                     current.setAdventureHistory("Session 0 in progress...");
                }
                
                var root = objectMapper.createObjectNode();
                var sNode = objectMapper.createObjectNode();
                sNode.put("version", current.getVersion() == null ? 2 : current.getVersion());
                sNode.put("adventureHistory", current.getAdventureHistory() == null ? "" : current.getAdventureHistory());
                sNode.put("keyRelationships", current.getKeyRelationships() == null ? "" : current.getKeyRelationships());
                // Include empty units arrays
                sNode.set("historyUnits", objectMapper.createArrayNode());
                sNode.set("relationshipsUnits", objectMapper.createArrayNode());
                sNode.put("lastSummarizedMessageIndex", -1);
                
                root.set("summary", sNode);
                root.set("summery", sNode.deepCopy());
                return objectMapper.writeValueAsString(root);
            }

            // Ensure summary object
            AdventureSummary current = campaignToUpdate.getAdventureSummary();
            if (current == null) current = AdventureSummary.createEmptyV2();
            if (current.getVersion() == null) current.setVersion(2);
            if (current.getHistoryUnits() == null) current.setHistoryUnits(new java.util.ArrayList<>());
            if (current.getRelationshipsUnits() == null) current.setRelationshipsUnits(new java.util.ArrayList<>());
            if (current.getLastSummarizedMessageIndex() == null) current.setLastSummarizedMessageIndex(-1);

            // CRITICAL FIX: Use DATABASE messages, not frontend-sent messages!
            // Frontend only sends last 100 messages, but we need the full history with correct indices.
            List<ChatMessageEntity> dbMessages = chatMessageRepository.findByCampaignOrderByMessageIndexAsc(campaignToUpdate);
            
            // Determine the highest message index in DB (this is the true total)
            int maxDbIndex = dbMessages.isEmpty() ? -1 : dbMessages.get(dbMessages.size() - 1).getMessageIndex();
            int dbMessageCount = dbMessages.size();
            int frontendSentCount = messages != null ? messages.size() : 0;
            
            int lastIdx = current.getLastSummarizedMessageIndex() == null ? -1 : current.getLastSummarizedMessageIndex();
            int nextStart = lastIdx + 1;
            int nextEnd = nextStart + 9; // 10 messages slice
            if (nextStart < 0) nextStart = 0;

            log.info("[Summary Debug] ========== SUMMARY REQUEST ==========");
            log.info("[Summary Debug] sessionId={}", sessionId);
            log.info("[Summary Debug] Frontend sent {} messages", frontendSentCount);
            log.info("[Summary Debug] Database has {} messages (maxIndex={})", dbMessageCount, maxDbIndex);
            log.info("[Summary Debug] lastSummarizedMessageIndex={}", lastIdx);
            log.info("[Summary Debug] Next slice to summarize: [{} - {}]", nextStart, nextEnd);
            log.info("[Summary Debug] Discrepancy check: frontendCount={} vs dbCount={} vs lastSummarizedIdx+1={}", 
                frontendSentCount, dbMessageCount, lastIdx + 1);
            
            boolean hasEnoughMessages = maxDbIndex >= nextEnd;
            log.info("[Summary Debug] Has enough messages for next slice? {} (need index {}, have {})", 
                hasEnoughMessages, nextEnd, maxDbIndex);

            if (!hasEnoughMessages) {
                log.info("[Summary Debug] ❌ NOT ENOUGH MESSAGES - need index {} but max DB index is {}, skipping AI call", nextEnd, maxDbIndex);
                log.info("[Summary Debug] This means: {} more messages needed before next summary", nextEnd - maxDbIndex);
                updated = aggregateAndCap(current);
            } else {
                log.info("[Summary Debug] ✅ ENOUGH MESSAGES - proceeding with AI summarization");
                // Build slice from DB messages by filtering on messageIndex range
                List<ChatMessage> slice = new java.util.ArrayList<>();
                for (ChatMessageEntity entity : dbMessages) {
                    int idx = entity.getMessageIndex();
                    if (idx >= nextStart && idx <= nextEnd) {
                        slice.add(new ChatMessage(entity.getRole(), entity.getContent()));
                    }
                }
                log.info("[Summary Debug] Built slice with {} messages from range [{}, {}]", slice.size(), nextStart, nextEnd);
                
                // Safety check: if we couldn't find enough messages in the range, skip
                if (slice.size() < 10) {
                    log.warn("[Summary Debug] ⚠️ Could only find {} messages in range [{}, {}], need 10. Skipping.", slice.size(), nextStart, nextEnd);
                    updated = aggregateAndCap(current);
                } else {
                    // Build context from most recent history aggregated text (last 1000 chars)
                String context = current.getAdventureHistory() == null ? "" : current.getAdventureHistory();
                if (context.length() > 1000) context = context.substring(context.length() - 1000);
                // Build context for relationships (existing character summary, capped)
                String relContext = current.getKeyRelationships() == null ? "" : current.getKeyRelationships();
                if (relContext.length() > 3000) relContext = relContext.substring(relContext.length() - 3000);

                // Create synthetic message list for AI: one system context + user slice lines
                List<ChatMessage> aiInput = new java.util.ArrayList<>();
                StringBuilder sys = new StringBuilder();
                sys.append("CONTEXT FOR SUMMARIZER\n");
                sys.append("Existing adventure summary excerpt (context only; do NOT repeat):\n").append(context).append("\n---\n");
                sys.append("Existing character relationships summary (input for rewrite):\n").append(relContext).append("\n---\n");
                sys.append("INSTRUCTIONS:\n");
                sys.append("- STORY (adventureHistory): Describe ONLY new events from the last chat messages. One concise paragraph. This will be appended to the existing summary. Do NOT restate prior events.\n");
                sys.append("- CHARACTERS (keyRelationships): Write a summary of character relationships and NPC details from ONLY the new chat messages. Focus on new characters introduced, relationship changes, and important NPC details. This chunk will be appended to existing character records.\n");
                aiInput.add(new ChatMessage("system", sys.toString()));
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
                    
                }

                // Detect error/fallback responses: do NOT mutate units or indices on error
                boolean hasError = isSummaryErrorText(histUnitText) || isSummaryErrorText(relUnitText);

                if (!hasError) {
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
                        // Accumulate relationship units (like history units)
                        current.getRelationshipsUnits().add(newRel);
                    }

                    current.setLastSummarizedMessageIndex(nextEnd);
                    log.info("[Summary Debug] ✅ SUCCESS - summarized messages {}-{}, new lastIdx={}, historyUnits={}, relUnits={}", 
                        nextStart, nextEnd, nextEnd, current.getHistoryUnits().size(), current.getRelationshipsUnits().size());

                    // Compress history if we have at least 10 units: compress oldest 5 into one unit
                    if (current.getHistoryUnits().size() >= 10) {
                        current = compressOldestFiveIntoOne(sessionId, current);
                    }
                    
                    // Compress relationships if we have at least 10 units: compress oldest 5 into one unit
                    if (current.getRelationshipsUnits().size() >= 10) {
                        current = compressRelationshipsOldestFive(sessionId, current);
                    }

                    updated = aggregateAndCap(current);
                    } else {
                        // Leave untouched on error; return current aggregated state
                        updated = aggregateAndCap(current);
                    }
                }
            }

            // Persist back to the campaign
            campaignToUpdate.setAdventureSummary(updated);
            try {
                campaignService.updateCampaign(campaignToUpdate);
            } catch (Exception e) {
                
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
            int finalLastIdx = updated.getLastSummarizedMessageIndex() == null ? -1 : updated.getLastSummarizedMessageIndex();
            sNode.put("lastSummarizedMessageIndex", finalLastIdx);
            // Emit canonical key 'summary' and legacy alias 'summery' for backward compatibility
            root.set("summary", sNode);
            root.set("summery", sNode.deepCopy());
            String jsonOut = objectMapper.writeValueAsString(root);
            String sanitized = responseSanitizer.sanitize(jsonOut, sessionId);
            log.info("[Summary Debug] ========== SUMMARY RESPONSE ==========");
            log.info("[Summary Debug] Returning lastSummarizedMessageIndex={}, historyUnits={}, relUnits={}", 
                finalLastIdx, updated.getHistoryUnits().size(), updated.getRelationshipsUnits().size());
            log.info("[Summary Debug] Response length: {} chars", sanitized.length());
            return dumpAndReturn(sessionId, false, sanitized, "summary");
            
        } catch (JsonProcessingException e) {
            log.error("Invalid JSON response from summarize AI", e);
            return createSummaryErrorResponse();
        } catch (Exception e) {
            log.error("Error generating summary", e);
            return createSummaryErrorResponse();
        }
    }

    /**
     * Update summary units from user edits and re-aggregate the display strings.
     * Called by the summary editor endpoint.
     */
    public AdventureSummary updateSummaryUnits(Long campaignId, List<AdventureUnit> historyUnits, List<AdventureUnit> relationshipsUnits) {
        Optional<Campaign> campaignOpt = campaignService.getCampaignById(campaignId);
        if (campaignOpt.isEmpty()) {
            throw new IllegalArgumentException("Campaign not found: " + campaignId);
        }
        Campaign campaign = campaignOpt.get();
        AdventureSummary current = campaign.getAdventureSummary();
        if (current == null) {
            current = AdventureSummary.createEmptyV2();
        }
        
        // Update the units with edited versions (matching by id, updating text and ts)
        if (historyUnits != null) {
            for (AdventureUnit editedUnit : historyUnits) {
                if (editedUnit.getId() == null) continue;
                for (AdventureUnit existingUnit : current.getHistoryUnits()) {
                    if (editedUnit.getId().equals(existingUnit.getId())) {
                        existingUnit.setText(editedUnit.getText());
                        existingUnit.setTs(System.currentTimeMillis()); // Update timestamp
                        break;
                    }
                }
            }
        }
        
        if (relationshipsUnits != null) {
            for (AdventureUnit editedUnit : relationshipsUnits) {
                if (editedUnit.getId() == null) continue;
                for (AdventureUnit existingUnit : current.getRelationshipsUnits()) {
                    if (editedUnit.getId().equals(existingUnit.getId())) {
                        existingUnit.setText(editedUnit.getText());
                        existingUnit.setTs(System.currentTimeMillis()); // Update timestamp
                        break;
                    }
                }
            }
        }
        
        // Re-aggregate the display strings
        AdventureSummary updated = aggregateAndCap(current);
        
        // Persist
        campaign.setAdventureSummary(updated);
        campaignService.updateCampaign(campaign);
        
        log.info("Summary units updated and re-aggregated for campaign {}", campaignId);
        return updated;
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
            aiInput.add(new ChatMessage("system", "Combine the following five narrative units into one concise unit capturing long-term story beats. Output in JSON {\"summary\":{\"adventureHistory\":\"...\",\"keyRelationships\":\"...\"}}. shrink relationships to 2/3 of its former size, prioritize shrinking info about dead characters and fleeting interactions."));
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
            // If condense failed or produced an error marker/empty text, leave units untouched
            if (isSummaryErrorText(text)) {
                return current;
            }
            AdventureUnit merged = new AdventureUnit();
            merged.setId(java.util.UUID.randomUUID().toString());
            merged.setTs(System.currentTimeMillis());
            merged.setText(text);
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
            
            return current;
        }
    }

    private AdventureSummary compressRelationshipsOldestFive(String sessionId, AdventureSummary current) {
        try {
            if (current.getRelationshipsUnits() == null || current.getRelationshipsUnits().size() < 10) return current;
            // Take first 5 relationship units
            var oldestFive = new java.util.ArrayList<>(current.getRelationshipsUnits().subList(0, 5));
            // Build AI input: combine the five unit texts for character relationships
            java.util.List<ChatMessage> aiInput = new java.util.ArrayList<>();
            aiInput.add(new ChatMessage("system", "Combine the following five character relationship units into one concise unit. Preserve all characters and their relationships - do NOT remove characters unless they were very episodic/minor. Merge duplicate character entries, keeping the most recent information. Output in JSON {\"summary\":{\"adventureHistory\":\"\",\"keyRelationships\":\"...\"}}"));
            for (int i = 0; i < oldestFive.size(); i++) {
                String content = (i+1) + ") " + (oldestFive.get(i).getText() == null ? "" : oldestFive.get(i).getText());
                aiInput.add(new ChatMessage("user", content));
            }
            String aiResp = aiService.callSummarizeAI(sessionId, aiInput);
            String fixed = attemptJsonFix(aiResp);
            String summarized = fixed;
            try { summarized = responseSanitizer.sanitize(fixed, sessionId); } catch (Exception ignored) {}
            String text = null;
            try { 
                var node = objectMapper.readTree(summarized); 
                var c = node.path("summary").isMissingNode() ? node.path("summery") : node.path("summary"); 
                text = c.path("keyRelationships").asText(""); 
            } catch (Exception ignored) {}
            // If compression failed or produced an error marker/empty text, leave units untouched
            if (isSummaryErrorText(text) || text == null || text.trim().isEmpty()) {
                return current;
            }
            AdventureUnit merged = new AdventureUnit();
            merged.setId(java.util.UUID.randomUUID().toString());
            merged.setTs(System.currentTimeMillis());
            merged.setText(text);

            // Replace first 5 with merged
            var rest = new java.util.ArrayList<>(current.getRelationshipsUnits().subList(5, current.getRelationshipsUnits().size()));
            java.util.List<AdventureUnit> next = new java.util.ArrayList<>();
            next.add(merged);
            next.addAll(rest);
            current.setRelationshipsUnits(next);
            return current;
        } catch (Exception e) {
            log.warn("Failed to compress relationship units for session {}", sessionId, e);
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

    private String normalizeStoryNotes(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.length() > MAX_STORY_NOTES_LEN) {
            return trimmed.substring(0, MAX_STORY_NOTES_LEN);
        }
        return trimmed;
    }
    
    private String attemptJsonFix(String jsonResponse) {
        if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
            
            return jsonResponse;
        }
        
        String trimmed = jsonResponse.trim();
        
        // Remove markdown code blocks if present (e.g., ```json ... ```)
        if (trimmed.startsWith("```json") || trimmed.startsWith("```")) {
            
            // Find the first newline after the opening ```
            int startIndex = trimmed.indexOf('\n');
            if (startIndex == -1) startIndex = trimmed.indexOf("```json") + 7; // Skip ```json
            else startIndex++; // Skip the newline
            
            // Find the last ``` before the end
            int endIndex = trimmed.lastIndexOf("```");
            
            if (startIndex > 0 && endIndex > startIndex) {
                trimmed = trimmed.substring(startIndex, endIndex).trim();
            } else {
                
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
        }
        // Pattern 2: ...}"}}  -> ...}} (quote between closing braces)
        else if (fixed.length() > 4 && 
            fixed.endsWith("}") && 
            charFromEndIs(fixed, 2, '}') &&
            charFromEndIs(fixed, 3, '"') &&
            charFromEndIs(fixed, 4, '}')) {
            
            fixed = cutFromEnd(fixed, 3) + "}}";
        }
        // Pattern 3: ...}}"} -> ...}} (single quote after proper closing, but no double brace before)
        else if (fixed.length() > 3 && fixed.endsWith("\"}") && charFromEndIs(fixed, 3, '}')) {
            fixed = cutFromEnd(fixed, 2) + "}";
        }
        
        // All other patterns including ...world?"} are VALID and should not be touched!
        
        if (!fixed.equals(trimmed)) {
            trimmed = fixed;
        }
        
        // Check for bracket/brace imbalances even in seemingly complete JSON
        try {
            // Try a quick parse to see if there are structure issues
            objectMapper.readTree(trimmed);
            return trimmed; // JSON is valid, return as-is
        } catch (JsonProcessingException e) {
            
            
            // Try to fix structural issues
            String structurallyFixed = fixJsonStructuralIssues(trimmed);
            
            try {
                // Validate the fix
                objectMapper.readTree(structurallyFixed);
                return structurallyFixed;
            } catch (JsonProcessingException e2) {
                log.error("Could not repair JSON structural issues, falling back to truncation repair");
                
                // Fallback to original truncation logic
                if (!trimmed.endsWith("}")) {
                    
                    // Find the last valid JSON structure we can work with
                    int lastValidPosition = findLastValidJsonPosition(trimmed);
                    if (lastValidPosition > 0) {
                        String truncatedJson = trimmed.substring(0, lastValidPosition);
                        
                        // Now properly close the JSON structure
                        String fixedStructure = closeJsonStructure(truncatedJson);
                        return fixedStructure;
                    }
                }
                
                // Final fallback: create minimal valid response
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
        out = out.replace('"','"').replace('"','"').replace('"','"').replace('"','"');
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
                        braceCount = 0; // Reset to prevent negative count
                    }
                }
                else if (c == '[') bracketCount++;
                else if (c == ']') {
                    bracketCount--;
                    // Check for unbalanced brackets  
                    if (bracketCount < 0) {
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
        }
        
        // Close any open braces
        for (int i = 0; i < braceCount; i++) {
            result.append("}");
        }
        
        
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
                        prev = c;
                        continue; // Skip this extra closing brace
                    }
                } else if (c == '[') {
                    bracketCount++;
                } else if (c == ']') {
                    bracketCount--;
                    // If we have negative bracket count, we have extra closing brackets
                    if (bracketCount < 0) {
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
        }
        
        for (int i = 0; i < braceCount; i++) {
            fixed.append('}');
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
        // Ensure playerCardDelta is always present, even if null
        if (!merged.has("playerCardDelta")) {
            merged.putNull("playerCardDelta");
        }
        return merged;
    }

    private String applyDeltaToPlayerCardJson(String currentPlayerCardJson,
                                              com.fasterxml.jackson.databind.JsonNode playerCardNode,
                                              com.fasterxml.jackson.databind.JsonNode playerCardDeltaNode) {
        try {
            com.fasterxml.jackson.databind.node.ObjectNode root = (currentPlayerCardJson == null || currentPlayerCardJson.isBlank())
                    ? objectMapper.createObjectNode()
                    : (com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(currentPlayerCardJson);

            // Overlay scalar fields from playerCard
            if (playerCardNode != null && playerCardNode.isObject()) {
                com.fasterxml.jackson.databind.node.ObjectNode pc = (com.fasterxml.jackson.databind.node.ObjectNode) playerCardNode;
                pc.fieldNames().forEachRemaining(fn -> root.set(fn, pc.get(fn)));
            }

            if (playerCardDeltaNode == null || !playerCardDeltaNode.isObject()) {
                return objectMapper.writeValueAsString(root);
            }

            com.fasterxml.jackson.databind.node.ObjectNode delta = (com.fasterxml.jackson.databind.node.ObjectNode) playerCardDeltaNode;

            // Ensure arrays exist
            com.fasterxml.jackson.databind.node.ArrayNode loot = ensureArray(root, "loot");
            com.fasterxml.jackson.databind.node.ArrayNode spells = ensureArray(root, "spells");

            // Deletes first
            removeByIds(loot, delta.get("lootDeleteIds"), "item_id_suggestion");
            removeByIds(spells, delta.get("spellsDeleteIds"), "id_suggestion");

            // Upserts
            upsertById(loot, delta.get("lootUpsert"), "item_id_suggestion");
            upsertById(spells, delta.get("spellsUpsert"), "id_suggestion");

            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            return currentPlayerCardJson == null ? "{}" : currentPlayerCardJson;
        }
    }

    private com.fasterxml.jackson.databind.node.ArrayNode ensureArray(com.fasterxml.jackson.databind.node.ObjectNode root, String field) {
        com.fasterxml.jackson.databind.JsonNode node = root.get(field);
        if (node != null && node.isArray()) return (com.fasterxml.jackson.databind.node.ArrayNode) node;
        com.fasterxml.jackson.databind.node.ArrayNode created = objectMapper.createArrayNode();
        root.set(field, created);
        return created;
    }

    private void removeByIds(com.fasterxml.jackson.databind.node.ArrayNode arr, com.fasterxml.jackson.databind.JsonNode idsNode, String idField) {
        if (arr == null || idsNode == null || !idsNode.isArray()) return;
        java.util.Set<String> toRemove = new java.util.HashSet<>();
        for (com.fasterxml.jackson.databind.JsonNode id : idsNode) {
            if (id != null && id.isTextual()) toRemove.add(id.asText().trim().toLowerCase());
        }
        if (toRemove.isEmpty()) return;
        com.fasterxml.jackson.databind.node.ArrayNode next = objectMapper.createArrayNode();
        for (com.fasterxml.jackson.databind.JsonNode el : arr) {
            if (el != null && el.isObject()) {
                com.fasterxml.jackson.databind.JsonNode id = el.get(idField);
                String val = (id == null || !id.isTextual()) ? "" : id.asText().trim().toLowerCase();
                if (toRemove.contains(val)) continue;
            }
            next.add(el);
        }
        // replace content
        while (arr.size() > 0) arr.remove(0);
        for (com.fasterxml.jackson.databind.JsonNode el : next) arr.add(el);
    }

    private void upsertById(com.fasterxml.jackson.databind.node.ArrayNode arr, com.fasterxml.jackson.databind.JsonNode upserts, String idField) {
        if (arr == null || upserts == null || !upserts.isArray()) return;
        for (com.fasterxml.jackson.databind.JsonNode up : upserts) {
            if (up == null || !up.isObject()) continue;
            com.fasterxml.jackson.databind.JsonNode id = up.get(idField);
            String val = (id == null || !id.isTextual()) ? null : id.asText().trim().toLowerCase();
            if (val == null || val.isEmpty()) continue;
            int idx = indexOfId(arr, idField, val);
            if (idx >= 0) {
                // Micro-merge: CHARGES-only partial update for custom entities (non-DB)
                try {
                    com.fasterxml.jackson.databind.node.ObjectNode upObj = (com.fasterxml.jackson.databind.node.ObjectNode) up;
                    com.fasterxml.jackson.databind.JsonNode existingNode = arr.get(idx);
                    if (existingNode != null && existingNode.isObject()) {
                        com.fasterxml.jackson.databind.node.ObjectNode existingObj = (com.fasterxml.jackson.databind.node.ObjectNode) existingNode;
                        boolean applied = false;
                        if ("id_suggestion".equals(idField) && isChargesOnlySpellUpsert(upObj)) {
                            applyChargesOnlyToExistingSpell(existingObj, upObj);
                            applied = true;
                        } else if ("item_id_suggestion".equals(idField) && isChargesOnlyItemUpsert(upObj)) {
                            applyChargesOnlyToExistingItem(existingObj, upObj);
                            applied = true;
                        } else if ("item_id_suggestion".equals(idField) && isQuantityOnlyItemUpsert(upObj)) {
                            applyQuantityOnlyToExistingItem(existingObj, upObj);
                            applied = true;
                        }
                        if (applied) {
                            arr.set(idx, existingObj);
                        } else {
                            arr.set(idx, up);
                        }
                    } else {
                        arr.set(idx, up);
                    }
                } catch (Exception ignore) {
                    arr.set(idx, up);
                }
            } else {
                arr.add(up);
            }
        }
    }

    private boolean isChargesOnlySpellUpsert(com.fasterxml.jackson.databind.node.ObjectNode up) {
        // Allowed top-level keys: id_suggestion, effects
        java.util.Iterator<String> it = up.fieldNames();
        java.util.Set<String> keys = new java.util.HashSet<>();
        while (it.hasNext()) keys.add(it.next());
        if (!(keys.contains("id_suggestion") && keys.contains("effects"))) return false;
        if (!keys.stream().allMatch(k -> k.equals("id_suggestion") || k.equals("effects"))) return false;
        com.fasterxml.jackson.databind.JsonNode eff = up.get("effects");
        return isChargesOnlyEffectsArray(eff);
    }

    private boolean isChargesOnlyItemUpsert(com.fasterxml.jackson.databind.node.ObjectNode up) {
        // Allowed top-level keys: item_id_suggestion, properties with only effects
        java.util.Iterator<String> it = up.fieldNames();
        java.util.Set<String> keys = new java.util.HashSet<>();
        while (it.hasNext()) keys.add(it.next());
        if (!(keys.contains("item_id_suggestion") && keys.contains("properties"))) return false;
        if (!keys.stream().allMatch(k -> k.equals("item_id_suggestion") || k.equals("properties"))) return false;
        com.fasterxml.jackson.databind.JsonNode props = up.get("properties");
        if (props == null || !props.isObject()) return false;
        java.util.Iterator<String> pit = props.fieldNames();
        java.util.Set<String> pkeys = new java.util.HashSet<>();
        while (pit.hasNext()) pkeys.add(pit.next());
        if (!(pkeys.size() == 1 && pkeys.contains("effects"))) return false;
        return isChargesOnlyEffectsArray(props.get("effects"));
    }

    private boolean isQuantityOnlyItemUpsert(com.fasterxml.jackson.databind.node.ObjectNode up) {
        // Allowed top-level keys: item_id_suggestion, quantity
        java.util.Iterator<String> it = up.fieldNames();
        java.util.Set<String> keys = new java.util.HashSet<>();
        while (it.hasNext()) keys.add(it.next());
        if (!keys.contains("item_id_suggestion") || !keys.contains("quantity")) return false;
        if (!keys.stream().allMatch(k -> k.equals("item_id_suggestion") || k.equals("quantity"))) return false;
        com.fasterxml.jackson.databind.JsonNode qty = up.get("quantity");
        return qty != null && qty.canConvertToInt();
    }

    private void applyQuantityOnlyToExistingItem(com.fasterxml.jackson.databind.node.ObjectNode existing, com.fasterxml.jackson.databind.node.ObjectNode up) {
        com.fasterxml.jackson.databind.JsonNode qty = up.get("quantity");
        if (qty != null && qty.canConvertToInt()) {
            existing.put("quantity", qty.asInt());
        }
    }

    private boolean isChargesOnlyEffectsArray(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty()) return false;
        for (com.fasterxml.jackson.databind.JsonNode e : node) {
            if (e == null || !e.isObject()) return false;
            com.fasterxml.jackson.databind.JsonNode id = e.get("id");
            com.fasterxml.jackson.databind.JsonNode type = e.get("type");
            if (id == null || !id.isTextual()) return false;
            if (type == null || !type.isTextual() || !"CHARGES".equals(type.asText())) return false;
            com.fasterxml.jackson.databind.JsonNode props = e.get("properties");
            if (props == null || !props.isObject()) return false;
            java.util.Iterator<String> it = props.fieldNames();
            java.util.Set<String> keys = new java.util.HashSet<>();
            while (it.hasNext()) keys.add(it.next());
            if (!(keys.size() == 1 && keys.contains("chargesUsed"))) return false;
            com.fasterxml.jackson.databind.JsonNode used = props.get("chargesUsed");
            if (used == null || !used.canConvertToInt()) return false;
        }
        return true;
    }

    private void applyChargesOnlyToExistingSpell(com.fasterxml.jackson.databind.node.ObjectNode existing, com.fasterxml.jackson.databind.node.ObjectNode up) {
        com.fasterxml.jackson.databind.JsonNode existingEff = existing.get("effects");
        if (existingEff == null || !existingEff.isArray()) return;
        com.fasterxml.jackson.databind.node.ArrayNode next = objectMapper.createArrayNode();
        for (com.fasterxml.jackson.databind.JsonNode cur : existingEff) {
            if (cur != null && cur.isObject()) {
                com.fasterxml.jackson.databind.node.ObjectNode curObj = (com.fasterxml.jackson.databind.node.ObjectNode) cur;
                String curId = String.valueOf(curObj.get("id") != null ? curObj.get("id").asText() : "");
                String curType = String.valueOf(curObj.get("type") != null ? curObj.get("type").asText() : "");
                if ("CHARGES".equals(curType)) {
                    com.fasterxml.jackson.databind.JsonNode incArr = up.get("effects");
                    if (incArr != null && incArr.isArray()) {
                        for (com.fasterxml.jackson.databind.JsonNode inc : incArr) {
                            if (inc != null && inc.isObject()) {
                                String incId = String.valueOf(inc.get("id") != null ? inc.get("id").asText() : "");
                                if (curId.equals(incId)) {
                                    com.fasterxml.jackson.databind.JsonNode used = inc.get("properties") != null ? inc.get("properties").get("chargesUsed") : null;
                                    if (used != null && used.canConvertToInt()) {
                                        com.fasterxml.jackson.databind.node.ObjectNode props = curObj.has("properties") && curObj.get("properties").isObject()
                                                ? (com.fasterxml.jackson.databind.node.ObjectNode) curObj.get("properties")
                                                : objectMapper.createObjectNode();
                                        props.put("chargesUsed", used.asInt());
                                        curObj.set("properties", props);
                                    }
                                }
                            }
                        }
                    }
                }
                next.add(curObj);
            } else {
                next.add(cur);
            }
        }
        existing.set("effects", next);
    }

    private void applyChargesOnlyToExistingItem(com.fasterxml.jackson.databind.node.ObjectNode existing, com.fasterxml.jackson.databind.node.ObjectNode up) {
        com.fasterxml.jackson.databind.JsonNode props = existing.get("properties");
        if (props == null || !props.isObject()) return;
        com.fasterxml.jackson.databind.node.ObjectNode propsObj = (com.fasterxml.jackson.databind.node.ObjectNode) props;
        com.fasterxml.jackson.databind.JsonNode existingEff = propsObj.get("effects");
        if (existingEff == null || !existingEff.isArray()) return;
        com.fasterxml.jackson.databind.node.ArrayNode next = objectMapper.createArrayNode();
        for (com.fasterxml.jackson.databind.JsonNode cur : existingEff) {
            if (cur != null && cur.isObject()) {
                com.fasterxml.jackson.databind.node.ObjectNode curObj = (com.fasterxml.jackson.databind.node.ObjectNode) cur;
                String curId = String.valueOf(curObj.get("id") != null ? curObj.get("id").asText() : "");
                String curType = String.valueOf(curObj.get("type") != null ? curObj.get("type").asText() : "");
                if ("CHARGES".equals(curType)) {
                    com.fasterxml.jackson.databind.JsonNode upProps = up.get("properties");
                    com.fasterxml.jackson.databind.JsonNode incArr = (upProps != null && upProps.isObject()) ? upProps.get("effects") : null;
                    if (incArr != null && incArr.isArray()) {
                        for (com.fasterxml.jackson.databind.JsonNode inc : incArr) {
                            if (inc != null && inc.isObject()) {
                                String incId = String.valueOf(inc.get("id") != null ? inc.get("id").asText() : "");
                                if (curId.equals(incId)) {
                                    com.fasterxml.jackson.databind.JsonNode used = inc.get("properties") != null ? inc.get("properties").get("chargesUsed") : null;
                                    if (used != null && used.canConvertToInt()) {
                                        com.fasterxml.jackson.databind.node.ObjectNode propsE = curObj.has("properties") && curObj.get("properties").isObject()
                                                ? (com.fasterxml.jackson.databind.node.ObjectNode) curObj.get("properties")
                                                : objectMapper.createObjectNode();
                                        propsE.put("chargesUsed", used.asInt());
                                        curObj.set("properties", propsE);
                                    }
                                }
                            }
                        }
                    }
                }
                next.add(curObj);
            } else {
                next.add(cur);
            }
        }
        propsObj.set("effects", next);
        existing.set("properties", propsObj);
    }

    private int indexOfId(com.fasterxml.jackson.databind.node.ArrayNode arr, String idField, String idLower) {
        for (int i = 0; i < arr.size(); i++) {
            com.fasterxml.jackson.databind.JsonNode el = arr.get(i);
            if (el != null && el.isObject()) {
                com.fasterxml.jackson.databind.JsonNode id = el.get(idField);
                String val = (id == null || !id.isTextual()) ? "" : id.asText().trim().toLowerCase();
                if (idLower.equals(val)) return i;
            }
        }
        return -1;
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

    private com.fasterxml.jackson.databind.node.ObjectNode ensurePlayerCardDeltaPresent(com.fasterxml.jackson.databind.node.ObjectNode node) {
        if (node == null) return node;
        if (!node.has("playerCardDelta")) {
            node.putNull("playerCardDelta");
        }
        return node;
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
    
    // Treat empty or known warning texts as error for summary/condense guards
    private boolean isSummaryErrorText(String text) {
        if (text == null) return true;
        String t = text.trim();
        if (t.isEmpty()) return true;
        String lower = t.toLowerCase();
        return lower.contains("summary unavailable")
                || lower.contains("unable to generate summary")
                || lower.contains("dm unavailable");
    }

    // --- DB-assisted item flow helpers ---
    private String appendDbHints(String sessionId, String editRequestText) {
        if (editRequestText == null || editRequestText.isBlank()) return editRequestText;
        String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
        String fileName = String.format("db_hints_%s_%s.txt", sessionId, ts);
        StringBuilder dump = new StringBuilder();
        dump.append("DB HINTS DEBUG\n");
        dump.append("sessionId=").append(sessionId).append("\n");
        dump.append("Original EDIT REQUEST (sanitized):\n").append(editRequestText).append("\n\n");
        try {
            var campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            if (campaignOpt.isEmpty()) {
                dump.append("Reason: campaign not found by sessionId. hints_appended=false\n");
                appLogService.logSanitizedResponse(sessionId, "db_hints", dump.toString());
                return editRequestText;
            }
            Campaign campaign = campaignOpt.get();
            PlayerCard active = campaign.getActivePlayerCard();
            dump.append("campaignId=").append(campaign.getId()).append(", activePlayerCardId=")
                .append(active == null ? "null" : String.valueOf(active.getId())).append("\n");
            if (active == null) {
                dump.append("Note: active player card is null; proceeding with System+Campaign search only.\n");
            }

            // Common instruction/property words that are NOT D&D entities
            java.util.Set<String> stopwords = java.util.Set.of(
                "add", "set", "to", "the", "and", "with", "in", "on", "of", "a", "an", "inventory",
                "race", "class", "level", "background", "proficiency", "proficiencies", "granting",
                "feature", "features", "ability", "stat", "stats", "saving", "throws", "saving throws",
                "strength", "dexterity", "constitution", "intelligence", "wisdom", "charisma",
                "str", "dex", "con", "int", "wis", "cha", "armor", "shields", "weapons"
            );
            
            java.util.Set<String> candidates = new java.util.LinkedHashSet<>();
            java.util.List<String> quoted = new java.util.ArrayList<>();
            java.util.List<String> caps = new java.util.ArrayList<>();
            java.util.List<String> tokens = new java.util.ArrayList<>();
            // 1) Quoted phrases
            java.util.regex.Matcher qm = java.util.regex.Pattern.compile("\"([^\"]{2,60})\"").matcher(editRequestText);
            while (qm.find() && candidates.size() < 20) {
                String phrase = qm.group(1).trim();
                if (phrase.length() >= 3 && !stopwords.contains(phrase.toLowerCase())) {
                    candidates.add(phrase); quoted.add(phrase);
                }
            }
            // 2) Simple capitalized sequences (up to 4 words) - NOW WITH STOPWORDS FILTER
            java.util.regex.Matcher cm = java.util.regex.Pattern.compile("\\b([A-Z][a-zA-Z]+(?:\\s+[A-Z][a-zA-Z]+){0,3})\\b").matcher(editRequestText);
            while (cm.find() && candidates.size() < 20) {
                String phrase = cm.group(1).trim();
                // Filter out instruction words and common property names
                if (phrase.length() >= 3 && !stopwords.contains(phrase.toLowerCase())) {
                    candidates.add(phrase); caps.add(phrase);
                }
            }
            // 3) Fallback: lowercase tokens (length>=3) to catch items like "longsword"
            for (String w : editRequestText.split("[^A-Za-z0-9_]+")) {
                String t = w == null ? "" : w.trim();
                if (t.length() >= 3 && t.matches("[A-Za-z][A-Za-z0-9_-]*")) {
                    // basic stopwords filter
                    String tl = t.toLowerCase();
                    if (!stopwords.contains(tl)) {
                        if (candidates.size() < 20) { 
                            candidates.add(t); 
                            tokens.add(t);
                            // Also add singular form if word ends with 's' (to match "darts" with "dart")
                            if (t.length() > 4 && t.toLowerCase().endsWith("s")) {
                                String singular = t.substring(0, t.length() - 1);
                                if (!stopwords.contains(singular.toLowerCase()) && candidates.size() < 20) {
                                    candidates.add(singular);
                                    tokens.add(singular);
                                }
                            }
                        }
                    }
                }
            }
            dump.append("Extracted candidates:\n");
            dump.append("- quoted: ").append(quoted.toString()).append("\n");
            dump.append("- capitalized: ").append(caps.toString()).append("\n");
            dump.append("- tokens: ").append(tokens.toString()).append("\n\n");
            if (candidates.isEmpty()) {
                dump.append("Reason: no candidates extracted. hints_appended=false\n");
                appLogService.logSanitizedResponse(sessionId, "db_hints", dump.toString());
                return editRequestText;
            }

            // Helper class to track match quality for sorting
            class ItemMatch {
                Item item;
                String query;
                int matchScore;
                String candidateType; // "quoted", "caps", or "token"
                
                ItemMatch(Item item, String query, int score, String type) {
                    this.item = item;
                    this.query = query;
                    this.matchScore = score;
                    this.candidateType = type;
                }
            }
            
            // Calculate match score for an item against a query
            java.util.function.BiFunction<Item, String, Integer> calcScore = (item, query) -> {
                String itemName = safe(item.getName()).toLowerCase();
                String queryLower = query.toLowerCase();
                if (itemName.equals(queryLower)) return 1000;           // Exact match
                if (itemName.startsWith(queryLower)) return 500;        // Starts with
                if (itemName.matches(".*\\b" + java.util.regex.Pattern.quote(queryLower) + "\\b.*")) return 300; // Full word
                if (itemName.contains(queryLower)) return 100;          // Contains
                return 10;                                               // Partial/fuzzy
            };
            
            // PART 1: Shadow component words when their parent phrase isn't found
            // First pass: search quoted and caps to find which multi-word phrases have 0 results
            java.util.Set<String> shadowedWords = new java.util.HashSet<>();
            java.util.List<String> notFoundCandidates = new java.util.ArrayList<>();
            
            for (String phrase : quoted) {
                if (phrase.contains(" ")) { // Multi-word phrase
                    java.util.List<Item> results = active != null 
                        ? itemService.searchItemsByName(phrase, campaign, active)
                        : new java.util.ArrayList<Item>() {{ 
                            addAll(itemService.searchSystemItemsByName(phrase));
                            addAll(itemService.searchCampaignItemsByName(phrase, campaign));
                        }};
                    if (results == null || results.isEmpty()) {
                        // Shadow all component words
                        for (String word : phrase.split("\\s+")) {
                            if (word.length() >= 3) shadowedWords.add(word.toLowerCase());
                        }
                        notFoundCandidates.add(phrase);
                        dump.append("Phrase '").append(phrase).append("' not found -> shadowing components: ")
                            .append(java.util.Arrays.toString(phrase.split("\\s+"))).append("\n");
                    }
                }
            }
            for (String phrase : caps) {
                if (phrase.contains(" ") && !quoted.contains(phrase)) { // Multi-word, not already checked
                    java.util.List<Item> results = active != null 
                        ? itemService.searchItemsByName(phrase, campaign, active)
                        : new java.util.ArrayList<Item>() {{ 
                            addAll(itemService.searchSystemItemsByName(phrase));
                            addAll(itemService.searchCampaignItemsByName(phrase, campaign));
                        }};
                    if (results == null || results.isEmpty()) {
                        for (String word : phrase.split("\\s+")) {
                            if (word.length() >= 3) shadowedWords.add(word.toLowerCase());
                        }
                        notFoundCandidates.add(phrase);
                        dump.append("Phrase '").append(phrase).append("' not found -> shadowing components: ")
                            .append(java.util.Arrays.toString(phrase.split("\\s+"))).append("\n");
                    }
                }
            }
            if (!shadowedWords.isEmpty()) {
                dump.append("Shadowed words (will skip): ").append(shadowedWords.toString()).append("\n\n");
            }
            
            // PART 2 & 3: Search with caps per candidate type and quality requirements
            // Caps: quoted=5, caps=3, tokens=1 (only high-quality)
            java.util.Map<String, ItemMatch> allMatches = new java.util.LinkedHashMap<>();
            java.util.Map<String, Integer> candidateResultCount = new java.util.LinkedHashMap<>();
            
            for (String q : candidates) {
                // Skip shadowed single words
                if (!q.contains(" ") && shadowedWords.contains(q.toLowerCase())) {
                    dump.append("Candidate '").append(q).append("' -> SKIPPED (shadowed)\n");
                    continue;
                }
                
                // Determine candidate type and result cap
                String candidateType;
                int maxResults;
                int minScoreRequired;
                if (quoted.contains(q)) {
                    candidateType = "quoted";
                    maxResults = 5;
                    minScoreRequired = 0; // Accept all matches for quoted
                } else if (caps.contains(q)) {
                    candidateType = "caps";
                    maxResults = 3;
                    minScoreRequired = 0; // Accept all matches for capitalized
                } else {
                    candidateType = "token";
                    maxResults = 1;
                    minScoreRequired = 500; // PART 2: Only exact/starts-with for single-word tokens
                }
                
                int keptCount = 0;
                java.util.List<String> tops = new java.util.ArrayList<>();
                try {
                    java.util.List<Item> results;
                    if (active != null) {
                        results = itemService.searchItemsByName(q, campaign, active);
                    } else {
                        results = new java.util.ArrayList<>();
                        results.addAll(itemService.searchSystemItemsByName(q));
                        results.addAll(itemService.searchCampaignItemsByName(q, campaign));
                    }
                    int resultCount = results == null ? 0 : results.size();
                    candidateResultCount.put(q, resultCount);
                    
                    // Sort results by score for this candidate before applying cap
                    java.util.List<Item> sortedResults = new java.util.ArrayList<>(results);
                    sortedResults.sort((a, b) -> Integer.compare(calcScore.apply(b, q), calcScore.apply(a, q)));
                    
                    for (Item it : sortedResults) {
                        if (keptCount >= maxResults) break;
                        
                        int score = calcScore.apply(it, q);
                        if (score < minScoreRequired) continue; // PART 2: Skip low-quality for tokens
                        
                        String sugg = safe(it.getItemIdSuggestion());
                        if (!sugg.isEmpty() && !allMatches.containsKey(sugg)) {
                            allMatches.put(sugg, new ItemMatch(it, q, score, candidateType));
                            tops.add(safe(it.getName()) + "|" + sugg + "|" + it.getId() + "|score=" + score);
                            keptCount++;
                        }
                    }
                    
                    // Track single-word quoted/caps with zero results (not already in notFoundCandidates)
                    if (resultCount == 0 && !q.contains(" ") && (quoted.contains(q) || caps.contains(q))) {
                        if (!notFoundCandidates.contains(q)) notFoundCandidates.add(q);
                    }
                } catch (Exception ex) {
                    dump.append("Search error for candidate '").append(q).append("': ")
                        .append(ex.getClass().getSimpleName()).append(" -> ")
                        .append(String.valueOf(ex.getMessage())).append("\n");
                }
                dump.append("Candidate '").append(q).append("' [").append(candidateType).append("] -> results=")
                    .append(candidateResultCount.getOrDefault(q, 0))
                    .append(", kept=").append(keptCount).append("/").append(maxResults)
                    .append(minScoreRequired > 0 ? " (minScore=" + minScoreRequired + ")" : "")
                    .append(" top=[").append(String.join(", ", tops)).append("]\n");
            }
            
            // Sort all matches by relevance score (descending) and take top 15
            java.util.List<ItemMatch> sortedMatches = new java.util.ArrayList<>(allMatches.values());
            sortedMatches.sort((a, b) -> Integer.compare(b.matchScore, a.matchScore));
            
            java.util.Map<String, Item> foundBySuggestion = new java.util.LinkedHashMap<>();
            int taken = 0;
            for (ItemMatch match : sortedMatches) {
                if (taken >= 15) break;
                String sugg = safe(match.item.getItemIdSuggestion());
                if (!sugg.isEmpty()) {
                    foundBySuggestion.put(sugg, match.item);
                    taken++;
                }
            }
            
            dump.append("\nTotal matches found: ").append(allMatches.size())
                .append(", after sorting and limiting to top 15: ").append(foundBySuggestion.size()).append("\n");
            dump.append("Found items details (sorted by relevance):\n");
            for (Item it : foundBySuggestion.values()) {
                dump.append("- name='").append(safe(it.getName())).append("', suggestion='").append(safe(it.getItemIdSuggestion())).append("', id=").append(it.getId()).append(", type=").append(safe(String.valueOf(it.getType()))).append("\n");
            }
            dump.append("\n");

            // Check if we have anything to append (found items OR not-found warnings)
            boolean hasFoundItems = !foundBySuggestion.isEmpty();
            boolean hasNotFound = !notFoundCandidates.isEmpty();
            if (!hasFoundItems && !hasNotFound) {
                dump.append("Reason: zero resolved suggestions and no not-found candidates. hints_appended=false\n");
                appLogService.logSanitizedResponse(sessionId, "db_hints", dump.toString());
                return editRequestText;
            }

            StringBuilder hints = new StringBuilder();
            if (hasFoundItems) {
                hints.append("\n\nDatabase items found:\n");
                for (Item it : foundBySuggestion.values()) {
                    hints.append("- ")
                        .append(safe(it.getName()))
                        .append(" | suggestion=")
                        .append(safe(it.getItemIdSuggestion()))
                        .append(" | id=")
                        .append(String.valueOf(it.getId()))
                        .append("\n");
                }
            }
            // Append "not found" warnings for likely entity names that had zero DB matches
            if (hasNotFound) {
                hints.append("\nNo matches found for:");
                for (String nf : notFoundCandidates) {
                    hints.append("\n- \"").append(nf).append("\" (use furtherEditRequest to create)");
                }
                hints.append("\n");
                dump.append("Not found candidates: ").append(notFoundCandidates.toString()).append("\n");
            }
            String editRequestWithHints = (editRequestText + hints.toString()).trim();
            dump.append("hints_appended=true\n");
            dump.append("Final editRequestWithHints length: ").append(editRequestWithHints.length()).append("\n");
            dump.append("Final editRequestWithHints preview: ").append(editRequestWithHints.substring(0, Math.min(200, editRequestWithHints.length()))).append("\n");
            appLogService.logSanitizedResponse(sessionId, "db_hints", dump.toString());
            return editRequestWithHints;
        } catch (Exception e) {
            dump.append("Unexpected error: ").append(e.getClass().getSimpleName()).append(". hints_appended=false\n");
            try { appLogService.logSanitizedResponse(sessionId, "db_hints", dump.toString()); } catch (Exception ignore) {}
            return editRequestText;
        }
    }

    private void materializeDbItemReferences(String sessionId, JsonNode editorNode) {
        if (editorNode == null || editorNode.isNull() || !editorNode.isObject()) return;
        try {
            var campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            if (campaignOpt.isEmpty()) return;
            Campaign campaign = campaignOpt.get();
            PlayerCard active = campaign.getActivePlayerCard();
            if (active == null) return;

            JsonNode delta = editorNode.get("playerCardDelta");
            if (delta == null || delta.isNull() || !delta.isObject()) return;
            ObjectNode deltaObj = (ObjectNode) delta;
            JsonNode lootUpsert = deltaObj.get("lootUpsert");
            if (lootUpsert == null || lootUpsert.isNull() || !lootUpsert.isArray()) return;
            ArrayNode lootArr = (ArrayNode) lootUpsert;

            ArrayNode next = objectMapper.createArrayNode();
            StringBuilder matLog = new StringBuilder();
            matLog.append("Materialization results:\n");
            for (JsonNode raw : lootArr) {
                if (raw == null || raw.isNull() || !raw.isObject()) {
                    matLog.append("- SKIP: null or not object\n");
                    next.add(raw); continue; }
                ObjectNode obj = (ObjectNode) raw;

                // Log original editor object
                try {
                    matLog.append("- EDITOR OBJECT: ").append(obj.toString()).append("\n");
                } catch (Exception e) {
                    matLog.append("- EDITOR OBJECT: [error serializing]\n");
                }

                JsonNode idNode = obj.get("item_db_id");
                JsonNode suggNode = obj.get("item_db_suggestion");
                boolean hasDbRef = (idNode != null && idNode.isNumber()) || (suggNode != null && suggNode.isTextual() && !suggNode.asText().isBlank());
                if (!hasDbRef) {
                    matLog.append("- SKIP: no DB reference found\n");
                    next.add(raw); continue; }

                Item source = null;
                try {
                    if (idNode != null && idNode.isNumber()) {
                        source = itemService.findItemById(idNode.asLong()).orElse(null);
                    }
                    if (source == null && suggNode != null && suggNode.isTextual()) {
                        String sugg = suggNode.asText().trim();
                        source = itemService.findItemByIdSuggestion(sugg, campaign, active).orElse(null);
                    }
                } catch (Exception ignore) {}

                if (source == null) {
                    try {
                        matLog.append("- FAIL resolve ")
                              .append(idNode != null && idNode.isNumber() ? ("id=" + idNode.asLong()) : "")
                              .append(suggNode != null && suggNode.isTextual() ? (" suggestion=" + suggNode.asText()) : "")
                              .append("\n");
                    } catch (Exception ignore) {}
                    next.add(raw); continue; }

                // Log found DB item
                matLog.append("- FOUND DB ITEM: ").append(safe(source.getName())).append(" | ")
                      .append(safe(source.getItemIdSuggestion())).append(" | id=").append(source.getId()).append("\n");

                ObjectNode base = buildItemObjectFromDb(source);
                // Log base object from DB
                try {
                    matLog.append("- BASE FROM DB: ").append(base.toString()).append("\n");
                } catch (Exception e) {
                    matLog.append("- BASE FROM DB: [error serializing]\n");
                }
                // Check if DB references were present (to determine if we should ignore editor's item_id_suggestion)
                boolean hadDbSuggestion = obj.has("item_db_suggestion") || obj.has("item_db_id");
                matLog.append("- HAD DB REF: ").append(hadDbSuggestion).append("\n");

                // Remove internal ref keys BEFORE merge to avoid conflicts
                obj.remove("item_db_id");
                obj.remove("item_db_suggestion");

                // If DB suggestion was present, ignore editor's item_id_suggestion override
                if (hadDbSuggestion && obj.has("item_id_suggestion")) {
                    matLog.append("- IGNORED editor's item_id_suggestion override (using DB item's instead)\n");
                    obj.remove("item_id_suggestion");
                }

                // Log overrides being applied
                try {
                    java.util.List<String> overrideKeys = new java.util.ArrayList<>();
                    obj.fieldNames().forEachRemaining(overrideKeys::add);
                    matLog.append("- APPLYING OVERRIDES: ").append(overrideKeys.toString()).append("\n");
                } catch (Exception ignore) {}

                // Deep-merge overrides (allow any field to replace/override)
                deepMerge(base, obj);

                // Preserve quantity if provided (after merge to allow override)
                if (obj.has("quantity") && obj.get("quantity").canConvertToInt()) {
                    base.put("quantity", obj.get("quantity").asInt());
                }

                // Log final result
                try {
                    matLog.append("- FINAL RESULT: ").append(base.toString()).append("\n");
                    matLog.append("- OK materialized suggestion=")
                          .append(safe(source.getItemIdSuggestion()))
                          .append(" id=")
                          .append(String.valueOf(source.getId()))
                          .append("\n");
                } catch (Exception ignore) {}
                next.add(base);
            }
            deltaObj.set("lootUpsert", next);
            try {
                appLogService.logSanitizedResponse(sessionId, "db_materialization", matLog.toString());
            } catch (Exception ignore) {}
        } catch (Exception e) {
            
        }
    }

    private void materializeDbSpellReferences(String sessionId, JsonNode editorNode) {
        if (editorNode == null || editorNode.isNull() || !editorNode.isObject()) return;
        try {
            var campaignOpt = campaignService.getCampaignBySessionId(sessionId);
            if (campaignOpt.isEmpty()) return;
            Campaign campaign = campaignOpt.get();
            PlayerCard active = campaign.getActivePlayerCard();
            if (active == null) return;

            JsonNode delta = editorNode.get("playerCardDelta");
            if (delta == null || delta.isNull() || !delta.isObject()) return;
            ObjectNode deltaObj = (ObjectNode) delta;
            JsonNode spellsUpsert = deltaObj.get("spellsUpsert");
            if (spellsUpsert == null || spellsUpsert.isNull() || !spellsUpsert.isArray()) return;
            ArrayNode spellsArr = (ArrayNode) spellsUpsert;

            ArrayNode next = objectMapper.createArrayNode();
            StringBuilder matLog = new StringBuilder();
            matLog.append("Spell materialization results:\n");
            for (JsonNode raw : spellsArr) {
                if (raw == null || raw.isNull() || !raw.isObject()) {
                    matLog.append("- SKIP: null or not object\n");
                    next.add(raw); continue; }
                ObjectNode obj = (ObjectNode) raw;

                // Log original editor object
                try {
                    matLog.append("- EDITOR OBJECT: ").append(obj.toString()).append("\n");
                } catch (Exception e) {
                    matLog.append("- EDITOR OBJECT: [error serializing]\n");
                }
                // Support both item_db_* and spell_db_* aliases
                JsonNode idNode = obj.get("item_db_id");
                if (idNode == null) idNode = obj.get("spell_db_id");
                JsonNode suggNode = obj.get("item_db_suggestion");
                if (suggNode == null) suggNode = obj.get("spell_db_suggestion");
                boolean hasDbRef = (idNode != null && idNode.isNumber()) || (suggNode != null && suggNode.isTextual() && !suggNode.asText().isBlank());
                if (!hasDbRef) {
                    matLog.append("- SKIP: no DB reference found\n");
                    next.add(raw); continue; }

                Item source = null;
                try {
                    if (idNode != null && idNode.isNumber()) {
                        source = itemService.findItemById(idNode.asLong()).orElse(null);
                    }
                    if (source == null && suggNode != null && suggNode.isTextual()) {
                        String sugg = suggNode.asText().trim();
                        source = itemService.findItemByIdSuggestion(sugg, campaign, active).orElse(null);
                    }
                } catch (Exception ignore) {}

                if (source == null) {
                    try {
                        matLog.append("- FAIL resolve ")
                              .append(idNode != null && idNode.isNumber() ? ("id=" + idNode.asLong()) : "")
                              .append(suggNode != null && suggNode.isTextual() ? (" suggestion=" + suggNode.asText()) : "")
                              .append("\n");
                    } catch (Exception ignore) {}
                    next.add(raw); continue; }

                // Only accept SPELL/ABILITY types
                String srcType = String.valueOf(source.getType());
                if (!("SPELL".equalsIgnoreCase(srcType) || "ABILITY".equalsIgnoreCase(srcType))) {
                    matLog.append("- SKIP: not SPELL or ABILITY type\n");
                    next.add(raw); continue;
                }

                // Log found DB item
                matLog.append("- FOUND DB ITEM: ").append(safe(source.getName())).append(" | ")
                      .append(safe(source.getItemIdSuggestion())).append(" | id=").append(source.getId())
                      .append(" | type=").append(srcType).append("\n");

                ObjectNode base = buildSpellObjectFromDb(source);

                // Log base object from DB
                try {
                    matLog.append("- BASE FROM DB: ").append(base.toString()).append("\n");
                } catch (Exception e) {
                    matLog.append("- BASE FROM DB: [error serializing]\n");
                }

                // Check if DB references were present (to determine if we should ignore editor's id_suggestion)
                boolean hadDbSuggestion = obj.has("item_db_suggestion") || obj.has("item_db_id") ||
                                        obj.has("spell_db_suggestion") || obj.has("spell_db_id");
                matLog.append("- HAD DB REF: ").append(hadDbSuggestion).append("\n");

                // Remove internal ref keys before merge
                obj.remove("item_db_id");
                obj.remove("item_db_suggestion");
                obj.remove("spell_db_id");
                obj.remove("spell_db_suggestion");

                // If DB suggestion was present, ignore editor's id_suggestion override
                if (hadDbSuggestion && obj.has("id_suggestion")) {
                    matLog.append("- IGNORED editor's id_suggestion override (using DB item's instead)\n");
                    obj.remove("id_suggestion");
                }

                // Log overrides being applied
                try {
                    java.util.List<String> overrideKeys = new java.util.ArrayList<>();
                    obj.fieldNames().forEachRemaining(overrideKeys::add);
                    matLog.append("- APPLYING OVERRIDES: ").append(overrideKeys.toString()).append("\n");
                } catch (Exception ignore) {}

                // Deep-merge overrides (allow any field to replace/override)
                deepMerge(base, obj);

                // Log final result
                try {
                    matLog.append("- FINAL RESULT: ").append(base.toString()).append("\n");
                    matLog.append("- OK materialized spell suggestion=")
                          .append(safe(source.getItemIdSuggestion()))
                          .append(" id=")
                          .append(String.valueOf(source.getId()))
                          .append("\n");
                } catch (Exception ignore) {}
                next.add(base);
            }
            deltaObj.set("spellsUpsert", next);
            try {
                appLogService.logSanitizedResponse(sessionId, "db_materialization", matLog.toString());
            } catch (Exception ignore) {}
        } catch (Exception e) {
            
        }
    }

    private ObjectNode buildSpellObjectFromDb(Item item) {
        ObjectNode out = objectMapper.createObjectNode();
        // Spells/abilities use id_suggestion (not item_id_suggestion)
        out.put("id_suggestion", safe(item.getItemIdSuggestion()));
        out.put("name", safe(item.getName()));
        out.put("type", safe(item.getType()));
        if (item.getDescription() != null) out.put("description", item.getDescription());
        if (item.getTemplate() != null) out.put("template", item.getTemplate());
        try {
            if (item.getProperties() != null) {
                JsonNode props = objectMapper.valueToTree(item.getProperties());
                if (props != null && props.isObject()) {
                    // Lift common spell fields when present
                    JsonNode level = props.get("level");
                    if (level != null && level.isInt()) out.put("level", level.asInt());
                    JsonNode isPassive = props.get("isPassive");
                    if (isPassive != null && isPassive.isBoolean()) out.put("isPassive", isPassive.asBoolean());
                    JsonNode castType = props.get("castType");
                    if (castType != null && castType.isTextual()) out.put("castType", castType.asText());
                    JsonNode effects = props.get("effects");
                    if (effects != null && effects.isArray()) out.set("effects", effects);
                    out.set("properties", props);
                }
            }
        } catch (Exception ignore) {}
        return out;
    }

    private ObjectNode buildItemObjectFromDb(Item item) {
        ObjectNode out = objectMapper.createObjectNode();
        out.put("item_id_suggestion", safe(item.getItemIdSuggestion()));
        out.put("name", safe(item.getName()));
        out.put("type", safe(item.getType()));
        if (item.getDescription() != null) out.put("description", item.getDescription());
        if (item.getTemplate() != null) out.put("template", item.getTemplate());
        // default quantity 1 if not overridden
        out.put("quantity", 1);
        try {
            if (item.getProperties() != null) {
                JsonNode props = objectMapper.valueToTree(item.getProperties());
                if (props != null && props.isObject()) {
                    out.set("properties", props);
                }
            }
        } catch (Exception ignore) {}
        return out;
    }

    private void deepMerge(ObjectNode base, ObjectNode override) {
        if (base == null || override == null) return;
        java.util.Iterator<String> it = override.fieldNames();
        while (it.hasNext()) {
            String field = it.next();
            JsonNode ov = override.get(field);
            if (ov == null || ov.isNull()) {
                base.set(field, ov);
                continue;
            }
            JsonNode bv = base.get(field);
            if (bv != null && bv.isObject() && ov.isObject()) {
                deepMerge((ObjectNode) bv, (ObjectNode) ov);
            } else {
                base.set(field, ov);
            }
        }
    }

    private static String safe(String s) { return s == null ? "" : s; }

    private static int safeLength(String value) {
        return value == null ? 0 : value.length();
    }
    
    // NOTE: Chat message persistence is disabled for now
    // The frontend manages chat history in sessionStorage
    // Messages sent to backend include full player card JSON as context (mega-prompts)
    // These are NOT user-displayable messages and should NOT be persisted
    // TODO: Implement proper chat message persistence that separates:
    //   1. Display messages (user's actual chat text)
    //   2. AI context messages (includes player card JSON, history, etc.)

    public Optional<ChatJobService.JobSnapshot> getJobSnapshot(String sessionId) {
        return chatJobService.getSnapshot(sessionId);
    }

    public boolean cancelChatJob(String sessionId, String jobId) {
        return chatJobService.cancel(sessionId, jobId);
    }
}