export type EffectiveTaggableItem = {
  type?: string;
  properties?: {
    tags?: string[];
    special_tags?: string[];
    range_type?: 'MELEE' | 'RANGED';
    weapon_category?: string;
    attack_stat?: 'str' | 'dex' | 'con' | 'int' | 'wis' | 'cha';
    effects?: any[];
  };
  effects?: any[]; // allow top-level effects fallback (editor format)
};

export type EffectiveTaggableSpell = {
  type?: 'SPELL' | 'ABILITY' | string;
  tags?: string[];
  template?: string;
  effects?: any[];
};

function normalizeTag(tag: string): string | null {
  if (typeof tag !== 'string') return null;
  const t = tag.trim().toLowerCase().replace(/[^a-z0-9_]/g, '_');
  return t || null;
}

function add(set: Set<string>, tag?: string | null) {
  if (!tag) return;
  set.add(tag);
}

// Canonicalize common damage type names to consistent tags
function canonicalDamageTag(raw: any): string | null {
  if (typeof raw !== 'string') return null;
  const t = raw.trim().toLowerCase();
  if (!t) return null;
  const map: { [k: string]: string } = {
    fire: 'fire',
    flame: 'fire',
    burning: 'fire',
    cold: 'cold',
    frost: 'cold',
    ice: 'cold',
    lightning: 'lightning',
    shock: 'lightning',
    thunder: 'thunder',
    sound: 'thunder',
    acid: 'acid',
    poison: 'poison',
    necrotic: 'necrotic',
    radiant: 'radiant',
    psychic: 'psychic',
    force: 'force'
  };
  const key = t.replace(/[^a-z]/g, '');
  return map[key] || null;
}

export function inferItemTags(item: EffectiveTaggableItem): string[] {
  const out = new Set<string>();
  const explicit = Array.isArray(item?.properties?.tags) ? item.properties!.tags! : [];
  for (const t of explicit) add(out, normalizeTag(t));

  // General type tags
  const type = String(item?.type || '').toUpperCase();
  if (type === 'WEAPON') add(out, 'weapon');
  if (type === 'ARMOR' || type === 'SHIELD') add(out, 'armor');

  // Range-based
  const rt = item?.properties?.range_type;
  if (rt === 'MELEE') add(out, 'melee_wep');
  if (rt === 'RANGED') add(out, 'ranged_wep');

  // Attack stat
  const atk = item?.properties?.attack_stat;
  if (atk === 'dex') add(out, 'dex');
  if (atk === 'str') add(out, 'str');
  // Fallback via effects (editor/new system)
  const effects = Array.isArray(item?.effects) ? item.effects! : (Array.isArray(item?.properties?.effects) ? item!.properties!.effects! : []);
  const atkEff = effects.find(e => String(e?.type).toUpperCase() === 'ATTACK_STAT');
  const effAtk = atkEff?.properties?.attackStat;
  if (effAtk === 'dex') add(out, 'dex');
  if (effAtk === 'str') add(out, 'str');

  // Weapon features via special_tags (stub today)
  const special = Array.isArray(item?.properties?.special_tags) ? item!.properties!.special_tags! : [];
  const specialsNorm = special.map(normalizeTag).filter(Boolean) as string[];
  if (specialsNorm.includes('two_handed')) add(out, 'two_handed_wep');
  if (specialsNorm.includes('versatile')) add(out, 'vers_wep');
  if (specialsNorm.includes('light')) add(out, 'light_wep');
  if (specialsNorm.includes('one_handed')) add(out, 'one_handed_wep');

  return Array.from(out);
}

export function inferSpellTags(spell: EffectiveTaggableSpell): string[] {
  const out = new Set<string>();
  // explicit
  for (const t of Array.isArray(spell?.tags) ? spell.tags! : []) add(out, normalizeTag(t));

  // type
  if (spell?.type === 'SPELL') add(out, 'spell');

  const effects = Array.isArray(spell?.effects) ? spell.effects! : [];
  const hasHealing = effects.some(e => String(e?.type).toUpperCase() === 'HEALING');
  if (hasHealing) add(out, 'healing_sp');

  const hasAttack = effects.some(e => String(e?.type).toUpperCase() === 'ATTACK_STAT');
  if (hasAttack) add(out, 'spell_has_hit');

  const hasSave = effects.some(e => String(e?.type).toUpperCase() === 'SAVE_THROW');
  if (hasSave) add(out, 'spell_has_save');

  // Damage-type tags (e.g., fire, cold, lightning): derive from DAMAGE effects
  effects
    .filter(e => String(e?.type).toUpperCase() === 'DAMAGE')
    .forEach(e => {
      const rawType = (e?.properties?.damageType ?? e?.properties?.damage_type);
      const canonical = canonicalDamageTag(rawType);
      if (canonical) add(out, canonical);
    });

  // Fallback to template heuristics for legacy content
  const tpl = String(spell?.template || '');
  if (!hasAttack && /\{\{\s*d20_roll\s*\}\}/i.test(tpl)) add(out, 'spell_has_hit');
  if (!hasSave && /\{\{\s*save_dc\s*\}\}/i.test(tpl)) add(out, 'spell_has_save');

  return Array.from(out);
}

export function effectiveItemTags(item: EffectiveTaggableItem): string[] {
  return inferItemTags(item);
}

export function effectiveSpellTags(spell: EffectiveTaggableSpell): string[] {
  return inferSpellTags(spell);
}


