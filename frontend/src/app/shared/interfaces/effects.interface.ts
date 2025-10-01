export interface Effect {
  id: string;
  name: string;
  type: EffectType;
  description?: string;
  properties: EffectProperties;
  isSystemEffect?: boolean; // For effects like AC that don't appear in preview (weapon effects now do appear)
  order: number; // For ordering in the list
}

export interface EffectProperties {
  [key: string]: any;
}

export interface EffectDefinition {
  name: string;
  description: string;
  fields: EffectField[];
  outputTemplate: (props: EffectProperties) => string;
  isSystemEffect?: boolean;
}

export interface EffectField {
  key: string;
  label: string;
  type: 'text' | 'number' | 'select' | 'checkbox';
  options?: string[];
  required?: boolean;
  placeholder?: string;
  tooltip?: string;
}

export type EffectType = 
  // Combat Effects
  | 'DAMAGE'
  | 'HEALING' 
  | 'GREAT_WEAPON_FIGHTING'
  | 'ELEMENTAL_ADEPT'
  | 'BUFF_STAT'
  | 'SET_ABILITY_SCORE'
  | 'CONDITION'
  | 'DEFENSE'
  // System Effects (don't appear in preview)
  | 'ARMOR_CLASS'
  | 'ATTACK_STAT'
  | 'MAGIC_BONUS'
  // New generic proficiency and save throw for spells/items
  | 'PROFICIENCY'
  | 'SAVE_THROW'
  // Future expandable effects
  | 'STATIC_TEXT'
  | 'CONDITIONAL_EFFECT'
  // Dice roll effect for templates
  | 'D20_ROLL'
  // Racial/feat-like mechanics
  | 'HALFLING_LUCKY'
  // Critical mechanics
  | 'IMPROVED_CRITICAL'
  // New power-shot style feats
  | 'GREAT_WEAPON_MASTER'
  | 'SHARPSHOOTER'
  // New: Savage Attacker (system-only, toggleable per attack on spells)
  | 'SAVAGE_ATTACKER'
  // New: Savage Attacks (Half-Orc crit extra die)
  | 'SAVAGE_ATTACKS'
  // Charges tracking (system-like UI effect)
  | 'CHARGES'
  // New: generic bonus to checks/attacks
  | 'CHECK_BONUS';

export interface ItemWithEffects {
  id_suggestion: string;
  name: string;
  type: string;
  description: string;
  quantity?: number;
  effects: Effect[];
  template: string; // Template for preview generation
}

export interface SpellWithEffects {
  id_suggestion: string;
  name: string;
  type: 'SPELL' | 'ABILITY';
  description: string;
  effects: Effect[];
  template: string; // Template for preview generation
} 