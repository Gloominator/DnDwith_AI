package com.dndwithai.model.game;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.CustomItem;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;

@Entity
@Table(name = "player_cards")
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PlayerCard {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "campaign_id")
    private Campaign campaign;

    @Embedded
    private HP hp;

    // Temporary hit points (not nullable by semantics). Treated as 0 when absent.
    @Column(name = "temp_hp")
    private Integer tempHP;

    @Column(columnDefinition = "TEXT")
    private String hpLog;

    private Integer currency;

    @Column(columnDefinition = "TEXT")
    private String currencyLog;

    @Column(columnDefinition = "TEXT")
    private String chargesLog;

    @Column(columnDefinition = "TEXT")
    private String consumablesLog;

    private String name;
    private String race;

    @JsonProperty("class")
    @Column(name = "player_class")
    private String playerClass;

    private String background;
    private Integer level;
    private Integer exp;

    @Column(columnDefinition = "TEXT")
    private String expLog;

    // Player's inventory - collection of InventorySlots linking to items
    @OneToMany(mappedBy = "playerCard", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<InventorySlot> loot;

    // Player's custom items - items created specifically for this character
    @OneToMany(mappedBy = "playerCard", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<CustomItem> customItems;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<Spell> spells;

    // Player's spells/abilities as slots linking to Item (type SPELL/ABILITY)
    @OneToMany(mappedBy = "playerCard", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<SpellSlot> spellSlots;

    @Embedded
    private Abilities abilities;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Skill> skills;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Skill> savingThrows;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, String> defensesManual;

    @Column(name = "is_updated")
    private Boolean isUpdated;

    // Campaign-only flag: true means this character belongs only to a campaign
    // and should not appear in the user's general character library list
    @Column(name = "campaign_only")
    private Boolean campaignOnly = Boolean.FALSE;

    // Multiplayer character fields
    // True for "free" characters in Character Library that can join any multiplayer game
    @Column(name = "is_multiplayer_character")
    private Boolean isMultiplayerCharacter = Boolean.FALSE;

    // Last multiplayer game ID this character was in (for reference/history)
    @Column(name = "last_played_game_id")
    private Long lastPlayedGameId;

    // When character was last used in multiplayer
    @Column(name = "last_played_at")
    private java.time.LocalDateTime lastPlayedAt;

    public Integer getTempHP() {
        return tempHP == null ? 0 : tempHP;
    }

    public void setTempHP(Integer tempHP) {
        this.tempHP = (tempHP == null ? 0 : tempHP);
    }
}