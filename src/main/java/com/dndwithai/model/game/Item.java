package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Base class for all items in the game.
 * Uses JOINED inheritance strategy for proper separation of concerns.
 */
@Entity
@Table(name = "items")
@Inheritance(strategy = InheritanceType.JOINED)
@DiscriminatorColumn(name = "item_type", discriminatorType = DiscriminatorType.STRING)
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.EXISTING_PROPERTY,
    property = "itemType",
    visible = true
)
@JsonSubTypes({
    @JsonSubTypes.Type(value = SystemItem.class, name = "SYSTEM"),
    @JsonSubTypes.Type(value = CampaignItem.class, name = "CAMPAIGN"),
    @JsonSubTypes.Type(value = CustomItem.class, name = "CUSTOM")
})
public abstract class Item {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Unique identifier suggestion for AI to reference this item.
     * For SystemItem: globally unique (e.g., "dagger")
     * For CampaignItem: unique within campaign (e.g., "ruby_slippers")
     * For CustomItem: unique within player (e.g., "flaming_dagger_v1")
     */
    @Column(name = "item_id_suggestion", nullable = false)
    private String itemIdSuggestion;

    /**
     * Display name of the item
     */
    @Column(nullable = false)
    private String name;

    /**
     * Item type: WEAPON, ARMOR, CONSUMABLE, ACCESSORY, TOOL, etc.
     */
    @Column(nullable = false)
    private String type;

    /**
     * Detailed description of the item
     */
    @Column(length = 2000)
    private String description;

    /**
     * Template string for displaying item effects in chat/rolls.
     * Example: "{{name}}: {{d20_roll}}+{{proficiency}}+{{attack_stat}} to hit"
     */
    @Column(length = 2000)
    private String template;

    /**
     * Item properties including effects list and additional attributes, stored as JSONB.
     * Contains effects array and any additional fields like attack_stat, magic_bonus, etc.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private Map<String, Object> properties;

    /**
     * Timestamp when this item was created
     */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    /**
     * Indicates whether this item is a template (System/Campaign) or an instance (Custom).
     * Templates are used as reference; instances belong to specific players.
     */
    public abstract boolean isTemplate();

    /**
     * Indicates whether this item can be edited.
     * System and Campaign items are immutable; Custom items can be modified.
     */
    public abstract boolean isEditable();

    /**
     * Returns the discriminator type for JSON serialization/deserialization.
     * Used by Jackson to determine the concrete type during polymorphic operations.
     */
    @Transient
    public abstract String getItemType();
}