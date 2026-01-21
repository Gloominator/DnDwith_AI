package com.dndwithai.model.multiplayer;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Represents a player's participation in a multiplayer game.
 * Tracks their connection status, ready state, and queued messages.
 */
@Entity
@Table(name = "multiplayer_participants", 
       uniqueConstraints = @UniqueConstraint(columnNames = {"campaign_id", "user_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MultiplayerParticipant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * The multiplayer game (host's campaign) this participant is in.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "campaign_id", nullable = false)
    private Campaign campaign;

    /**
     * The user who is participating.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /**
     * Reference to the player's character from their Character Library.
     * This is a REFERENCE, not a copy - changes persist to My Characters.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "player_card_id")
    private PlayerCard playerCard;

    /**
     * True if this participant is the host of the game.
     */
    @Column(name = "is_host", nullable = false)
    private Boolean isHost = false;

    /**
     * When the player joined this game.
     */
    @Column(name = "joined_at", nullable = false)
    private LocalDateTime joinedAt;

    /**
     * Last activity timestamp for presence tracking.
     */
    @Column(name = "last_seen_at")
    private LocalDateTime lastSeenAt;

    /**
     * Current connection status.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ParticipantStatus status = ParticipantStatus.CONNECTED;

    /**
     * Whether the player has clicked "Ready" for the current turn.
     */
    @Column(name = "is_ready", nullable = false)
    private Boolean isReady = false;

    /**
     * Queued messages for this turn (JSON array of message objects).
     * Messages are collected until all players are ready, then sent to narrative agent.
     */
    @Column(name = "queued_messages", columnDefinition = "TEXT")
    private String queuedMessages;

    /**
     * Display name for this participant (cached from user for convenience).
     */
    @Column(name = "display_name", length = 100)
    private String displayName;

    @PrePersist
    protected void onCreate() {
        if (joinedAt == null) {
            joinedAt = LocalDateTime.now();
        }
        if (lastSeenAt == null) {
            lastSeenAt = LocalDateTime.now();
        }
        if (status == null) {
            status = ParticipantStatus.CONNECTED;
        }
        if (isHost == null) {
            isHost = false;
        }
        if (isReady == null) {
            isReady = false;
        }
    }

    /**
     * Update last seen timestamp (call on any activity).
     */
    public void touch() {
        this.lastSeenAt = LocalDateTime.now();
    }

    /**
     * Mark participant as connected.
     */
    public void markConnected() {
        this.status = ParticipantStatus.CONNECTED;
        this.touch();
    }

    /**
     * Mark participant as disconnected.
     */
    public void markDisconnected() {
        this.status = ParticipantStatus.DISCONNECTED;
        this.touch();
    }

    /**
     * Mark participant as left.
     */
    public void markLeft() {
        this.status = ParticipantStatus.LEFT;
        this.isReady = false;
        this.touch();
    }
}
