import { Effect } from './effects.interface';

export type SpellCastType = 'utility' | 'attack_roll' | 'save_throw';

/**
 * Unified effect-based spell model used by the new system.
 * - Spells render via `template` with placeholders that match `effects` ids
 * - Effects are modular; scaling will be embedded in DAMAGE/HEALING (added in step 2)
 * - Passive spells set `isPassive = true` and omit `castType`
 */
export interface Spell {
  id_suggestion: string;
  name: string;
  type: 'SPELL' | 'ABILITY';
  description: string;

  /** Base spell level (0 for cantrips). Used as the default cast level. */
  level: number;

  /** If true, no cast UI should be shown. */
  isPassive: boolean;

  /** Casting classification for UI; omit when isPassive is true. */
  castType?: SpellCastType;

  /** Template string with placeholders like {{name}}, {{d20_roll}}, {{proficiency}}, {{attack_stat}}, {{save_dc}}, {{damage_*}} */
  template: string;

  /** List of modular effects; effect ids must match placeholders used in the template. */
  effects: Effect[];

  /** Optional explicit tags for spells/abilities (snake_case) */
  tags?: string[];

  /** Optional persisted container for DB-unified shape (mirrors items) */
  properties?: {
    tags?: string[];
    effects?: Effect[];
    level?: number;
    isPassive?: boolean;
    castType?: SpellCastType;
  };

  /** When false, do not consider this spell's isMainArmor ARMOR_CLASS effects for AC. Default true. */
  armorAsMainEquipped?: boolean;
  /** UI-only: timestamp when armorAsMainEquipped was last turned on. */
  armorAsMainEquippedAt?: number;

  /** If true (default for passive), include this spell's DEFENSE effects in sheet aggregation */
  defensesEquipped?: boolean;
  /** UI-only: timestamp when defensesEquipped was last turned on. */
  defensesEquippedAt?: number;

  /** If present (via TOGGLEABLE effect), whether this spell is currently active (pill). Default true. */
  isActive?: boolean;
  /** UI-only: timestamp when active was last turned on. */
  activeAt?: number;

  /** Runtime-only metadata for system-spawned children. Manual copies typically omit this. */
  grantedBy?: {
    isDerived: boolean;
    key: string;
    parents: Array<{ kind: 'ITEM' | 'SPELL'; id: string }>;
    dbId?: number;
    suggestionId?: string;
    /** If true, the user manually edited this derived entry; skip DB upgrades */
    userEdited?: boolean;
  };
} 