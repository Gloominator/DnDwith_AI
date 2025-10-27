export interface Effect {
  id: string;
  name: string;
  type: EffectType;
  description?: string;
  properties: EffectProperties;
  isSystemEffect?: boolean; // For effects like AC that don't appear in preview (weapon effects now do appear)
  order: number; // For ordering in the list
  /**
   * Runtime-only metadata for system-attached child effects.
   * Similar to entity-level grantedBy, but scoped to an individual effect instance within an item/spell.
   */
  grantedBy?: {
    isDerivedEffect: boolean;
    key: string;
    parents: Array<{ kind: 'ITEM' | 'SPELL'; id: string }>;
    /** If true, user edited this derived effect; keep user changes on recompute */
    userEdited?: boolean;
  };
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
  | 'SHAPESHIFT'
  // Toggle gate for passive spells/abilities
  | 'TOGGLEABLE'
  // Tools effect (ability selection via right-click; no auto output)
  | 'TOOLS'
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
  // New: menu-toggleable advantage/disadvantage provider for attacks
  | 'ADVANTAGE_TOGGLE'
  // New: grant child effect to matching items/spells
  | 'ADD_CHILD_EFFECT'
  // New: grant child entity (spell/item)
  | 'ADD_CHILD_ENTITY'
  // New: Jack of All Trades (half PB to non-proficient skills)
  | 'JACK_OF_ALL_TRADES';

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

// --- New: ADD_CHILD_EFFECT effect properties ---
export type AddChildEffectTarget = 'SPELL' | 'ITEM' | 'BOTH';

export interface AddChildEffectMatchSpec {
  anyOf?: string[];
  allOf?: string[];
  noneOf?: string[];
}

export interface AddChildEffectChildSpec {
  type: EffectType;
  properties?: Record<string, any>;
  id?: string;
  isSystemEffect?: boolean;
}

export interface AddChildEffectProperties {
  target: AddChildEffectTarget;
  /** Parent must be equipped if an item (default true). Ignored for spell parents. */
  whileEquipped?: boolean;
  /** Lower bound for when this grant becomes active. */
  minLevel?: number;
  /** Tag matching rules against target entity's _effectiveTags */
  match: AddChildEffectMatchSpec;
  /** Effect blueprint to attach to matching entities */
  child: AddChildEffectChildSpec;
  /** Optional explicit dedupe key (per-entity); default is hash(child.type+properties) */
  uniqueKey?: string;
}