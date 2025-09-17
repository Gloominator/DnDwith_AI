package com.dndwithai.model.mechanics;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.Map;

@Data
@AllArgsConstructor
public class MechanicsComputeResponse {
    private Map<String, Integer> abilityModifiers;
    private int proficiencyBonus;
    private int maxSlotLevel;
    private int armorClass;
}


