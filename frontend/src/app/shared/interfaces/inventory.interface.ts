export interface ItemProperties {
  // Common
  effects: any;
  attunement_required?: boolean;
  magic_bonus?: number;
  /**
   * Optional explicit tags for items (snake_case). Inferred tags are computed at runtime.
   */
  tags?: string[];

  // WEAPON
  damage_dice?: string;
  damage_type?: string;
  weapon_category?: string;
  range_type?: "MELEE" | "RANGED";
  range_increment?: string;
  special_tags?: string[];

  
  attack_stat?: 'str' | 'dex' | 'con' | 'int' | 'wis' | 'cha';

  // ARMOR / SHIELD
  armor_class_value?: number;
  armor_type?: string;
  max_dex_bonus?: number | "NO_LIMIT";
  stealth_disadvantage?: boolean;
  strength_requirement?: number;

  // CONSUMABLE
  effect_description_brief?: string; // Важно для отображения
  effect_details?: ItemEffect[];

  // ACCESSORY
  effects_list?: string[];

  // CURRENCY
  currency_type?: "gold" | "silver" | "copper" | string;

  utility_description?: string;
  is_quest_item?: boolean;
}

export interface ItemEffect {
  type?: "HEAL" | "BUFF_STAT" | "GRANT_EFFECT" | "DAMAGE";
  heal_amount?: string;
  stat_buffed?: string;
  buff_value?: number | string;
  buff_duration_rounds?: number | string;
  effect_granted?: string;
  damage_amount?: string;
  description?: string;
  damage_type_inflicted?: string;
}

export interface CalculatedBonuses {
  statsBonuses: {[key: string]: number};
  armorClass: number;
}

export interface InventoryItem {
  item_id_suggestion: string;
  name: string;
  quantity: number;
  type: 'WEAPON' | 'ARMOR' | 'CONSUMABLE' | 'MISC_ITEM' | 'OTHER' | 'SHIELD' | 'ACCESSORY' | 'AMMUNITION';
  description?: string;
  properties?: ItemProperties;
  template?: string;
  equipped?: boolean; // optional; treat missing as equipped
  equippedAt?: number; // UI-only: timestamp when equipped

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
