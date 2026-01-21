package com.dndwithai.model;

import com.dndwithai.model.game.AdventureSummary;
import com.dndwithai.model.game.CampaignItem;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.multiplayer.MultiplayerParticipant;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.List;

@Entity
@Table(name = "campaigns")
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"playerCards", "chatMessages"})
public class Campaign {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Session ID (legacy compatibility)
    @Column(unique = true, nullable = false)
    private String sessionId;

    // Campaign basic info
    @Column(nullable = false)
    private String name;

    private String adventureSlug;

    @Column(length = 2000)
    private String description;

    // Timestamps
    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime lastPlayed;

    // Campaign settings
    @Column(columnDefinition = "TEXT")
    private String preferences;

    @Column(columnDefinition = "TEXT")
    private String synopsis;

    @Column(columnDefinition = "TEXT")
    private String playerNotes;     // personal notes (not shown to DM)

    @Column(columnDefinition = "TEXT")
    private String storyNotes;      // story notes for DM (sent to AI context)

    // Campaign state
    private Boolean sessionZeroCompleted = false;

    private Boolean onboardingCompleted = false;

    private Boolean isHiddenCampaign = false;

    // Multiplayer fields
    private Boolean isMultiplayer = false;

    @Column(length = 100)
    private String multiplayerName;           // Display name for game browser

    @Column(length = 64)
    private String multiplayerPasswordHash;   // SHA-256 hashed password (nullable = no password)

    private Integer maxPlayers = 3;           // Default 3 (host + 2 guests)

    // Adventure summary as JSON
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private AdventureSummary adventureSummary;

    // Relationships
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @OneToMany(mappedBy = "campaign", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<PlayerCard> playerCards;

    @OneToMany(mappedBy = "campaign", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @OrderBy("messageIndex ASC, id ASC")
    private List<ChatMessageEntity> chatMessages;

    @OneToMany(mappedBy = "campaign", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<CampaignItem> campaignItems;

    // Multiplayer participants (guests who joined this game)
    @OneToMany(mappedBy = "campaign", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<MultiplayerParticipant> participants;

    // Current active player card
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "active_player_card_id")
    private PlayerCard activePlayerCard;

    // Helper methods
    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (lastPlayed == null) {
            lastPlayed = LocalDateTime.now();
        }
    }

    @PreUpdate
    protected void onUpdate() {
        lastPlayed = LocalDateTime.now();
    }

    public void updateLastPlayed() {
        this.lastPlayed = LocalDateTime.now();
    }
}