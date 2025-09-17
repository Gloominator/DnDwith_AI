package com.dndwithai.service;

import com.dndwithai.model.effects.EffectDefinition;
import com.dndwithai.model.effects.EffectType;
import com.dndwithai.model.effects.EffectValidationResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class EffectValidationService {

    private final EffectDefinitionsService definitionsService;

    public EffectValidationResult validateAndNormalize(String effectTypeRaw, Map<String, Object> properties) {
        List<String> errors = new ArrayList<>();
        Map<String, Object> normalized = new HashMap<>();

        if (effectTypeRaw == null || effectTypeRaw.isBlank()) {
            errors.add("type is required");
            return new EffectValidationResult(false, normalized, errors);
        }

        EffectType type;
        try {
            type = EffectType.valueOf(effectTypeRaw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            errors.add("Unknown effect type: " + effectTypeRaw);
            return new EffectValidationResult(false, normalized, errors);
        }

        EffectDefinition def = definitionsService.getAllDefinitions().get(type);
        if (def == null) {
            errors.add("No definition found for type: " + type);
            return new EffectValidationResult(false, normalized, errors);
        }

        Map<String, Object> src = properties == null ? Map.of() : properties;

        switch (type) {
            case ATTACK_STAT -> {
                Object v = src.get("attackStat");
                if (v instanceof String s && !s.isBlank()) {
                    normalized.put("attackStat", s.toLowerCase(Locale.ROOT));
                } else if (v != null) {
                    errors.add("attackStat must be a string");
                }
            }
            case DAMAGE -> {
                Object dice = src.get("dice");
                if (!(dice instanceof String) || ((String) dice).isBlank()) {
                    errors.add("dice is required for DAMAGE");
                } else {
                    normalized.put("dice", ((String) dice).trim());
                }
                Object dt = src.get("damageType");
                if (dt instanceof String s && !s.isBlank()) {
                    normalized.put("damageType", s.toLowerCase(Locale.ROOT));
                }
                normalized.put("menuToggleEnabled", truthy(src.get("menuToggleEnabled")));
                Object label = src.get("menuToggleLabel");
                if (truthy(src.get("menuToggleEnabled"))) {
                    if (!(label instanceof String) || ((String) label).isBlank()) {
                        errors.add("menuToggleLabel is required when menuToggleEnabled is true");
                    } else {
                        normalized.put("menuToggleLabel", ((String) label).trim());
                    }
                } else if (label instanceof String s && !s.isBlank()) {
                    normalized.put("menuToggleLabel", s.trim());
                }
                normalized.put("menuToggleChecked", truthy(src.get("menuToggleChecked")));
            }
            case SAVE_THROW -> {
                Object ability = src.get("saveAbility");
                if (ability instanceof String s && !s.isBlank()) {
                    normalized.put("saveAbility", s.toLowerCase(Locale.ROOT));
                }
                Object dc = src.get("dc");
                if (dc != null) {
                    Integer n = toIntOrNull(dc);
                    if (n == null) {
                        errors.add("dc must be a number");
                    } else {
                        normalized.put("dc", n);
                    }
                }
            }
            case CHECK_BONUS -> {
                Object applies = src.get("appliesTo");
                if (applies instanceof List<?> list) {
                    normalized.put("appliesTo", new ArrayList<>(list));
                } else if (applies instanceof String s && !s.isBlank()) {
                    normalized.put("appliesTo", List.of(s));
                } else {
                    normalized.put("appliesTo", List.of());
                }
                Object abilityMod = src.get("abilityMod");
                if (abilityMod instanceof String s && !s.isBlank()) {
                    normalized.put("abilityMod", s.toLowerCase(Locale.ROOT));
                }
                Object flat = src.get("flat");
                if (flat != null) {
                    Integer n = toIntOrNull(flat);
                    if (n == null) {
                        errors.add("flat must be a number");
                    } else {
                        if (n < 0) n = 0;
                        normalized.put("flat", n);
                    }
                }
            }
            default -> {
                // For all other types, pass-through known simple fields
                normalized.putAll(src);
            }
        }

        boolean ok = errors.isEmpty();
        return new EffectValidationResult(ok, normalized, errors);
    }

    private static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        if (v instanceof String s) return s.equalsIgnoreCase("true") || s.equals("1");
        return false;
    }

    private static Integer toIntOrNull(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (Exception ignored) { return null; }
        }
        return null;
    }
}


