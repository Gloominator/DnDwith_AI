package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Custom item created for a specific player, typically by AI.
 * These are mutable instances that can be edited.
 * itemIdSuggestion is unique within the player scope.
 * Deleted when the player card is deleted (CASCADE).
 */
@Entity
@Table(name = "custom_items")
@DiscriminatorValue("CUSTOM")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CustomItem extends Item {

    /**
     * The player card this custom item was created for.
     * When the player card is deleted, this item is also deleted (CASCADE).
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "player_card_id", nullable = false)
    @JsonIgnore
    private PlayerCard playerCard;

    /**
     * Timestamp when this item was last updated.
     * Only custom items can be updated, so only they track this.
     */
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    @Override
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isTemplate() {
        return false; // Custom items are instances, not templates
    }

    @Override
    public boolean isEditable() {
        return true; // Custom items can be edited
    }

    @Transient
    public String getItemType() {
        return "CUSTOM";
    }
}