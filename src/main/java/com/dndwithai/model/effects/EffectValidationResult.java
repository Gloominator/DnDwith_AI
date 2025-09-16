package com.dndwithai.model.effects;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EffectValidationResult {
    private boolean valid;
    private Map<String, Object> normalized;
    private List<String> errors;
}


