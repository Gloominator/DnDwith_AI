package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import com.dndwithai.model.multiplayer.ParticipantStatus;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.MultiplayerParticipantRepository;
import com.dndwithai.repository.PlayerCardRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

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
