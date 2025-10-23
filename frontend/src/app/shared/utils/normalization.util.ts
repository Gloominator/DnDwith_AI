import { Effect, ItemWithEffects } from '../interfaces/effects.interface';
import { Spell, SpellCastType } from '../interfaces/spell.interface';

type DbItemShape = {
  itemIdSuggestion: string;
  name: string;
  type: string;
  description?: string;
  template?: string;
  properties: {
    effects?: Effect[];
    tags?: string[];
    level?: number;
    isPassive?: boolean;
    castType?: SpellCastType;
    [k: string]: any;
  };
  [k: string]: any;
};

export function normalizeSpellForRuntime(raw: any): Spell {
  const n: any = { ...(raw || {}) };
  // Ensure runtime fields present
  n.id_suggestion = String(n.id_suggestion || n.itemIdSuggestion || n.item_id_suggestion || '');
  n.level = typeof n.level === 'number' ? n.level : (typeof n?.properties?.level === 'number' ? n.properties.level : 0);
  n.isPassive = typeof n.isPassive === 'boolean' ? n.isPassive : (typeof n?.properties?.isPassive === 'boolean' ? n.properties.isPassive : true);
  const castType = (typeof n.castType === 'string') ? n.castType : (typeof n?.properties?.castType === 'string' ? n.properties.castType : undefined);
  if (n.isPassive) delete n.castType; else if (castType) n.castType = castType;
  // Effects: prefer top-level, fallback to properties.effects
  const effectsTop = Array.isArray(n.effects) ? n.effects : [];
  const effectsProps = Array.isArray(n?.properties?.effects) ? n.properties.effects : [];
  n.effects = effectsTop.length ? effectsTop : effectsProps;
  // Tags: prefer top-level, fallback to properties.tags
  if (!Array.isArray(n.tags)) {
    const pt = Array.isArray(n?.properties?.tags) ? n.properties.tags : [];
    if (pt && pt.length) n.tags = pt;
  }
  return n as Spell;
}

export function spellToDbItemShape(spell: Spell): DbItemShape {
  const topTags: string[] = Array.isArray((spell as any)?.tags) ? ((spell as any).tags as string[]) : [];
  const propTags: string[] = Array.isArray((spell as any)?.properties?.tags) ? ((spell as any).properties!.tags as string[]) : [];
  const tags = (topTags && topTags.length ? topTags : propTags) || [];
  const effects = Array.isArray(spell.effects) ? spell.effects : (Array.isArray((spell as any)?.properties?.effects) ? (spell as any).properties.effects as Effect[] : []);
  return {
    itemIdSuggestion: String((spell as any)?.itemIdSuggestion || (spell as any)?.item_id_suggestion || spell.id_suggestion),
    name: spell.name,
    type: spell.type,
    description: spell.description,
    template: spell.template,
    properties: {
      level: spell.level,
      isPassive: spell.isPassive,
      castType: spell.isPassive ? undefined : (spell.castType as any),
      effects,
      tags
    }
  };
}

export function normalizeItemWithEffectsForRuntime(item: any): ItemWithEffects {
  const n: any = { ...(item || {}) };
  if (!n.properties || typeof n.properties !== 'object') n.properties = { effects: [] };
  if (!Array.isArray(n.properties.effects)) n.properties.effects = [];
  return n as ItemWithEffects;
}
