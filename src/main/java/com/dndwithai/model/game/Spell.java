package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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
    private Boolean armorAsMainEquipped;
    private Long armorAsMainEquippedAt;
}