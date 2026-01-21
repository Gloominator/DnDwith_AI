package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.model.multiplayer.ParticipantStatus;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.MultiplayerParticipantRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Service for managing multiplayer game sessions.
 * Handles opening/closing games, joining/leaving, and participant management.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MultiplayerService {

    private final CampaignRepository campaignRepository;
    private final MultiplayerParticipantRepository participantRepository;
    private final PlayerCardRepository playerCardRepository;
    private final ObjectMapper objectMapper;

    // ==================== QUEUED MESSAGE DTOs ====================

    /**
     * A single queued message from a player for the current turn.
     */
    public record QueuedMessage(
            String id,
            Long odPlayerId,      // participant ID
            Long userId,
            String playerName,
            String characterName,
            String text,
            DiceRoll diceRoll,    // optional
            LocalDateTime timestamp
    ) {}

    /**
     * A dice roll attached to a message.
     */
    public record DiceRoll(
            String type,          // e.g., "d20", "2d6+3"
            int result,
            String description    // optional, e.g., "Attack roll"
    ) {}

    /**
     * Open a campaign for multiplayer play.
     *
     * @param campaign The campaign to open
     * @param multiplayerName Display name for game browser
     * @param password Optional password (null for public game)
     * @return Updated campaign
     */
    @Transactional
    public Campaign openForMultiplayer(Campaign campaign, String multiplayerName, String password) {
        log.info("[Multiplayer] Opening campaign {} for multiplayer, name: {}", campaign.getId(), multiplayerName);

        campaign.setIsMultiplayer(true);
        campaign.setMultiplayerName(multiplayerName != null ? multiplayerName : campaign.getName());
        campaign.setMultiplayerPasswordHash(password != null ? hashPassword(password) : null);
        
        if (campaign.getMaxPlayers() == null) {
            campaign.setMaxPlayers(3);
        }

        // Create host participant entry if not exists
        Optional<MultiplayerParticipant> existingHost = participantRepository.findByCampaignIdAndIsHostTrue(campaign.getId());
        if (existingHost.isEmpty()) {
            MultiplayerParticipant host = new MultiplayerParticipant();
            host.setCampaign(campaign);
            host.setUser(campaign.getUser());
            host.setIsHost(true);
            host.setStatus(ParticipantStatus.CONNECTED);
            host.setDisplayName(campaign.getUser().getUsername());
            // Host uses their active player card in the campaign
            host.setPlayerCard(campaign.getActivePlayerCard());
            participantRepository.save(host);
            log.info("[Multiplayer] Created host participant for user {}", campaign.getUser().getUsername());
        }

        return campaignRepository.save(campaign);
    }

    /**
     * Close a campaign for multiplayer (kick all guests).
     *
     * @param campaign The campaign to close
     * @return Updated campaign
     */
    @Transactional
    public Campaign closeMultiplayer(Campaign campaign) {
        log.info("[Multiplayer] Closing multiplayer for campaign {}", campaign.getId());

        // Mark all non-host participants as LEFT
        List<MultiplayerParticipant> participants = participantRepository.findByCampaignId(campaign.getId());
        for (MultiplayerParticipant p : participants) {
            if (!Boolean.TRUE.equals(p.getIsHost())) {
                p.markLeft();
                participantRepository.save(p);
            }
        }

        campaign.setIsMultiplayer(false);
        return campaignRepository.save(campaign);
    }

    /**
     * List all joinable multiplayer games.
     *
     * @return List of open games with available slots
     */
    public List<Campaign> listJoinableGames() {
        return campaignRepository.findJoinableMultiplayerGames();
    }

    /**
     * Search multiplayer games by name.
     *
     * @param search Search term
     * @return Matching games
     */
    public List<Campaign> searchGames(String search) {
        if (search == null || search.isBlank()) {
            return listJoinableGames();
        }
        return campaignRepository.searchMultiplayerGamesByName(search.trim());
    }

    /**
     * Get game details for join screen.
     *
     * @param gameId Campaign ID
     * @return Campaign if found and open for multiplayer
     */
    public Optional<Campaign> getGameDetails(Long gameId) {
        return campaignRepository.findMultiplayerGameById(gameId);
    }

    /**
     * Check if password is correct for a game.
     *
     * @param campaign The game
     * @param password Password to check
     * @return true if password matches or game has no password
     */
    public boolean checkPassword(Campaign campaign, String password) {
        String hash = campaign.getMultiplayerPasswordHash();
        if (hash == null || hash.isEmpty()) {
            return true; // No password required
        }
        if (password == null) {
            return false;
        }
        return hash.equals(hashPassword(password));
    }

    /**
     * Join a multiplayer game.
     *
     * @param campaign The game to join
     * @param user The user joining
     * @param playerCard The character they're bringing
     * @param password Game password (if required)
     * @return The participant record
     * @throws IllegalArgumentException if password is wrong or game is full
     * @throws IllegalStateException if user is already in another game
     */
    @Transactional
    public MultiplayerParticipant joinGame(Campaign campaign, User user, PlayerCard playerCard, String password) {
        log.info("[Multiplayer] User {} attempting to join game {} with character {}", 
                user.getUsername(), campaign.getId(), playerCard != null ? playerCard.getName() : "null");

        // Check if game is open for multiplayer
        if (!Boolean.TRUE.equals(campaign.getIsMultiplayer())) {
            throw new IllegalArgumentException("Game is not open for multiplayer");
        }

        // Check password
        if (!checkPassword(campaign, password)) {
            throw new IllegalArgumentException("Invalid password");
        }

        // Check if user is already in another game
        if (participantRepository.isUserInAnyGame(user.getId())) {
            // Check if they're already in THIS game
            Optional<MultiplayerParticipant> existing = participantRepository.findByCampaignIdAndUserId(campaign.getId(), user.getId());
            if (existing.isPresent()) {
                MultiplayerParticipant p = existing.get();
                if (p.getStatus() == ParticipantStatus.LEFT) {
                    // Rejoin
                    p.markConnected();
                    p.setPlayerCard(playerCard);
                    return participantRepository.save(p);
                }
                // Already in this game
                return p;
            }
            throw new IllegalStateException("User is already in another game");
        }

        // Check if game is full
        long currentCount = participantRepository.countActiveParticipants(campaign.getId());
        if (currentCount >= campaign.getMaxPlayers()) {
            throw new IllegalArgumentException("Game is full");
        }

        // Create participant
        MultiplayerParticipant participant = new MultiplayerParticipant();
        participant.setCampaign(campaign);
        participant.setUser(user);
        participant.setPlayerCard(playerCard);
        participant.setIsHost(false);
        participant.setStatus(ParticipantStatus.CONNECTED);
        participant.setDisplayName(user.getUsername());

        MultiplayerParticipant saved = participantRepository.save(participant);
        log.info("[Multiplayer] User {} joined game {} as participant {}", user.getUsername(), campaign.getId(), saved.getId());

        return saved;
    }

    /**
     * Leave a multiplayer game.
     *
     * @param campaign The game
     * @param user The user leaving
     */
    @Transactional
    public void leaveGame(Campaign campaign, User user) {
        log.info("[Multiplayer] User {} leaving game {}", user.getUsername(), campaign.getId());

        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaign.getId(), user.getId());
        if (participantOpt.isEmpty()) {
            log.warn("[Multiplayer] User {} not in game {}", user.getUsername(), campaign.getId());
            return;
        }

        MultiplayerParticipant participant = participantOpt.get();
        
        // Hosts can't leave, they close the game instead
        if (Boolean.TRUE.equals(participant.getIsHost())) {
            throw new IllegalStateException("Host cannot leave. Use close game instead.");
        }

        participant.markLeft();
        participantRepository.save(participant);

        // Update character's last played info
        PlayerCard playerCard = participant.getPlayerCard();
        if (playerCard != null) {
            playerCard.setLastPlayedGameId(campaign.getId());
            playerCard.setLastPlayedAt(LocalDateTime.now());
            playerCardRepository.save(playerCard);
        }
    }

    /**
     * Kick a player from a game (host only).
     *
     * @param campaign The game
     * @param hostUser The host performing the kick
     * @param targetUserId User ID to kick
     */
    @Transactional
    public void kickPlayer(Campaign campaign, User hostUser, Long targetUserId) {
        log.info("[Multiplayer] Host {} kicking user {} from game {}", hostUser.getUsername(), targetUserId, campaign.getId());

        // Verify caller is host
        Optional<MultiplayerParticipant> hostOpt = participantRepository.findByCampaignIdAndUserId(campaign.getId(), hostUser.getId());
        if (hostOpt.isEmpty() || !Boolean.TRUE.equals(hostOpt.get().getIsHost())) {
            throw new IllegalStateException("Only host can kick players");
        }

        // Find and kick target
        Optional<MultiplayerParticipant> targetOpt = participantRepository.findByCampaignIdAndUserId(campaign.getId(), targetUserId);
        if (targetOpt.isEmpty()) {
            throw new IllegalArgumentException("Player not in game");
        }

        MultiplayerParticipant target = targetOpt.get();
        if (Boolean.TRUE.equals(target.getIsHost())) {
            throw new IllegalArgumentException("Cannot kick the host");
        }

        target.markLeft();
        participantRepository.save(target);
    }

    /**
     * Get all participants in a game.
     *
     * @param campaignId Game ID
     * @return List of participants
     */
    public List<MultiplayerParticipant> getParticipants(Long campaignId) {
        return participantRepository.findByCampaignId(campaignId);
    }

    /**
     * Get connected participants in a game.
     *
     * @param campaignId Game ID
     * @return List of connected participants
     */
    public List<MultiplayerParticipant> getConnectedParticipants(Long campaignId) {
        return participantRepository.findByCampaignIdAndStatus(campaignId, ParticipantStatus.CONNECTED);
    }

    /**
     * Set ready status for a player.
     *
     * @param campaign The game
     * @param user The user
     * @param ready Ready status
     * @return true if all players are now ready
     */
    @Transactional
    public boolean setReady(Campaign campaign, User user, boolean ready) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaign.getId(), user.getId());
        if (participantOpt.isEmpty()) {
            throw new IllegalStateException("User not in game");
        }

        MultiplayerParticipant participant = participantOpt.get();
        participant.setIsReady(ready);
        participant.touch();
        participantRepository.save(participant);

        return participantRepository.areAllConnectedPlayersReady(campaign.getId());
    }

    /**
     * Reset ready status for all players after a turn.
     *
     * @param campaignId Game ID
     */
    @Transactional
    public void resetAllReady(Long campaignId) {
        List<MultiplayerParticipant> participants = participantRepository.findByCampaignId(campaignId);
        for (MultiplayerParticipant p : participants) {
            p.setIsReady(false);
        }
        participantRepository.saveAll(participants);
    }

    /**
     * Update participant connection status.
     *
     * @param campaignId Game ID
     * @param userId User ID
     * @param connected Connection status
     */
    @Transactional
    public void updateConnectionStatus(Long campaignId, Long userId, boolean connected) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaignId, userId);
        if (participantOpt.isEmpty()) {
            return;
        }

        MultiplayerParticipant participant = participantOpt.get();
        if (connected) {
            participant.markConnected();
        } else {
            participant.markDisconnected();
        }
        participantRepository.save(participant);
    }

    /**
     * Handle player disconnect (WebSocket closed).
     * Updates status to DISCONNECTED, clears ready status, and saves character.
     *
     * @param campaignId Game ID
     * @param userId User ID
     * @return The participant info (for broadcasting), or null if not found
     */
    @Transactional
    public MultiplayerParticipant handlePlayerDisconnect(Long campaignId, Long userId) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaignId, userId);
        if (participantOpt.isEmpty()) {
            log.warn("[Multiplayer] Cannot handle disconnect: user {} not in game {}", userId, campaignId);
            return null;
        }

        MultiplayerParticipant participant = participantOpt.get();
        
        // Skip if already disconnected or left
        if (participant.getStatus() != ParticipantStatus.CONNECTED) {
            log.debug("[Multiplayer] User {} already {} in game {}", userId, participant.getStatus(), campaignId);
            return participant;
        }

        // Mark as disconnected
        participant.markDisconnected();
        
        // Clear ready status (if they were ready, they're no longer ready)
        if (Boolean.TRUE.equals(participant.getIsReady())) {
            log.info("[Multiplayer] Clearing ready status for disconnected user {} in game {}", userId, campaignId);
            participant.setIsReady(false);
        }

        participantRepository.save(participant);

        // Save character to "My Characters" on disconnect
        PlayerCard playerCard = participant.getPlayerCard();
        if (playerCard != null) {
            playerCard.setLastPlayedGameId(campaignId);
            playerCard.setLastPlayedAt(LocalDateTime.now());
            playerCardRepository.save(playerCard);
            log.info("[Multiplayer] Saved character {} on disconnect for user {}", playerCard.getName(), userId);
        }

        log.info("[Multiplayer] User {} disconnected from game {} (was host: {})", 
                userId, campaignId, participant.getIsHost());
        return participant;
    }

    /**
     * Handle player reconnect (WebSocket re-established).
     * Updates status back to CONNECTED.
     *
     * @param campaignId Game ID
     * @param userId User ID
     * @return The participant info (for broadcasting), or null if not found
     */
    @Transactional
    public MultiplayerParticipant handlePlayerReconnect(Long campaignId, Long userId) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaignId, userId);
        if (participantOpt.isEmpty()) {
            log.warn("[Multiplayer] Cannot handle reconnect: user {} not in game {}", userId, campaignId);
            return null;
        }

        MultiplayerParticipant participant = participantOpt.get();
        
        // Skip if already connected
        if (participant.getStatus() == ParticipantStatus.CONNECTED) {
            log.debug("[Multiplayer] User {} already connected in game {}", userId, campaignId);
            return participant;
        }

        // Skip if they left (explicit leave, not disconnect)
        if (participant.getStatus() == ParticipantStatus.LEFT) {
            log.info("[Multiplayer] User {} previously left game {}, not auto-reconnecting", userId, campaignId);
            return null;
        }

        // Mark as connected
        participant.markConnected();
        participantRepository.save(participant);

        log.info("[Multiplayer] User {} reconnected to game {} (is host: {})", 
                userId, campaignId, participant.getIsHost());
        return participant;
    }

    /**
     * Check if host is connected in a game.
     *
     * @param campaignId Game ID
     * @return true if host is connected
     */
    public boolean isHostConnected(Long campaignId) {
        Optional<MultiplayerParticipant> hostOpt = participantRepository.findByCampaignIdAndIsHostTrue(campaignId);
        return hostOpt.isPresent() && hostOpt.get().getStatus() == ParticipantStatus.CONNECTED;
    }

    /**
     * Get participant by campaign and user.
     *
     * @param campaignId Game ID
     * @param userId User ID
     * @return Participant if found
     */
    public Optional<MultiplayerParticipant> getParticipant(Long campaignId, Long userId) {
        return participantRepository.findByCampaignIdAndUserId(campaignId, userId);
    }

    // ==================== MESSAGE QUEUE MANAGEMENT ====================

    /**
     * Queue a message from a player for the current turn.
     *
     * @param campaign The game
     * @param user The user sending the message
     * @param text Message text
     * @param diceRoll Optional dice roll to attach
     * @return The created message with ID
     */
    @Transactional
    public QueuedMessage queueMessage(Campaign campaign, User user, String text, DiceRoll diceRoll) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaign.getId(), user.getId());
        if (participantOpt.isEmpty()) {
            throw new IllegalStateException("User not in game");
        }

        MultiplayerParticipant participant = participantOpt.get();
        if (participant.getStatus() == ParticipantStatus.LEFT) {
            throw new IllegalStateException("User has left the game");
        }

        // Parse existing messages
        List<QueuedMessage> messages = parseQueuedMessages(participant.getQueuedMessages());

        // If dice roll and player already has messages, append roll to first message
        if (diceRoll != null && !messages.isEmpty() && (text == null || text.isBlank())) {
            QueuedMessage firstMsg = messages.get(0);
            QueuedMessage updatedMsg = new QueuedMessage(
                    firstMsg.id(),
                    firstMsg.odPlayerId(),
                    firstMsg.userId(),
                    firstMsg.playerName(),
                    firstMsg.characterName(),
                    firstMsg.text(),
                    diceRoll,  // Add/replace dice roll
                    firstMsg.timestamp()
            );
            messages.set(0, updatedMsg);
            participant.setQueuedMessages(serializeMessages(messages));
            participant.touch();
            participantRepository.save(participant);
            log.info("[Multiplayer] Appended dice roll to first message for user {} in game {}", user.getUsername(), campaign.getId());
            return updatedMsg;
        }

        // Create new message
        String characterName = participant.getPlayerCard() != null ? participant.getPlayerCard().getName() : null;
        QueuedMessage newMessage = new QueuedMessage(
                UUID.randomUUID().toString(),
                participant.getId(),
                user.getId(),
                participant.getDisplayName() != null ? participant.getDisplayName() : user.getUsername(),
                characterName,
                text != null ? text : "",
                diceRoll,
                LocalDateTime.now()
        );

        messages.add(newMessage);
        participant.setQueuedMessages(serializeMessages(messages));
        participant.touch();
        participantRepository.save(participant);

        log.info("[Multiplayer] User {} queued message in game {}, total messages: {}", 
                user.getUsername(), campaign.getId(), messages.size());
        return newMessage;
    }

    /**
     * Edit a queued message (only own messages).
     *
     * @param campaign The game
     * @param user The user
     * @param messageId Message ID to edit
     * @param newText New text
     * @return Updated message
     */
    @Transactional
    public QueuedMessage editQueuedMessage(Campaign campaign, User user, String messageId, String newText) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaign.getId(), user.getId());
        if (participantOpt.isEmpty()) {
            throw new IllegalStateException("User not in game");
        }

        MultiplayerParticipant participant = participantOpt.get();
        List<QueuedMessage> messages = parseQueuedMessages(participant.getQueuedMessages());

        for (int i = 0; i < messages.size(); i++) {
            QueuedMessage msg = messages.get(i);
            if (msg.id().equals(messageId)) {
                // Verify ownership
                if (!msg.userId().equals(user.getId())) {
                    throw new IllegalStateException("Cannot edit another player's message");
                }
                QueuedMessage updated = new QueuedMessage(
                        msg.id(),
                        msg.odPlayerId(),
                        msg.userId(),
                        msg.playerName(),
                        msg.characterName(),
                        newText,
                        msg.diceRoll(),
                        msg.timestamp()
                );
                messages.set(i, updated);
                participant.setQueuedMessages(serializeMessages(messages));
                participant.touch();
                participantRepository.save(participant);
                log.info("[Multiplayer] User {} edited message {} in game {}", user.getUsername(), messageId, campaign.getId());
                return updated;
            }
        }
        throw new IllegalArgumentException("Message not found");
    }

    /**
     * Delete a queued message (only own messages).
     *
     * @param campaign The game
     * @param user The user
     * @param messageId Message ID to delete
     */
    @Transactional
    public void deleteQueuedMessage(Campaign campaign, User user, String messageId) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaign.getId(), user.getId());
        if (participantOpt.isEmpty()) {
            throw new IllegalStateException("User not in game");
        }

        MultiplayerParticipant participant = participantOpt.get();
        List<QueuedMessage> messages = parseQueuedMessages(participant.getQueuedMessages());

        boolean removed = messages.removeIf(msg -> {
            if (msg.id().equals(messageId)) {
                if (!msg.userId().equals(user.getId())) {
                    throw new IllegalStateException("Cannot delete another player's message");
                }
                return true;
            }
            return false;
        });

        if (!removed) {
            throw new IllegalArgumentException("Message not found");
        }

        participant.setQueuedMessages(serializeMessages(messages));
        participant.touch();
        participantRepository.save(participant);
        log.info("[Multiplayer] User {} deleted message {} in game {}", user.getUsername(), messageId, campaign.getId());
    }

    /**
     * Get all queued messages for a game from all players (including disconnected).
     * Messages from disconnected players are kept - only their player cards are excluded
     * from the narrative agent context.
     *
     * @param campaignId Game ID
     * @return All queued messages sorted by timestamp
     */
    public List<QueuedMessage> getAllQueuedMessages(Long campaignId) {
        // Get messages from CONNECTED and DISCONNECTED players (not LEFT)
        List<MultiplayerParticipant> participants = participantRepository.findByCampaignId(campaignId);
        List<QueuedMessage> allMessages = new ArrayList<>();

        for (MultiplayerParticipant p : participants) {
            // Skip LEFT players but include DISCONNECTED (their messages are kept)
            if (p.getStatus() == ParticipantStatus.LEFT) {
                continue;
            }
            allMessages.addAll(parseQueuedMessages(p.getQueuedMessages()));
        }

        // Sort by timestamp
        allMessages.sort(Comparator.comparing(QueuedMessage::timestamp));
        return allMessages;
    }

    /**
     * Get queued messages for a specific user.
     *
     * @param campaignId Game ID
     * @param userId User ID
     * @return User's queued messages
     */
    public List<QueuedMessage> getUserQueuedMessages(Long campaignId, Long userId) {
        Optional<MultiplayerParticipant> participantOpt = participantRepository.findByCampaignIdAndUserId(campaignId, userId);
        if (participantOpt.isEmpty()) {
            return Collections.emptyList();
        }
        return parseQueuedMessages(participantOpt.get().getQueuedMessages());
    }

    /**
     * Clear all queued messages for all players in a game (after turn processes).
     *
     * @param campaignId Game ID
     */
    @Transactional
    public void clearAllQueuedMessages(Long campaignId) {
        List<MultiplayerParticipant> participants = participantRepository.findByCampaignId(campaignId);
        for (MultiplayerParticipant p : participants) {
            p.setQueuedMessages(null);
        }
        participantRepository.saveAll(participants);
        log.info("[Multiplayer] Cleared all queued messages for game {}", campaignId);
    }

    // ==================== HELPER METHODS ====================

    /**
     * Parse queued messages JSON string into list.
     */
    private List<QueuedMessage> parseQueuedMessages(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<QueuedMessage>>() {});
        } catch (JsonProcessingException e) {
            log.warn("[Multiplayer] Failed to parse queued messages: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /**
     * Serialize messages list to JSON string.
     */
    private String serializeMessages(List<QueuedMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(messages);
        } catch (JsonProcessingException e) {
            log.error("[Multiplayer] Failed to serialize messages: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Hash password using SHA-256.
     */
    private String hashPassword(String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(password.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }
}
