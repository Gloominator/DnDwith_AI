package com.dndwithai.service;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class ChargesCalculator {

    public Object computeMax(Map<String, Object> props, Map<String, Integer> abilityModifiers, Integer proficiencyBonus, Integer level) {
        if (props == null) return 0;
        String mode = String.valueOf(props.getOrDefault("mode", "fixed"));
        return switch (mode) {
            case "fixed" -> Math.max(0, toInt(props.get("max"), 0));
            case "linear" -> computeLinear(props, level);
            case "multiplier" -> computeMultiplier(props, level);
            case "table" -> computeTable(props, level);
            case "ability_mod" -> computeAbilityMod(props, abilityModifiers);
            case "proficiency" -> computeProficiency(props, proficiencyBonus);
            case "unlimited" -> "unlimited";
            default -> 0;
        };
    }

    private int computeLinear(Map<String, Object> props, Integer level) {
        int baseAtLevel1 = toInt(props.get("baseAtLevel1"), 0);
        int perLevel = toInt(props.get("perLevel"), 0);
        int levelsGained = Math.max(0, (safe(level) - 1));
        int result = baseAtLevel1 + perLevel * levelsGained;
        result = Math.max(0, result);
        Integer cap = toIntNullable(props.get("cap"));
        if (cap != null) result = Math.min(result, cap);
        return result;
    }

    private int computeMultiplier(Map<String, Object> props, Integer level) {
        int mult = toInt(props.get("multiplier"), 0);
        int result = mult * Math.max(0, safe(level));
        Integer cap = toIntNullable(props.get("cap"));
        if (cap != null) result = Math.min(result, cap);
        return Math.max(0, result);
    }

    private Object computeTable(Map<String, Object> props, Integer level) {
        List<Map<String, Object>> steps = parseSteps(props.get("steps"));
        if (steps.isEmpty()) return 0;
        Object current = 0;
        for (Map<String, Object> s : steps) {
            Integer lvl = toIntNullable(s.get("level"));
            if (lvl == null) continue;
            if (safe(level) >= lvl) {
                Object mv = s.get("max");
                if (mv instanceof String sv && "unlimited".equalsIgnoreCase(sv)) {
                    current = "unlimited";
                } else {
                    current = Math.max(0, toInt(mv, 0));
                }
            }
        }
        return current;
    }

    private Object computeAbilityMod(Map<String, Object> props, Map<String, Integer> abilityModifiers) {
        String ability = String.valueOf(props.getOrDefault("ability", "")).toLowerCase(Locale.ROOT);
        int mod = 0;
        if (abilityModifiers != null && abilityModifiers.get(ability) != null) {
            mod = abilityModifiers.get(ability);
        }
        int min = toInt(props.get("min"), 1);
        Integer cap = toIntNullable(props.get("cap"));
        int result = Math.max(min, mod);
        if (cap != null) result = Math.min(result, cap);
        return Math.max(0, result);
    }

    private int computeProficiency(Map<String, Object> props, Integer proficiencyBonus) {
        double mul = toDouble(props.get("profMultiplier"), 1);
        int bonus = toInt(props.get("profBonus"), 0);
        int base = Math.max(0, safe(proficiencyBonus));
        return Math.max(0, (int) Math.floor(mul * base + bonus));
    }

    private static int toInt(Object v, int fallback) {
        if (v == null) return fallback;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v).trim()); } catch (Exception ignored) { return fallback; }
    }

    private static Integer toIntNullable(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v).trim()); } catch (Exception ignored) { return null; }
    }

    private static double toDouble(Object v, double fallback) {
        if (v == null) return fallback;
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(v).trim()); } catch (Exception ignored) { return fallback; }
    }

    private static int safe(Integer n) { return n == null ? 1 : n; }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> parseSteps(Object v) {
        if (v instanceof List<?> list) {
            List<Map<String, Object>> result = new ArrayList<>();
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    result.add((Map<String, Object>) m);
                }
            }
            return result;
        }
        return List.of();
    }
}


