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
  | 'CHECK_BONUS'
  // New: grant child entity (spell/item)
  | 'ADD_CHILD_ENTITY';

export interface ItemWithEffects {
  id_suggestion: string;
  name: string;
  type: string;
  description: string;
  quantity?: number;
  effects: Effect[];
  template: string; // Template for preview generation
  /** Optional explicit tags for items (snake_case) */
  tags?: string[];
}

export interface SpellWithEffects {
  id_suggestion: string;
  name: string;
  type: 'SPELL' | 'ABILITY';
  description: string;
  effects: Effect[];
  template: string; // Template for preview generation
  /** Optional explicit tags for spells/abilities (snake_case) */
  tags?: string[];
} 

// --- New: ADD_CHILD_ENTITY effect properties ---
export type AddChildEntityTarget = 'SPELL' | 'ITEM';

export interface AddChildEntityProperties {
  target: AddChildEntityTarget;
  /** Suggested id of the child (preferred). For spells uses `id_suggestion`, for items uses `item_id_suggestion`. */
  id?: string;
  /** Numeric database id of the child (preferred when available). */
  dbId?: number;
  /** Inline fallback definition when catalog lookup is unavailable. */
  inline?: any;
  /** If true (default for item parents), grant only while the parent item is equipped. Ignored for spell parents. */
  whileEquipped?: boolean;
  /** Lower bound for when this grant becomes active. */
  minLevel?: number;
  /** Quantity for item children (default 1). */
  quantity?: number;
  /** Optional explicit dedupe key for the derived child. Defaults to `${target}:${id}` or a hash of `inline`. */
  uniqueKey?: string;
}