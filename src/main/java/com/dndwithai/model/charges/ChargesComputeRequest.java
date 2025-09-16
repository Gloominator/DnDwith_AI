package com.dndwithai.model.charges;

import lombok.Data;

import java.util.Map;

@Data
public class ChargesComputeRequest {
    private Map<String, Object> properties; // effect.properties for CHARGES or similar config
    private Integer level; // character level
    private Map<String, Integer> abilityModifiers; // str/dex/con/int/wis/cha
    private Integer proficiencyBonus;
}


