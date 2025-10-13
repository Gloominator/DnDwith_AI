package com.dndwithai.model.game;

import com.dndwithai.model.Campaign;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Campaign-specific item definition.
 * These are immutable templates available only within a specific campaign.
 * itemIdSuggestion is unique within the campaign scope.
 * Deleted when the campaign is deleted (CASCADE).
 */
@Entity
@Table(name = "campaign_items")
@DiscriminatorValue("CAMPAIGN")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CampaignItem extends Item {

    /**
     * The campaign this item belongs to.
     * When the campaign is deleted, this item is also deleted (CASCADE).
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "campaign_id", nullable = false)
    @JsonIgnore
    private Campaign campaign;

    @Override
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isTemplate() {
        return true; // Campaign items are templates
    }

    @Override
    public boolean isEditable() {
        return false; // Campaign items are immutable
    }

    @Transient
    public String getItemType() {
        return "CAMPAIGN";
    }
}