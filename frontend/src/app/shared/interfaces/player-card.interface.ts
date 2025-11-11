import { InventoryItem } from './inventory.interface';
import { Spell } from './spell.interface';

export interface PlayCardAbilities {
    str: number,
    dex: number,
    con: number,
    int: number,
    wis: number,
    cha: number
}

export interface PlayerCardSkill {
  proficient: boolean;
  doubleprof?: boolean;
}

export interface PlayerCardSavingThrow {
  proficient: boolean;
  doubleprof?: boolean;
}

export interface PlayerCardSavingThrows {
  str: PlayerCardSavingThrow;
  dex: PlayerCardSavingThrow;
  con: PlayerCardSavingThrow;
  int: PlayerCardSavingThrow;
  wis: PlayerCardSavingThrow;
  cha: PlayerCardSavingThrow;
}

export interface PlayerCardSkills {
  acrobatics: PlayerCardSkill;
  animal_handling: PlayerCardSkill;
  arcana: PlayerCardSkill;
  athletics: PlayerCardSkill;
  deception: PlayerCardSkill;
  history: PlayerCardSkill;
  insight: PlayerCardSkill;
  intimidation: PlayerCardSkill;
  investigation: PlayerCardSkill;
  medicine: PlayerCardSkill;
  nature: PlayerCardSkill;
  perception: PlayerCardSkill;
  performance: PlayerCardSkill;
  persuasion: PlayerCardSkill;
  religion: PlayerCardSkill;
  sleight_of_hand: PlayerCardSkill;
  stealth: PlayerCardSkill;
  survival: PlayerCardSkill;
}

export type DefenseKind = 'neutral' | 'vulnerable' | 'resistant' | 'immune';

export interface PlayerCard {
  hp: {
    current: number,
    maximum: number,
  },
  tempHP: number,
  hpLog?: string;
  currency: number,
  currencyLog?: string;
  chargesLog?: string;
  consumablesLog?: string;
  /** Derived, serialized-only overview of charges pools for simplified editing */
  chargesOverview?: Array<{ id: string; effectId: string; used: number; max: number }>;
  name: string;
  race: string;
  class: string;
  background: string;
  level: number;
  exp: number;
  expLog?: string;
  /** Timestamp (ms) of the most recent local edit on this client */
  lastLocalEditAt?: number;
  loot: InventoryItem[];
  spells: Spell[];
  abilities: PlayCardAbilities;
  skills: PlayerCardSkills;
  savingThrows?: PlayerCardSavingThrows;
  /** Manual defenses set on the sheet; derived defenses from items/spells are computed separately */
  defensesManual?: { [damageType: string]: DefenseKind };
  /** Keys of derived children suppressed by the user (stay hidden until parent re-equipped) */
  suppressedDerivedKeys?: string[];
  isUpdated: boolean
}
