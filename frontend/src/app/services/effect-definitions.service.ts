import { Injectable } from '@angular/core';
import { EffectDefinition, EffectType, EffectProperties } from '../shared/interfaces/effects.interface';

@Injectable({
  providedIn: 'root'
})
export class EffectDefinitionsService {
  
  private readonly effectDefinitions: Record<EffectType, EffectDefinition> = {
    // Shapeshift: floors for mods, saves, AC, and optional skill overrides
    SHAPESHIFT: {
      name: 'Shapeshift',
      description: 'Sets floors for ability mods, saving throws, AC, and optional skills. When active, any higher values from the form override normal calculations; lower values are ignored. Multiple shapeshifts merge by max per field.',
      fields: [
        // Ability modifiers (floors)
        { key: 'abilityMods.str', label: 'STR mod', type: 'number', required: true, tooltip: 'Shapeshift STR modifier floor' },
        { key: 'abilityMods.dex', label: 'DEX mod', type: 'number', required: true, tooltip: 'Shapeshift DEX modifier floor' },
        { key: 'abilityMods.con', label: 'CON mod', type: 'number', required: true, tooltip: 'Shapeshift CON modifier floor' },
        { key: 'abilityMods.int', label: 'INT mod', type: 'number', required: true, tooltip: 'Shapeshift INT modifier floor' },
        { key: 'abilityMods.wis', label: 'WIS mod', type: 'number', required: true, tooltip: 'Shapeshift WIS modifier floor' },
        { key: 'abilityMods.cha', label: 'CHA mod', type: 'number', required: true, tooltip: 'Shapeshift CHA modifier floor' },

        // Saving throws (final totals, floors)
        { key: 'saveMods.str', label: 'STR save', type: 'number', required: true, tooltip: 'Final STR save total floor (ability + proficiency). If used, PB is not added again.' },
        { key: 'saveMods.dex', label: 'DEX save', type: 'number', required: true, tooltip: 'Final DEX save total floor (ability + proficiency). If used, PB is not added again.' },
        { key: 'saveMods.con', label: 'CON save', type: 'number', required: true, tooltip: 'Final CON save total floor (ability + proficiency). If used, PB is not added again.' },
        { key: 'saveMods.int', label: 'INT save', type: 'number', required: true, tooltip: 'Final INT save total floor (ability + proficiency). If used, PB is not added again.' },
        { key: 'saveMods.wis', label: 'WIS save', type: 'number', required: true, tooltip: 'Final WIS save total floor (ability + proficiency). If used, PB is not added again.' },
        { key: 'saveMods.cha', label: 'CHA save', type: 'number', required: true, tooltip: 'Final CHA save total floor (ability + proficiency). If used, PB is not added again.' },

        // Armor Class (final floor)
        { key: 'armorClass', label: 'Armor Class', type: 'number', required: true, tooltip: 'Final AC floor after all calculations' },

        // Optional multi-skill overrides entered in a compact JSON for now; specialized UI provided in editor
        { key: 'skills', label: 'Skills (JSON rows, optional)', type: 'text', placeholder: '[{"key":"perception","mod":5}]', tooltip: 'Optional array of {key, mod}. UI provides a row editor.' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },
    // Toggle gate for passive spells/abilities
    TOGGLEABLE: {
      name: 'Toggleable',
      description: 'Enables an Active/Inactive pill for this spell/ability. When inactive, all its passive effects and derived children are disabled.',
      fields: [
        { key: 'label', label: 'Label', type: 'text', placeholder: 'Active', tooltip: 'Optional pill label; defaults to "Active"' },
        { key: 'defaultOn', label: 'Default On', type: 'checkbox', tooltip: 'If on, the spell starts Active by default' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },
    // Combat Effects (appear in preview)
    DAMAGE: {
      name: 'Damage',
      description: 'Deals damage with dice and type. Supports optional slot/level scaling. You can enter multiple dice, comma-separated (e.g., 1d4+1, 1d4+1, 1d4+1). If a damage type is set, avoid adding the word "damage" in the template to prevent duplication.',
      fields: [
        { key: 'dice', label: 'Damage Dice', type: 'text', required: true, placeholder: '1d6+2 or 1d4+1, 1d4+1, 1d4+1', tooltip: 'Dice notation; comma-separated for multiple separate rolls' },
        { key: 'damageType', label: 'Damage Type', type: 'select', required: false, 
          options: ['slashing', 'piercing', 'bludgeoning', 'fire', 'cold', 'lightning', 'thunder', 'acid', 'poison', 'necrotic', 'radiant', 'psychic', 'force'], tooltip: 'Sets damage flavor for chat and interactions' },
        // New: optional custom template with required {{DAMAGE}} token and optional {{TYPE_SUFFIX}}
        { key: 'customTemplate', label: 'Custom Template', type: 'text', placeholder: '{{DAMAGE}}{{TYPE_SUFFIX}}', tooltip: 'Use {{DAMAGE}} for dice and {{TYPE_SUFFIX}} for type suffix (e.g., " fire dmg" or " dmg")' },
        // New: optional right-click toggle exposure
        { key: 'menuToggleEnabled', label: 'Expose in right-click menu', type: 'checkbox', tooltip: 'If on, this damage can be toggled per attack in the context menu' },
        { key: 'menuToggleLabel', label: 'Menu label', type: 'text', placeholder: 'e.g., Sneak Attack', tooltip: 'Label shown in the right-click toggles panel' },
        { key: 'menuToggleChecked', label: 'Default checked', type: 'checkbox', tooltip: 'If on, this toggle starts enabled by default' }
      ],
      outputTemplate: (props: EffectProperties = {} as EffectProperties) => {
        const dice = typeof props?.dice === 'string' ? props.dice.trim() : '';
        const dmgType = typeof props?.damageType === 'string' ? props.damageType.trim() : '';
        const typeSuffix = dmgType ? ` ${dmgType} dmg` : ' dmg';
        const defaultTpl = '{{DAMAGE}}{{TYPE_SUFFIX}}';
        const rawTpl = (typeof (props as any)?.customTemplate === 'string' && String((props as any).customTemplate).trim())
          ? String((props as any).customTemplate).trim()
          : defaultTpl;
        // Ensure required token {{DAMAGE}} exists at least once
        const hasDamageToken = /\{\{\s*DAMAGE\s*\}\}/.test(rawTpl);
        const ensuredTpl = hasDamageToken ? rawTpl : (rawTpl + ' {{DAMAGE}}');
        // Replace tokens
        return ensuredTpl
          .replace(/\{\{\s*DAMAGE\s*\}\}/g, dice)
          .replace(/\{\{\s*TYPE_SUFFIX\s*\}\}/g, typeSuffix);
      }
    },

    // Exploding d8 cantrip-style effect (preview only; cast logic handled at runtime)
    EXPLODING_D8: {
      name: 'Exploding d8',
      description: 'Cantrip-scaling d8 that rolls extra d8s on 8s (capped by CHA mod + PB).',
      fields: [],
      // Simple static preview; actual scaling occurs on cast
      outputTemplate: () => '1d8'
    },

    HEALING: {
      name: 'Healing',
      description: 'Restores hit points. Supports optional slot/level scaling.',
      fields: [
        { key: 'healAmount', label: 'Healing Amount', type: 'text', required: true, placeholder: '2d4+2', tooltip: 'Dice notation; total HP restored' }
      ],
      outputTemplate: (props: EffectProperties) => `${props.healAmount} HP`
    },

    BUFF_STAT: {
      name: 'Buff Stat',
      description: 'Temporarily or permanently buffs a stat.',
      fields: [
        { key: 'stat', label: 'Stat', type: 'select', required: true, options: ['str', 'dex', 'con', 'int', 'wis', 'cha', 'ac'], tooltip: 'Which stat gets the bonus' },
        { key: 'buffValue', label: 'Buff Value', type: 'number', required: true, tooltip: 'Numeric bonus to add' },
        { key: 'duration', label: 'Duration (in rounds)', type: 'number', placeholder: 'Leave empty for permanent', tooltip: 'How long the buff lasts; empty = passive/always on' }
      ],
      outputTemplate: (props: EffectProperties) => `${props.buffValue > 0 ? '+' : ''}${props.buffValue} to ${props.stat?.toUpperCase()}`
    },

    CONDITION: {
      name: 'Condition',
      description: 'Applies a condition to a target.',
      fields: [
        { key: 'condition', label: 'Condition', type: 'select', required: true, options: ['blinded', 'charmed', 'deafened', 'frightened', 'grappled', 'incapacitated', 'invisible', 'paralyzed', 'petrified', 'poisoned', 'prone', 'restrained', 'stunned', 'unconscious'], tooltip: 'Which condition is applied' },
        { key: 'duration', label: 'Duration (text)', type: 'text', placeholder: 'e.g., 1 minute', tooltip: 'Freeform duration text' },
        { key: 'text', label: 'Extra Text', type: 'text', placeholder: 'e.g., until end of your next turn', tooltip: 'Any extra rule text' }
      ],
      outputTemplate: (props: EffectProperties) => `${props.condition}${props.duration ? ' (' + props.duration + ')' : ''}${props.text ? ': ' + props.text : ''}`
    },

    // New: Defense (visible, informational)
    DEFENSE: {
      name: 'Defense',
      description: 'Marks the bearer as vulnerable, resistant, or immune to a damage type. Informational only; aggregates into character defenses.',
      fields: [
        { key: 'defenseKind', label: 'Defense Kind', type: 'select', required: true, options: ['vulnerable','resistant','immune'], tooltip: 'Type of defense' },
        { key: 'damageType', label: 'Damage Type', type: 'select', required: true, options: ['slashing','piercing','bludgeoning','fire','cold','lightning','thunder','acid','poison','necrotic','radiant','psychic','force'], tooltip: 'Damage type affected' }
      ],
      outputTemplate: (props: EffectProperties) => {
        const kind = String(props.defenseKind || '').toLowerCase();
        const dmg = String(props.damageType || '').toLowerCase();
        if (!kind || !dmg) return '';
        const cap = kind.charAt(0).toUpperCase() + kind.slice(1);
        return `${cap} (${dmg})`;
      }
    },

    STATIC_TEXT: {
      name: 'Static Text',
      description: 'Custom text that appears inline',
      fields: [
        { key: 'text', label: 'Text', type: 'text', required: true, placeholder: 'Enter custom text', tooltip: 'Freeform text shown inline' }
      ],
      outputTemplate: (props: EffectProperties) => props.text || ''
    },

    CONDITIONAL_EFFECT: {
      name: 'Conditional Effect',
      description: 'Effect that triggers under certain conditions',
      fields: [
        { key: 'condition', label: 'Condition', type: 'text', required: true, placeholder: 'on critical hit', tooltip: 'Trigger condition text' },
        { key: 'effect', label: 'Effect', type: 'text', required: true, placeholder: 'target catches fire', tooltip: 'What happens when the condition is met' }
      ],
      outputTemplate: (props: EffectProperties) => `${props.condition}: ${props.effect}`
    },

    // System / mechanics-related
    ARMOR_CLASS: {
      name: 'Armor Class',
      description: 'Provides AC baseline and ability-based bonuses with optional conditions',
      fields: [
        { key: 'acValue', label: 'AC Value', type: 'number', required: true, tooltip: 'Base AC before ability/caps/conditions' },
        { key: 'dexBonusCap', label: 'Dex Bonus Cap', type: 'number', placeholder: '0 = ignore; >0 = cap; negatives allowed', tooltip: 'Apply Dex modifier up to this cap (0 disables Dex)' },
        { key: 'conBonusCap', label: 'Con Bonus Cap', type: 'number', placeholder: '0 = ignore; >0 = cap; negatives allowed', tooltip: 'Apply Con modifier up to this cap (0 disables Con)' },
        { key: 'wisBonusCap', label: 'Wis Bonus Cap', type: 'number', placeholder: '0 = ignore; >0 = cap; negatives allowed', tooltip: 'Apply Wis modifier up to this cap (0 disables Wis)' },
        { key: 'chaBonusCap', label: 'Cha Bonus Cap', type: 'number', placeholder: '0 = ignore; >0 = cap; negatives allowed', tooltip: 'Apply Cha modifier up to this cap (0 disables Cha)' },
        { key: 'noArmorOnly', label: 'No Armor Only', type: 'checkbox', tooltip: 'Applies only when no armor is equipped' },
        { key: 'shieldAllowed', label: 'Shield Allowed', type: 'checkbox', tooltip: 'Whether shields are compatible with this AC' },
        { key: 'isMainArmor', label: 'Is Main Armor?', type: 'checkbox', tooltip: 'Main AC formulas compete; only the best is used' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    ATTACK_STAT: {
      name: 'Attack Stat',
      description: 'Which ability score to use for attacks',
      fields: [
        { key: 'attackStat', label: 'Attack Stat', type: 'select', required: true,
          options: ['str', 'dex', 'con', 'int', 'wis', 'cha'], tooltip: 'Ability modifier added to attack and sometimes damage' }
      ],
      outputTemplate: (props: EffectProperties = {} as EffectProperties) => {
        const stat = typeof props?.attackStat === 'string' ? props.attackStat : '';
        return stat ? `using ${stat.toUpperCase()}` : '';
      }
    },

    MAGIC_BONUS: {
      name: 'Magic Bonus',
      description: 'Enhancement bonus (e.g., +1)',
      fields: [
        { key: 'bonus', label: 'Magic Bonus', type: 'number', required: true, tooltip: 'Flat enhancement bonus' }
      ],
      outputTemplate: (props: EffectProperties) => `+${props.bonus}`
    },

    // Tools ability selector (UI-only; no auto output)
    TOOLS: {
      name: 'Tools',
      description: 'Adds ability selection (one at a time) for tool usage via right-click. Does not output by itself; include its token in template to insert the selected ability modifier value.',
      fields: [
        { key: 'defaultAttr', label: 'Default Ability', type: 'select', required: true, options: ['str','dex','con','int','wis','cha'], tooltip: 'Used when no last-used selection exists' },
        { key: 'selectedAttr', label: 'Last Used Ability (auto)', type: 'select', options: ['str','dex','con','int','wis','cha'], tooltip: 'Auto-updated by UI; optional' },
        { key: 'toolLabel', label: 'Tool Short Label', type: 'text', placeholder: "e.g., Thieves' Tools", tooltip: 'Shown in right-click menu next to ability (optional)'}
      ],
      outputTemplate: (props: EffectProperties) => {
        const selected = String((props as any)?.selectedAttr || (props as any)?.defaultAttr || 'int').toUpperCase();
        const label = (props as any)?.toolLabel ? String((props as any).toolLabel) : 'Tools';
        return `${label} (${selected})`;
      }
    },

    PROFICIENCY: {
      name: 'Proficiency',
      description: 'Presence means you add proficiency bonus',
      fields: [],
      outputTemplate: () => 'PB'
    },

    SAVE_THROW: {
      name: 'Save DC',
      description: 'Fixed DC and target ability for saving throw spells',
      fields: [
        { key: 'dc', label: 'DC', type: 'number', required: true, tooltip: 'Difficulty Class that targets must meet or beat' },
        { key: 'saveAbility', label: 'Ability', type: 'select', required: true, options: ['str', 'dex', 'con', 'int', 'wis', 'cha'], tooltip: 'Which ability the target uses for the save' }
      ],
      outputTemplate: (props: EffectProperties) => `DC ${props.dc} (${props.saveAbility?.toUpperCase()})`
    },

    // Dice roll display effect (chip appears in preview)
    D20_ROLL: {
      name: 'Dice',
      description: 'Generic dice roll placeholder for templates. Accepts any dice notation (e.g., 1d4, 2d6+3). Defaults to 1d20 if empty.',
      fields: [
        { key: 'dice', label: 'Dice', type: 'text', required: true, placeholder: '1d20', tooltip: 'Dice notation; leave 1d20 for standard checks' }
      ],
      outputTemplate: (props: EffectProperties = {} as EffectProperties) => {
        const dice = typeof props?.dice === 'string' ? props.dice.trim() : '';
        return dice || '1d20';
      }
    },

    // System-only: Great Weapon Fighting (reroll 1s and 2s on damage dice once)
    GREAT_WEAPON_FIGHTING: {
      name: 'Great Weapon Fighting',
      description: 'When rolling damage, reroll any 1s or 2s once and use the new results. Applies only if this effect is present on the current weapon/spell.',
      fields: [],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // System-only: Elemental Adept (treat 1s as 2s for chosen element damage dice)
    ELEMENTAL_ADEPT: {
      name: 'Elemental Adept',
      description: 'For damage of the chosen element, any damage die result of 1 is treated as 2. Applies after any rerolls (e.g., Great Weapon Fighting).',
      fields: [
        { key: 'element', label: 'Element', type: 'select', required: true, options: ['fire','cold','lightning','thunder','acid','poison','necrotic','radiant','psychic','force'], tooltip: 'Which damage element is affected' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // System-only: Halfling Lucky (reroll d20 result of 1; stacks)
    HALFLING_LUCKY: {
      name: 'Halfling Lucky',
      description: 'When you roll a 1 on a d20 (skill checks when passive; host-only for active spell/item), reroll the die and use the new result. Stacks add extra rerolls if the result is still 1.',
      fields: [],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // System-only: Improved Critical (custom critical threshold)
    IMPROVED_CRITICAL: {
      name: 'Improved Critical',
      description: 'Your attacks score a critical hit on a roll equal to or above the set number (2–19). Applies only to this weapon or attack-roll spell.',
      fields: [
        { key: 'critThreshold', label: 'Critical Threshold (2–19)', type: 'number', required: true, placeholder: 'e.g., 19', tooltip: 'd20 roll value that counts as a critical hit' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // System-only: Great Weapon Master (-5 to hit, +10 damage when toggled)
    GREAT_WEAPON_MASTER: {
      name: 'Great Weapon Master',
      description: 'When toggled, apply -5 to the attack roll (to-hit) and +10 damage on hit. Treated as a right-click toggle.',
      fields: [],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // System-only: Sharpshooter (-5 to hit, +10 damage when toggled)
    SHARPSHOOTER: {
      name: 'Sharpshooter',
      description: 'When toggled, apply -5 to the attack roll (to-hit) and +10 damage on hit. Treated as a right-click toggle.',
      fields: [],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // System-only: Savage Attacker (toggle per attack on attack_roll spells)
    SAVAGE_ATTACKER: {
      name: 'Savage Attacker',
      description: 'Once per turn when you hit with a weapon, you can roll the weapon’s damage dice twice and use either result. Toggle to use on this attack. Applies to the first DAMAGE chip only.',
      fields: [],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // System-only: Savage Attacks (Half-Orc) – on a critical, roll one of the weapon's damage dice one additional time and add it to the extra damage
    SAVAGE_ATTACKS: {
      name: 'Savage Attacks',
      description: 'On a critical hit, roll one of the weapon’s damage dice one additional time and add it to the critical damage. Applies to the first DAMAGE chip only.',
      fields: [],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // Charges tracking (UI effect)
    CHARGES: {
      name: 'Charges',
      description: 'Adds a charges pool that can be tracked on the character sheet. Supports fixed and level-scaling pools.',
      fields: [
        { key: 'label', label: 'Label', type: 'text', required: true, placeholder: 'Charges label', tooltip: 'Name shown on the sheet (e.g., Ki Points, Rage)' },
        { key: 'infoText', label: 'Info (tooltip)', type: 'text', placeholder: 'Shown on info icon', tooltip: 'Short note shown on hover (e.g., reset rules)' },
        { key: 'resetCondition', label: 'Reset On', type: 'select', options: ['short_rest','long_rest','custom'], tooltip: 'When charges reset (hooked to future rest actions)' },
        { key: 'sharedAcrossStack', label: 'Shared within entry', type: 'checkbox', tooltip: 'One pool for the whole inventory row even if quantity > 1' },
        { key: 'uiMode', label: 'UI Mode', type: 'select', options: ['auto','checkboxes','counter'], tooltip: 'auto = checkboxes when max ≤ 10, counter otherwise' },
        { key: 'mode', label: 'Max Mode', type: 'select', options: ['fixed','linear','multiplier','table','ability_mod','proficiency'], tooltip: 'Formula used to compute the maximum charges available' },
        { key: 'max', label: 'Max (fixed)', type: 'number', tooltip: 'Total charges when using fixed mode' },
        { key: 'baseAtLevel1', label: 'Base at level 1', type: 'number', tooltip: 'Starting charges at level 1 (linear mode)' },
        { key: 'perLevel', label: 'Add per level', type: 'number', tooltip: 'Extra charges added on each level after 1 (linear mode)' },
        { key: 'cap', label: 'Cap', type: 'number', tooltip: 'Optional maximum cap for linear or multiplier modes' },
        { key: 'multiplier', label: 'Multiplier × level', type: 'number', tooltip: 'Charges equal to multiplier times character level' },
        { key: 'steps', label: 'Step Table (JSON)', type: 'text', placeholder: '[{"level":1,"max":2},{"level":3,"max":3}]', tooltip: 'Piecewise table for max by level; supports "unlimited"' },
        { key: 'ability', label: 'Ability (for mod)', type: 'select', options: ['str','dex','con','int','wis','cha'], tooltip: 'Use this ability modifier as max (ability_mod mode)' },
        { key: 'min', label: 'Minimum (ability mode)', type: 'number', tooltip: 'Minimum value when using ability_mod mode' },
        { key: 'profMultiplier', label: 'PB Multiplier', type: 'number', tooltip: 'Multiply proficiency bonus (proficiency mode)' },
        { key: 'profBonus', label: 'PB Bonus', type: 'number', tooltip: 'Flat bonus added in proficiency mode' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // New: Advantage/Disadvantage toggle (system-only; used to influence roll mode)
    ADVANTAGE_TOGGLE: {
      name: 'Advantage Toggle',
      description: 'Provides advantage or disadvantage on attacks when toggled via right-click menu.',
      fields: [
        { key: 'menuToggleEnabled', label: 'Expose in right-click menu', type: 'checkbox', tooltip: 'If on, this can be toggled per attack in the context menu' },
        { key: 'menuToggleLabel', label: 'Menu label', type: 'text', placeholder: 'e.g., Reckless Attack', tooltip: 'Label shown in the right-click toggles panel' },
        { key: 'menuToggleChecked', label: 'Default checked', type: 'checkbox', tooltip: 'If on, this toggle starts enabled by default' },
        { key: 'advantageType', label: 'Advantage Type', type: 'select', options: ['advantage','disadvantage'], tooltip: 'Which roll state to force when checked' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // New: Per-roll check/attack bonus with toggle
    CHECK_BONUS: {
      name: 'Check Bonus',
      description: 'Adds a toggleable bonus to skills, abilities, attacks, saving throws, or initiative (e.g., Guidance, Bless, Bardic Inspiration). Ability Mod as Bonus counts minimum +1. Hidden in template; applies at roll time.',
      fields: [
        { key: 'appliesTo', label: 'Applies To', type: 'select', required: true, options: ['skill','ability','attack','savingThrow','initiative','tool'], tooltip: 'Choose one or more roll types this bonus can apply to (multi-select supported)' },
        { key: 'dice', label: 'Dice (optional)', type: 'text', placeholder: 'e.g., 1d4', tooltip: 'Dice notation to roll and add to the bonus (optional)' },
        { key: 'flat', label: 'Flat Bonus (optional)', type: 'number', placeholder: 'e.g., 2', tooltip: 'Non-negative flat bonus to add (optional)' },
        { key: 'abilityMod', label: 'Ability Mod as Bonus', type: 'select', options: ['str','dex','con','int','wis','cha'], tooltip: 'Adds the selected ability\'s modifier to the roll as a bonus (minimum +1, even if negative)' },
        // Optional: restrict to specific skill keys when appliesTo includes 'skill'
        { key: 'skills', label: 'Only Skills (optional)', type: 'select', required: false, options: [
          'acrobatics','animal_handling','arcana','athletics','deception','history','insight','intimidation','investigation','medicine','nature','perception','performance','persuasion','religion','sleight_of_hand','stealth','survival'
        ], tooltip: 'If set, applies only to these skills. Leave empty to apply to all skills.' }
      ],
      outputTemplate: () => '',
      isSystemEffect: true
    },

    // New: Add Child Entity (system orchestrated)
    ADD_CHILD_ENTITY: {
      name: 'Add Child Entity',
      description: 'Grants a spell/ability or an item while conditions hold (min level, equipped).',
      fields: [
        { key: 'target', label: 'Target', type: 'select', required: true, options: ['SPELL','ITEM'], tooltip: 'What to grant' },
        { key: 'id', label: 'Suggested ID', type: 'text', placeholder: 'fire_bolt or club', tooltip: 'Catalog id_suggestion (SPELL) or item_id_suggestion (ITEM)' },
        { key: 'whileEquipped', label: 'While Equipped (items only)', type: 'checkbox', tooltip: 'If on, grant only while the parent item is equipped' },
        { key: 'minLevel', label: 'Min Level', type: 'number', tooltip: 'Grant becomes active at this level or higher' },
        { key: 'quantity', label: 'Quantity (items only)', type: 'number', tooltip: 'Only for item targets' },
        { key: 'uniqueKey', label: 'Unique Key (optional)', type: 'text', tooltip: 'Override dedupe key; default is target:id' },
        { key: 'inline', label: 'Inline JSON (optional)', type: 'text', tooltip: 'JSON for inline definition when no catalog id exists' }
      ],
      outputTemplate: (props: EffectProperties) => {
        const tgt = (props as any)?.target || '';
        const id = (props as any)?.id || '';
        const lvl = (props as any)?.minLevel != null ? ` @ L${(props as any).minLevel}` : '';
        const cond = (props as any)?.whileEquipped ? ' (equipped)' : '';
        return `Grant ${tgt}${id ? ':' + id : ''}${lvl}${cond}`;
      },
      isSystemEffect: true
    }
    ,
    // New: Jack of All Trades (system-only)
    JACK_OF_ALL_TRADES: {
      name: 'Jack of All Trades',
      description: 'Add half proficiency bonus (rounded down) to all non-proficient skill checks. Does not stack.',
      fields: [],
      outputTemplate: () => '',
      isSystemEffect: true
    }
    ,
    // New: Add Child Effect (system orchestrated)
    ADD_CHILD_EFFECT: {
      name: 'Add Child Effect',
      description: 'Attaches an effect to matching items/spells based on tags while conditions hold (min level, equipped).',
      fields: [
        { key: 'target', label: 'Target', type: 'select', required: true, options: ['ITEM','SPELL','BOTH'], tooltip: 'Where to attach the effect' },
        { key: 'whileEquipped', label: 'While Equipped (item parents only)', type: 'checkbox', tooltip: 'If on, attach only while the parent item is equipped' },
        { key: 'minLevel', label: 'Min Level', type: 'number', tooltip: 'Attach becomes active at this level or higher' },
        // Match spec
        { key: 'match.anyOf', label: 'Match: Any Of (tags)', type: 'text', placeholder: 'comma-separated e.g., melee_wep, two_handed_wep', tooltip: 'Normalize to snake_case; match passes if any tag is present' },
        { key: 'match.allOf', label: 'Match: All Of (tags)', type: 'text', placeholder: 'comma-separated', tooltip: 'All tags must be present' },
        { key: 'match.noneOf', label: 'Match: None Of (tags)', type: 'text', placeholder: 'comma-separated', tooltip: 'None of these tags may be present' },
        // Child effect blueprint (shallow editor—advanced users may edit via JSON elsewhere)
        { key: 'child.type', label: 'Child Effect Type', type: 'select', required: true, options: ['DAMAGE','HEALING','BUFF_STAT','CONDITION','DEFENSE','ARMOR_CLASS','ATTACK_STAT','MAGIC_BONUS','PROFICIENCY','SAVE_THROW','STATIC_TEXT','CONDITIONAL_EFFECT','D20_ROLL','HALFLING_LUCKY','IMPROVED_CRITICAL','GREAT_WEAPON_MASTER','SHARPSHOOTER','SAVAGE_ATTACKER','SAVAGE_ATTACKS','CHARGES','CHECK_BONUS','GREAT_WEAPON_FIGHTING','ELEMENTAL_ADEPT','ADVANTAGE_TOGGLE','JACK_OF_ALL_TRADES'].filter(t => t !== 'ADD_CHILD_ENTITY' && t !== 'ADD_CHILD_EFFECT'), tooltip: 'Effect to attach' },
        { key: 'child.properties', label: 'Child Properties (JSON)', type: 'text', placeholder: '{"dice":"+2"}', tooltip: 'JSON of effect properties' },
        { key: 'child.id', label: 'Child Effect ID (optional)', type: 'text', placeholder: 'auto-generated if empty', tooltip: 'Custom id to help with templates (optional)' },
        { key: 'child.isSystemEffect', label: 'Child Hidden (system)', type: 'checkbox', tooltip: 'Mark as system/hidden in preview' },
        { key: 'uniqueKey', label: 'Unique Key (optional)', type: 'text', tooltip: 'Override dedupe key; default is based on child.type+properties' }
      ],
      outputTemplate: (props: EffectProperties) => {
        const tgt = (props as any)?.target || '';
        const lvl = (props as any)?.minLevel != null ? ` @ L${(props as any).minLevel}` : '';
        return `Attach child effect → ${tgt}${lvl}`;
      },
      isSystemEffect: true
    }
  };

  // New: Jack of All Trades
  private readonly jackOfAllTradesDef: EffectDefinition = {
    name: 'Jack of All Trades',
    description: 'Add half proficiency bonus (rounded down) to all non-proficient skill checks. Does not stack.',
    fields: [],
    outputTemplate: () => '',
    isSystemEffect: true
  };

  getEffectDefinition(type: EffectType): EffectDefinition {
    const def = this.effectDefinitions[type];
    try {
      if (type === 'ATTACK_STAT') {
        const f = Array.isArray(def?.fields) ? def.fields.find(x => x?.key === 'attackStat') : undefined;
        console.log('[ATTACK_STAT_DEBUG][EffectDefinitionsService.getEffectDefinition] options=', Array.isArray(f?.options) ? f?.options : f);
      }
    } catch {}
    if (!def) {
      // Fallback to a safe definition to prevent runtime crashes
      return { name: 'Unknown', description: 'Unknown effect', fields: [], outputTemplate: () => '', isSystemEffect: true };
    }
    return def;
  }

  getAllEffectDefinitions(): Record<EffectType, EffectDefinition> {
    return this.effectDefinitions;
  }

  getAvailableEffectTypes(): EffectType[] {
    return (Object.keys(this.effectDefinitions) as EffectType[]);
  }

  getCombatEffectTypes(): EffectType[] {
    return this.getAvailableEffectTypes().filter(type => 
      !this.effectDefinitions[type].isSystemEffect
    );
  }

  getSystemEffectTypes(): EffectType[] {
    return this.getAvailableEffectTypes().filter(type => 
      this.effectDefinitions[type].isSystemEffect
    );
  }
}

// Helper function moved outside the class
function getDamageFlavorText(damageType: string): string {
  const flavorMap: Record<string, string> = {
    'fire': 'fire',
    'cold': 'cold',
    'lightning': 'lightning',
    'thunder': 'thunder',
    'acid': 'acid',
    'poison': 'poison',
    'necrotic': 'necrotic',
    'radiant': 'radiant',
    'psychic': 'psychic',
    'force': 'force',
    'slashing': 'slashing',
    'piercing': 'piercing',
    'bludgeoning': 'bludgeoning'
  };
  
  return flavorMap[damageType] || (damageType ? damageType.toLowerCase() : '');
} 