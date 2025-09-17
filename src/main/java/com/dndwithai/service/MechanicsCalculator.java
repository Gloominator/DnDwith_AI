package com.dndwithai.service;

import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

@Service
public class MechanicsCalculator {

    public Map<String, Integer> computeAbilityModifiers(Map<String, Integer> abilities) {
        Map<String, Integer> mods = new HashMap<>();
        if (abilities == null) return mods;
        abilities.forEach((k, v) -> {
            String key = k == null ? null : k.toLowerCase(Locale.ROOT);
            if (key == null) return;
            int score = v == null ? 10 : v;
            int mod = (int) Math.floor((score - 10) / 2.0);
            mods.put(key, mod);
        });
        return mods;
    }

    public int computeProficiencyBonus(Integer level) {
        int lvl = level == null ? 1 : level;
        if (lvl < 1) lvl = 1;
        return (int) Math.ceil(lvl / 4.0) + 1;
    }

    public int computeMaxSlotLevel(Integer level) {
        int lvl = level == null ? 1 : level;
        if (lvl < 1) return 0;
        if (lvl < 3) return 1;
        if (lvl < 5) return 2;
        if (lvl < 7) return 3;
        if (lvl < 9) return 4;
        if (lvl < 11) return 5;
        if (lvl < 13) return 6;
        if (lvl < 15) return 7;
        if (lvl < 17) return 8;
        return 9;
    }

    public int computeBaselineArmorClass(Map<String, Integer> abilityModifiers) {
        int dex = abilityModifiers == null ? 0 : (abilityModifiers.getOrDefault("dex", 0));
        return 10 + dex;
    }
}


