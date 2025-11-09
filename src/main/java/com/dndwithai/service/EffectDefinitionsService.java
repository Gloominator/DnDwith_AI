package com.dndwithai.service;

import com.dndwithai.model.effects.EffectDefinition;
import com.dndwithai.model.effects.EffectField;
import com.dndwithai.model.effects.EffectFieldType;
import com.dndwithai.model.effects.EffectType;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
public class EffectDefinitionsService {

    private final Map<EffectType, EffectDefinition> definitionsByType;

    public EffectDefinitionsService() {
        this.definitionsByType = new EnumMap<>(EffectType.class);
        seedDefinitions();
    }

    public Map<EffectType, EffectDefinition> getAllDefinitions() {
        return definitionsByType;
    }

    private void seedDefinitions() {
        // DAMAGE
        definitionsByType.put(
            EffectType.DAMAGE,
            new EffectDefinition(
                "Damage",
                "Deals damage with dice and type. Supports optional slot/level scaling.",
                List.of(
                    new EffectField("dice", "Damage Dice", EffectFieldType.TEXT, null, true, "1d6+2 or 1d4+1, 1d4+1", "Dice notation; comma-separated for multiple rolls"),
                    new EffectField("damageType", "Damage Type", EffectFieldType.SELECT, List.of("slashing","piercing","bludgeoning","fire","cold","lightning","thunder","acid","poison","necrotic","radiant","psychic","force"), false, null, "Sets damage flavor"),
                    // New: optional custom template with required {{DAMAGE}} token and optional {{TYPE_SUFFIX}}
                    new EffectField("customTemplate", "Custom Template", EffectFieldType.TEXT, null, false, "+{{DAMAGE}}{{TYPE_SUFFIX}}", "Use {{DAMAGE}} for dice and {{TYPE_SUFFIX}} for type suffix (e.g., \" fire dmg\" or \" dmg\")"),
                    new EffectField("menuToggleEnabled", "Expose in right-click menu", EffectFieldType.CHECKBOX, null, false, null, null),
                    new EffectField("menuToggleLabel", "Menu label", EffectFieldType.TEXT, null, false, "e.g., Sneak Attack", null),
                    new EffectField("menuToggleChecked", "Default checked", EffectFieldType.CHECKBOX, null, false, null, null)
                ),
                false
            )
        );

        // EXPLODING_D8
        definitionsByType.put(
            EffectType.EXPLODING_D8,
            new EffectDefinition(
                "Exploding d8",
                "Cantrip-scaling d8 that rolls extra d8s on 8s (capped by CHA mod + PB).",
                List.of(),
                false
            )
        );

        // HEALING
        definitionsByType.put(
            EffectType.HEALING,
            new EffectDefinition(
                "Healing",
                "Restores hit points. Supports optional slot/level scaling.",
                List.of(
                    new EffectField("healAmount", "Healing Amount", EffectFieldType.TEXT, null, true, "2d4+2", "Dice notation; total HP restored")
                ),
                false
            )
        );

        // BUFF_STAT
        definitionsByType.put(
            EffectType.BUFF_STAT,
            new EffectDefinition(
                "Buff Stat",
                "Temporarily or permanently buffs a stat.",
                List.of(
                    new EffectField("stat", "Stat", EffectFieldType.SELECT, List.of("str","dex","con","int","wis","cha","ac"), true, null, "Which stat gets the bonus"),
                    new EffectField("buffValue", "Buff Value", EffectFieldType.NUMBER, null, true, null, "Numeric bonus to add"),
                    new EffectField("duration", "Duration (in rounds)", EffectFieldType.NUMBER, null, false, "Leave empty for permanent", "How long the buff lasts")
                ),
                false
            )
        );

        // CONDITION
        definitionsByType.put(
            EffectType.CONDITION,
            new EffectDefinition(
                "Condition",
                "Applies a condition to a target.",
                List.of(
                    new EffectField("condition", "Condition", EffectFieldType.SELECT, List.of("blinded","charmed","deafened","frightened","grappled","incapacitated","invisible","paralyzed","petrified","poisoned","prone","restrained","stunned","unconscious"), true, null, null),
                    new EffectField("duration", "Duration (text)", EffectFieldType.TEXT, null, false, "e.g., 1 minute", null),
                    new EffectField("text", "Extra Text", EffectFieldType.TEXT, null, false, "e.g., until end of your next turn", null)
                ),
                false
            )
        );

        // DEFENSE (informational)
        definitionsByType.put(
            EffectType.DEFENSE,
            new EffectDefinition(
                "Defense",
                "Marks the bearer as vulnerable, resistant, or immune to a damage type. Informational only; aggregates into character defenses.",
                List.of(
                    new EffectField("defenseKind", "Defense Kind", EffectFieldType.SELECT, List.of("vulnerable","resistant","immune"), true, null, "Type of defense"),
                    new EffectField("damageType", "Damage Type", EffectFieldType.SELECT, List.of("slashing","piercing","bludgeoning","fire","cold","lightning","thunder","acid","poison","necrotic","radiant","psychic","force"), true, null, "Damage type affected")
                ),
                false
            )
        );

        // STATIC_TEXT
        definitionsByType.put(
            EffectType.STATIC_TEXT,
            new EffectDefinition(
                "Static Text",
                "Custom text that appears inline",
                List.of(
                    new EffectField("text", "Text", EffectFieldType.TEXT, null, true, "Enter custom text", null)
                ),
                false
            )
        );

        // ARMOR_CLASS (system)
        definitionsByType.put(
            EffectType.ARMOR_CLASS,
            new EffectDefinition(
                "Armor Class",
                "Provides AC baseline and ability-based bonuses with optional conditions",
                List.of(
                    new EffectField("acValue", "AC Value", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("dexBonusCap", "Dex Bonus Cap", EffectFieldType.NUMBER, null, false, "0 = ignore; >0 = cap; negatives allowed", null),
                    new EffectField("conBonusCap", "Con Bonus Cap", EffectFieldType.NUMBER, null, false, "0 = ignore; >0 = cap; negatives allowed", null),
                    new EffectField("wisBonusCap", "Wis Bonus Cap", EffectFieldType.NUMBER, null, false, "0 = ignore; >0 = cap; negatives allowed", null),
                    new EffectField("chaBonusCap", "Cha Bonus Cap", EffectFieldType.NUMBER, null, false, "0 = ignore; >0 = cap; negatives allowed", null),
                    new EffectField("noArmorOnly", "No Armor Only", EffectFieldType.CHECKBOX, null, false, null, null),
                    new EffectField("shieldAllowed", "Shield Allowed", EffectFieldType.CHECKBOX, null, false, null, null),
                    new EffectField("isMainArmor", "Is Main Armor?", EffectFieldType.CHECKBOX, null, false, null, null)
                ),
                true
            )
        );

        // SHAPESHIFT (system)
        definitionsByType.put(
            EffectType.SHAPESHIFT,
            new EffectDefinition(
                "Shapeshift",
                "Sets floors for ability mods, saving throws, AC, and optional skills.",
                List.of(
                    // Ability mods
                    new EffectField("abilityMods.str", "STR mod", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("abilityMods.dex", "DEX mod", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("abilityMods.con", "CON mod", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("abilityMods.int", "INT mod", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("abilityMods.wis", "WIS mod", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("abilityMods.cha", "CHA mod", EffectFieldType.NUMBER, null, true, null, null),
                    // Save mods (final totals)
                    new EffectField("saveMods.str", "STR save", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("saveMods.dex", "DEX save", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("saveMods.con", "CON save", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("saveMods.int", "INT save", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("saveMods.wis", "WIS save", EffectFieldType.NUMBER, null, true, null, null),
                    new EffectField("saveMods.cha", "CHA save", EffectFieldType.NUMBER, null, true, null, null),
                    // AC floor
                    new EffectField("armorClass", "Armor Class", EffectFieldType.NUMBER, null, true, null, null),
                    // Skills as JSON (UI has specialized editor in FE)
                    new EffectField("skills", "Skills (JSON rows, optional)", EffectFieldType.TEXT, null, false, "[{\"key\":\"perception\",\"mod\":5}]", null)
                ),
                true
            )
        );

        // ATTACK_STAT
        definitionsByType.put(
            EffectType.ATTACK_STAT,
            new EffectDefinition(
                "Attack Stat",
                "Which ability score to use for attacks",
                List.of(
                    new EffectField("attackStat", "Attack Stat", EffectFieldType.SELECT, List.of("str","dex","con","int","wis","cha"), true, null, null)
                ),
                false
            )
        );

        // MAGIC_BONUS
        definitionsByType.put(
            EffectType.MAGIC_BONUS,
            new EffectDefinition(
                "Magic Bonus",
                "Enhancement bonus (e.g., +1)",
                List.of(
                    new EffectField("bonus", "Magic Bonus", EffectFieldType.NUMBER, null, true, null, null)
                ),
                false
            )
        );

        // PROFICIENCY
        definitionsByType.put(
            EffectType.PROFICIENCY,
            new EffectDefinition(
                "Proficiency",
                "Presence means you add proficiency bonus",
                List.of(),
                false
            )
        );

        // SAVE_THROW
        definitionsByType.put(
            EffectType.SAVE_THROW,
            new EffectDefinition(
                "Save Throw",
                "Save DC or ability used",
                List.of(
                    new EffectField("saveAbility", "Save Ability", EffectFieldType.SELECT, List.of("str","dex","con","int","wis","cha"), false, null, null),
                    new EffectField("dc", "DC", EffectFieldType.NUMBER, null, false, null, null)
                ),
                false
            )
        );
    }
}


