package com.dndwithai.model.dto;

import com.dndwithai.model.game.Abilities;
import com.dndwithai.model.game.HP;
import com.dndwithai.model.game.InventorySlot;
import com.dndwithai.model.game.Skill;
import com.dndwithai.model.game.Spell;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class PlayerCardCreateRequest {

    @NotBlank(message = "Character name is required")
    private String name;

    private String race;

    @JsonProperty("class")
    private String playerClass;

    private String background;

    private Integer level;

    private Integer exp;

    private HP hp;

    private String hpLog;

    private Abilities abilities;

    private Integer currency;

    private String currencyLog;

    private String chargesLog;

    private String consumablesLog;

    private String expLog;

    private List<InventorySlot> loot;

    private List<Spell> spells;

    private Map<String, Skill> skills;

    private Map<String, String> defensesManual;

    private Long campaignId;
}