package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class Spell {
    private String id_suggestion;
    private String name;
    private String type;
    private String description;
    private Integer level;
    private Boolean isPassive;
    private String castType;
    private String template;
    private List<Effect> effects;
    /**
     * Optional explicit tags for spells/abilities, persisted as JSON in player card.
     * Frontend may compute additional inferred tags at runtime.
     */
    private List<String> tags;
    private Boolean armorAsMainEquipped;
    private Long armorAsMainEquippedAt;

    /**
     * If present (via TOGGLEABLE effect), whether this spell is currently active (pill).
     * Persisted as part of the spells JSON on the player card.
     */
    private Boolean isActive;

    /**
     * Optional UI timestamp recording when the spell was last activated.
     * Persisted to round-trip the client state faithfully.
     */
    private Long activeAt;

    /**
     * Runtime-only metadata for system-spawned children (derived spells/items).
     * We persist it in JSONB so the frontend can reliably de-duplicate on reload.
     */
    private GrantedBy grantedBy;

    @Data
    @NoArgsConstructor
    @JsonAutoDetect(fieldVisibility = Visibility.ANY)
    public static class GrantedBy {
        private Boolean isDerived;
        private String key;
        private List<ParentRef> parents;
        private Long dbId;
        private String suggestionId;
        private Boolean userEdited;
    }

    @Data
    @NoArgsConstructor
    @JsonAutoDetect(fieldVisibility = Visibility.ANY)
    public static class ParentRef {
        private String kind; // 'ITEM' | 'SPELL'
        private String id;
    }
}