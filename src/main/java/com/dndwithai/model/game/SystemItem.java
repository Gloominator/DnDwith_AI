package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * System (global) item definition from D&D System Reference Document (SRD).
 * These are immutable templates available to all players.
 * itemIdSuggestion is globally unique among all SystemItems.
 */
@Entity
@Table(name = "system_items")
@DiscriminatorValue("SYSTEM")
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SystemItem extends Item {

    /**
     * Indicates if this item is from the official D&D System Reference Document.
     * True for official SRD items, false for custom system additions.
     */
    @Column(nullable = false)
    private Boolean srd = true;

    @Override
    @JsonIgnore
    public boolean isTemplate() {
        return true; // System items are templates
    }

    @Override
    public boolean isEditable() {
        return false; // System items are immutable
    }

    @Transient
    public String getItemType() {
        return "SYSTEM";
    }
}