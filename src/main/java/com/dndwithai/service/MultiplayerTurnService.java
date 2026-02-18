package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.ChatMessageEntity;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.multiplayer.MultiplayerNarrativeResponse;
import com.dndwithai.model.multiplayer.MultiplayerNarrativeResponse.PlayerEditRequest;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.model.multiplayer.ParticipantStatus;
import com.dndwithai.repository.ChatMessageRepository;
import com.dndwithai.repository.MultiplayerParticipantRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.dndwithai.repository.PlayerCardRepository;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Service for processing multiplayer turns.
 * Orchestrates the turn flow when all players are ready:
 * 1. Collect all player cards and queued messages
 * 2. Call the multiplayer narrative AI
 * 3. Parse editRequests for each player
 * 4. Run editor chains in parallel for each player
 * 5. Broadcast results
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MultiplayerTurnService {

    private final MultiplayerService multiplayerService;
    private final MultiplayerBroadcastService broadcastService;
    private final MultiplayerParticipantRepository participantRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final AIService aiService;
    private final LightPlayerCardService lightPlayerCardService;
    private final ObjectMapper objectMapper;
    private final CharacterLibraryService characterLibraryService;

    // Executor for parallel editor chains
    private final ExecutorService editorExecutor = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "mp-editor-worker");
        t.setDaemon(true);
        return t;
    });

    /**
     * Process a turn for a multiplayer game.
     * Called when all players are ready and the host triggers the turn.
     *
     * @param campaign The game
     * @param hostParticipant The host participant (must be the one triggering)
     */
    @Transactional
    public void processTurn(Campaign campaign, MultiplayerParticipant hostParticipant) {
        Long gameId = campaign.getId();
        log.info("[Turn] Processing turn for game {}", gameId);

        // Verify this is the host
        if (!Boolean.TRUE.equals(hostParticipant.getIsHost())) {
            log.warn("[Turn] Non-host attempted to process turn for game {}", gameId);
            throw new IllegalStateException("Only the host can process turns");
        }

        // Verify all players are ready
        if (!participantRepository.areAllConnectedPlayersReady(gameId)) {
            log.warn("[Turn] Not all players ready for game {}", gameId);
            throw new IllegalStateException("Not all players are ready");
        }

        // 1. Broadcast that turn processing has started
        broadcastService.broadcastTurnProcessing(gameId);

        // 2. Collect all connected participants
        List<MultiplayerParticipant> participants = participantRepository.findByCampaignIdAndStatus(gameId, ParticipantStatus.CONNECTED);
        log.info("[Turn] Found {} connected participants in game {}", participants.size(), gameId);

        // 3. Collect all queued messages
        List<MultiplayerService.QueuedMessage> allMessages = multiplayerService.getAllQueuedMessages(gameId);
        log.info("[Turn] Collected {} messages from players in game {}", allMessages.size(), gameId);

        // 4. Build player info for narrative agent
        List<AIService.MultiplayerPlayerInfo> playerInfos = new ArrayList<>();
        Map<Long, MultiplayerParticipant> participantMap = new HashMap<>(); // participantId -> participant
        
        for (MultiplayerParticipant p : participants) {
            participantMap.put(p.getId(), p);
            
            String characterName = "Unknown";
            String lightPlayerCardJson = "{}";
            
            PlayerCard pc = p.getPlayerCard();
            if (pc != null) {
                characterName = pc.getName() != null ? pc.getName() : "Unknown";
                try {
                    // Serialize player card and create light version
                    String fullJson = serializePlayerCard(pc);
                    JsonNode lightNode = lightPlayerCardService.buildLightNode(fullJson);
                    lightPlayerCardJson = lightPlayerCardService.toMinified(lightNode);
                } catch (Exception e) {
                    log.warn("[Turn] Failed to serialize player card for participant {}: {}", p.getId(), e.getMessage());
                }
            }
            
            playerInfos.add(new AIService.MultiplayerPlayerInfo(
                    p.getId(),
                    characterName,
                    lightPlayerCardJson
            ));
        }

        // 5. Build turn messages for narrative agent
        List<AIService.MultiplayerMessage> turnMessages = allMessages.stream()
                .map(m -> new AIService.MultiplayerMessage(
                        m.characterName() != null ? m.characterName() : m.playerName(),
                        m.text(),
                        m.diceRoll() != null 
                                ? "rolled " + m.diceRoll().type() + ": " + m.diceRoll().result()
                                : null
                ))
                .collect(Collectors.toList());

        // 6. Get recent chat history for context
        List<ChatMessage> recentHistory = getRecentChatHistory(campaign, 6);

        // 7. Get host's preferences and story notes
        String preferences = campaign.getPreferences();
        String synopsis = campaign.getSynopsis();
        String storyNotes = campaign.getStoryNotes();

        // 8. Call the multiplayer narrative AI
        String hostSessionId = campaign.getSessionId(); // Use host's session for caching
        log.info("[Turn] Calling multiplayer narrative AI for game {} with {} players", gameId, playerInfos.size());
        
        String narrativeJson = aiService.callMultiplayerNarrativeAI(
                hostSessionId,
                playerInfos,
                turnMessages,
                preferences,
                synopsis,
                storyNotes,
                recentHistory
        );

        // 9. Parse narrative response
        MultiplayerNarrativeResponse response = parseNarrativeResponse(narrativeJson);
        String narrativeMessage = response.message();
        List<PlayerEditRequest> editRequests = response.editRequests();
        
        log.info("[Turn] Narrative response: message length={}, editRequests={}", 
                narrativeMessage != null ? narrativeMessage.length() : 0, 
                editRequests != null ? editRequests.size() : 0);

        // 10. Broadcast turn completion with narrative message
        // Note: editRequests are processed separately, the narrative message goes to all
        broadcastService.broadcastTurnComplete(gameId, narrativeMessage, allMessages);

        // 11. Process edit requests for each player in parallel
        if (editRequests != null && !editRequests.isEmpty()) {
            processEditRequestsInParallel(gameId, editRequests, participantMap, campaign);
        } else {
            log.info("[Turn] No edit requests to process for game {}", gameId);
            broadcastService.broadcastAllEditorChainsComplete(gameId);
        }

        // 12. Reset ready status for all players
        multiplayerService.resetAllReady(gameId);

        // 13. Clear all queued messages
        multiplayerService.clearAllQueuedMessages(gameId);

        log.info("[Turn] Turn completed for game {}: {} messages from {} players", 
                gameId, allMessages.size(), participants.size());
    }

    /**
     * Check if a turn can be processed (all ready, and caller is host).
     */
    public boolean canProcessTurn(Campaign campaign, MultiplayerParticipant participant) {
        if (!Boolean.TRUE.equals(participant.getIsHost())) {
            return false;
        }
        return participantRepository.areAllConnectedPlayersReady(campaign.getId());
    }

    /**
     * Parse the narrative agent's JSON response.
     */
    private MultiplayerNarrativeResponse parseNarrativeResponse(String json) {
        try {
            // Attempt to fix common JSON issues
            String fixed = attemptJsonFix(json);
            JsonNode root = objectMapper.readTree(fixed);
            
            String message = root.path("message").asText("The DM ponders the situation...");
            
            List<PlayerEditRequest> editRequests = new ArrayList<>();
            JsonNode reqsNode = root.path("editRequests");
            if (reqsNode.isArray()) {
                for (JsonNode reqNode : reqsNode) {
                    String playerId = reqNode.path("playerId").asText(null);
                    String editRequest = reqNode.path("editRequest").asText("");
                    if (playerId != null) {
                        editRequests.add(new PlayerEditRequest(playerId, editRequest));
                    }
                }
            }
            
            return new MultiplayerNarrativeResponse(message, editRequests);
        } catch (Exception e) {
            log.error("[Turn] Failed to parse narrative response: {}", e.getMessage());
            return MultiplayerNarrativeResponse.empty("An error occurred processing the DM's response.");
        }
    }

    /**
     * Attempt to fix common JSON issues (backticks, newlines in strings).
     */
    private String attemptJsonFix(String json) {
        if (json == null) return "{}";
        // Remove markdown code fences if present
        String s = json.strip();
        if (s.startsWith("```json")) {
            s = s.substring(7);
        } else if (s.startsWith("```")) {
            s = s.substring(3);
        }
        if (s.endsWith("```")) {
            s = s.substring(0, s.length() - 3);
        }
        return s.strip();
    }

    /**
     * Process edit requests for each player in parallel.
     */
    private void processEditRequestsInParallel(
            Long gameId,
            List<PlayerEditRequest> editRequests,
            Map<Long, MultiplayerParticipant> participantMap,
            Campaign campaign
    ) {
        // Filter to only requests with actual content
        List<PlayerEditRequest> validRequests = editRequests.stream()
                .filter(PlayerEditRequest::hasEditContent)
                .filter(req -> {
                    Long participantId = req.getParticipantId();
                    if (participantId == null) {
                        log.warn("[Turn] Edit request has invalid playerId: {}", req.playerId());
                        return false;
                    }
                    if (!participantMap.containsKey(participantId)) {
                        log.warn("[Turn] Edit request for unknown participant: {}", participantId);
                        return false;
                    }
                    return true;
                })
                .collect(Collectors.toList());

        if (validRequests.isEmpty()) {
            log.info("[Turn] No valid edit requests after filtering for game {}", gameId);
            broadcastService.broadcastAllEditorChainsComplete(gameId);
            return;
        }

        log.info("[Turn] Processing {} editor chains in parallel for game {}", validRequests.size(), gameId);

        // Track completion
        AtomicInteger completedCount = new AtomicInteger(0);
        int totalCount = validRequests.size();
        CountDownLatch latch = new CountDownLatch(totalCount);

        for (PlayerEditRequest req : validRequests) {
            Long participantId = req.getParticipantId();
            MultiplayerParticipant participant = participantMap.get(participantId);
            
            editorExecutor.submit(() -> {
                try {
                    processPlayerEditorChain(gameId, participant, req.editRequest(), campaign);
                    log.info("[Turn] Editor chain completed for participant {} in game {}", participantId, gameId);
                } catch (Exception e) {
                    log.error("[Turn] Editor chain failed for participant {} in game {}: {}", 
                            participantId, gameId, e.getMessage());
                    // Send failure to player
                    String jobId = UUID.randomUUID().toString();
                    broadcastService.sendStageFailedToPlayer(
                            gameId, 
                            participant.getUser().getId(), 
                            jobId, 
                            "editor", 
                            e.getMessage(), 
                            false
                    );
                } finally {
                    int completed = completedCount.incrementAndGet();
                    latch.countDown();
                    
                    if (completed == totalCount) {
                        log.info("[Turn] All {} editor chains completed for game {}", totalCount, gameId);
                        broadcastService.broadcastAllEditorChainsComplete(gameId);
                    }
                }
            });
        }

        // Don't block - the chains run asynchronously
        // The broadcastAllEditorChainsComplete is called when all complete
    }

    /**
     * Process the editor chain for a single player.
     */
    private void processPlayerEditorChain(
            Long gameId,
            MultiplayerParticipant participant,
            String editRequest,
            Campaign campaign
    ) {
        Long userId = participant.getUser().getId();
        String jobId = UUID.randomUUID().toString();
        
        log.info("[Turn] Starting editor chain for participant {} (user {}) in game {}", 
                participant.getId(), userId, gameId);

        // Get player's current player card
        PlayerCard playerCard = participant.getPlayerCard();
        if (playerCard == null) {
            throw new IllegalStateException("Participant has no player card");
        }

        // Serialize player card for editor
        String playerCardJson;
        try {
            playerCardJson = serializePlayerCard(playerCard);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize player card: " + e.getMessage(), e);
        }

        // Build light version for editor context
        String lightPlayerCardJson;
        try {
            JsonNode lightNode = lightPlayerCardService.buildLightNode(playerCardJson);
            lightPlayerCardJson = lightPlayerCardService.toMinified(lightNode);
        } catch (Exception e) {
            lightPlayerCardJson = playerCardJson; // Fallback to full
        }

        // Build short context (no summary for multiplayer turn - messages were just processed)
        String shortContext = "Multiplayer turn for " + (playerCard.getName() != null ? playerCard.getName() : "character");

        // Call the editor AI
        log.info("[Turn] Calling editor AI for participant {}", participant.getId());
        String editorJson = aiService.callCharacterEditorAI(
                campaign.getSessionId(), // Use host's session for caching
                lightPlayerCardJson,
                editRequest,
                shortContext
        );

        // Parse and validate editor response
        String editorFixed = attemptJsonFix(editorJson);
        JsonNode editorResult;
        try {
            editorResult = objectMapper.readTree(editorFixed);
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse editor response: " + e.getMessage(), e);
        }

        // Build result for frontend
        String resultJson;
        try {
            var resultNode = objectMapper.createObjectNode();
            resultNode.put("message", ""); // Narrative message was already sent
            resultNode.put("narrativeMessage", "");
            resultNode.put("jobId", jobId);
            
            if (editorResult.has("playerCard")) {
                resultNode.set("playerCard", editorResult.get("playerCard"));
            } else {
                resultNode.putNull("playerCard");
            }
            
            if (editorResult.has("playerCardDelta")) {
                resultNode.set("playerCardDelta", editorResult.get("playerCardDelta"));
            } else {
                resultNode.putNull("playerCardDelta");
            }
            
            resultJson = objectMapper.writeValueAsString(resultNode);
        } catch (Exception e) {
            throw new RuntimeException("Failed to build result JSON: " + e.getMessage(), e);
        }

        // Send editor result to this player
        broadcastService.sendEditorResultToPlayer(gameId, userId, jobId, resultJson);
        
        log.info("[Turn] Editor result sent to participant {} (user {})", participant.getId(), userId);

        // Persist editor changes to the database
        if (editorResult.has("playerCard") && !editorResult.get("playerCard").isNull()) {
            try {
                String updatedCardJson = objectMapper.writeValueAsString(editorResult.get("playerCard"));
                characterLibraryService.updateMultiplayerCharacterFromJson(playerCard, updatedCardJson);
                log.info("[Turn] Persisted editor changes for participant {} (pcId={})", participant.getId(), playerCard.getId());
            } catch (Exception e) {
                log.warn("[Turn] Failed to persist editor changes for participant {}: {}", participant.getId(), e.getMessage());
            }
        }
    }

    /**
     * Get recent chat history for context.
     */
    private List<ChatMessage> getRecentChatHistory(Campaign campaign, int maxMessages) {
        try {
            List<ChatMessageEntity> entities = chatMessageRepository.findTop100ByCampaignOrderByMessageIndexDesc(campaign);
            if (entities == null || entities.isEmpty()) {
                return Collections.emptyList();
            }
            
            // Take only last N and convert to ChatMessage
            List<ChatMessageEntity> recent = entities.size() > maxMessages 
                    ? entities.subList(0, maxMessages) 
                    : entities;
            
            // Reverse to get chronological order
            List<ChatMessage> result = new ArrayList<>();
            for (int i = recent.size() - 1; i >= 0; i--) {
                ChatMessageEntity e = recent.get(i);
                result.add(new ChatMessage(e.getRole(), e.getContent()));
            }
            return result;
        } catch (Exception e) {
            log.warn("[Turn] Failed to get chat history: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Serialize a player card to JSON.
     */
    private String serializePlayerCard(PlayerCard card) throws JsonProcessingException {
        if (card == null) {
            return "{}";
        }
        // Initialize lazy collections to avoid serialization issues
        try { if (card.getLoot() != null) card.getLoot().size(); } catch (Exception ignore) {}
        try { if (card.getSpells() != null) card.getSpells().size(); } catch (Exception ignore) {}
        try { if (card.getCustomItems() != null) card.getCustomItems().size(); } catch (Exception ignore) {}
        
        return objectMapper.writeValueAsString(card);
    }
}
