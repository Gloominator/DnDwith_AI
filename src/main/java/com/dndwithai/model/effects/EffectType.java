package com.dndwithai.model.effects;

public enum EffectType {
    // Combat Effects
    DAMAGE,
    HEALING,
    EXPLODING_D8,
    GREAT_WEAPON_FIGHTING,
    ELEMENTAL_ADEPT,
    BUFF_STAT,
    CONDITION,
    DEFENSE,

    // System Effects (don't appear in preview)
    ARMOR_CLASS,
    ATTACK_STAT,
    MAGIC_BONUS,
    SHAPESHIFT,

    // Tools ability selection (UI-oriented)
    TOOLS,

    // Generic proficiency and save throw for spells/items
    PROFICIENCY,
    SAVE_THROW,

    // Future expandable effects
    STATIC_TEXT,
    CONDITIONAL_EFFECT,

    // Dice roll effect for templates
    D20_ROLL,

    // Racial/feat-like mechanics
    HALFLING_LUCKY,

    // Critical mechanics
    IMPROVED_CRITICAL,

    // New power-shot style feats
    GREAT_WEAPON_MASTER,
    SHARPSHOOTER,

    // Savage mechanics
    SAVAGE_ATTACKER,
    SAVAGE_ATTACKS,

    // Charges tracking (system-like UI effect)
    CHARGES,

    // Generic bonus to checks/attacks
    CHECK_BONUS
}


