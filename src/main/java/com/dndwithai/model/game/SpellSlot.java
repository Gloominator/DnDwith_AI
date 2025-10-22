package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Represents a player's ownership/toggle state of a spell or ability.
 * Links PlayerCard to Item (where Item.type is 'SPELL' or 'ABILITY') with slot metadata.
 * Deleted when the player card is deleted (CASCADE).
 */
@Entity
@Table(name = "spell_slots")
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SpellSlot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Reference to the player who owns this spell/ability.
     * CASCADE delete: when player is deleted, all their slots are deleted.
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "player_card_id", nullable = false)
    @JsonIgnore
    private PlayerCard playerCard;

    /**
     * Reference to the underlying Item (must be a row with type 'SPELL' or 'ABILITY').
     * EAGER fetch so responses can flatten easily.
     */
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "item_id", nullable = false)
    private Item item;

    /**
     * Whether armor-class effects marked as main armor are applied.
     */
    @Column(name = "armor_as_main_equipped", nullable = false)
    private Boolean armorAsMainEquipped = true;

    /**
     * Whether defenses provided by this spell/ability are applied.
     */
    @Column(name = "defenses_equipped", nullable = false)
    private Boolean defensesEquipped = true;

    /**
     * Optional: whether this spell is prepared (for caster classes that prepare spells).
     */
    @Column(name = "is_prepared")
    private Boolean prepared;

    /**
     * Optional: whether this spell/ability is marked as favorite.
     */
    @Column(name = "is_favorite", nullable = false)
    private Boolean favorite = false;

    /**
     * Timestamp when this slot was created
     */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * Timestamp when this slot was last updated
     */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}


