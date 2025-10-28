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

  // Level: prefer top-level, fallback to properties.level, then remove from properties to avoid duplication
  if (typeof n.level !== 'number' && typeof n?.properties?.level === 'number') {
    n.level = n.properties.level;
    if (n.properties && typeof n.properties === 'object') delete n.properties.level;
  }
  if (typeof n.level !== 'number') {
    try { console.log('[Normalize][Spell] level non-number -> default 0', { incomingType: typeof (raw?.level), propsType: typeof (raw?.properties?.level) }); } catch {}
    n.level = 0;
  } else {
    try { console.log('[Normalize][Spell] level retained', { level: n.level }); } catch {}
  }

  // isPassive: prefer top-level, fallback to properties.isPassive, then remove
  if (typeof n.isPassive !== 'boolean' && typeof n?.properties?.isPassive === 'boolean') {
    n.isPassive = n.properties.isPassive;
    if (n.properties && typeof n.properties === 'object') delete n.properties.isPassive;
  }
  if (typeof n.isPassive !== 'boolean') n.isPassive = true;

  // castType: prefer top-level, fallback to properties.castType, then remove; omit for passive spells
  const castTypeFromProps = (typeof n?.properties?.castType === 'string') ? n.properties.castType : undefined;
  if (typeof n.castType !== 'string' && castTypeFromProps) {
    n.castType = castTypeFromProps;
    if (n.properties && typeof n.properties === 'object') delete n.properties.castType;
  }
  if (n.isPassive) delete n.castType;

  // Effects: prefer top-level, fallback to properties.effects, then remove from properties
  const effectsTop = Array.isArray(n.effects) ? n.effects : [];
  const effectsProps = Array.isArray(n?.properties?.effects) ? n.properties.effects : [];
  if (effectsTop.length) {
    n.effects = effectsTop;
  } else if (effectsProps.length) {
    n.effects = effectsProps;
    if (n.properties && typeof n.properties === 'object') delete n.properties.effects;
  } else {
    n.effects = [];
  }

  // Tags: prefer top-level, fallback to properties.tags, then remove from properties
  if (!Array.isArray(n.tags)) {
    const pt = Array.isArray(n?.properties?.tags) ? n.properties.tags : [];
    if (pt && pt.length) {
      n.tags = pt;
      if (n.properties && typeof n.properties === 'object') delete n.properties.tags;
    }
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
