package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Represents a player's ownership of an item.
 * Links PlayerCard to Item (polymorphic) with ownership metadata.
 * Deleted when the player card is deleted (CASCADE).
 */
@Entity
@Table(name = "inventory_slots")
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class InventorySlot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Reference to the player who owns this item.
     * CASCADE delete: when player is deleted, all their slots are deleted.
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "player_card_id", nullable = false)
    @JsonIgnore
    private PlayerCard playerCard;

    /**
     * Reference to the item (polymorphic: can be SystemItem, CampaignItem, or CustomItem).
     * CASCADE delete: when item is deleted, all slots referencing it are deleted.
     */
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "item_id", nullable = false)
    @org.hibernate.annotations.OnDelete(action = org.hibernate.annotations.OnDeleteAction.CASCADE)
    private Item item;

    /**
     * How many of this item the player has (for stackable items like arrows)
     */
    @Column(nullable = false)
    private Integer quantity = 1;

    /**
     * Whether this item is currently equipped
     */
    @Column(name = "is_equipped", nullable = false)
    private Boolean isEquipped = false;

    /**
     * Whether this item requires attunement and is currently attuned.
     * D&D rule: max 3 attuned items per player.
     */
    @Column(name = "is_attuned", nullable = false)
    private Boolean isAttuned = false;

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