package com.dndwithai.model.effects;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EffectField {
    private String key;
    private String label;
    private EffectFieldType type;
    private List<String> options;
    private Boolean required;
    private String placeholder;
    private String tooltip;
}


