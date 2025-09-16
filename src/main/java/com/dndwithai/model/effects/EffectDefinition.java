package com.dndwithai.model.effects;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EffectDefinition {
    private String name;
    private String description;
    private List<EffectField> fields;
    private Boolean isSystemEffect;
}


