import { Injectable, signal, WritableSignal, computed, inject } from '@angular/core';
import { PlayerCard } from '../shared/interfaces/player-card.interface';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { InventoryItem } from '../shared/interfaces/inventory.interface';
import { AdventureSummary } from '../shared/interfaces/sammery';
import { MechanicsService } from '../api/mechanics.service';
import { take } from 'rxjs/operators';

@Injectable({
  providedIn: 'root'
})
export class PlayerCardStateService {
  private readonly playerCardState: WritableSignal<PlayerCard | null> = signal(null);
  public readonly playerCard$ = this.playerCardState.asReadonly();
  private readonly campaignSummaryState: WritableSignal<AdventureSummary | null> = signal(null);
  public readonly campaignSummary$ = this.campaignSummaryState.asReadonly();
  public readonly abilityModifiers$ = computed(() => {
    const card = this.playerCardState();
    if (!card) return {};
    const modifiers: { [key: string]: number } = {};
    for (const key in card.abilities) {
      const value = card.abilities[key as keyof typeof card.abilities];
      modifiers[key] = Math.floor((value - 10) / 2);
    }
    return modifiers;
  });
  public readonly serverMechanics$: WritableSignal<{ abilityModifiers: { [k: string]: number }; proficiencyBonus: number; maxSlotLevel: number; armorClass: number } | null> = signal(null);

  // Aggregated defenses from manual + equipped items + equipped passive spells
  public readonly defenses$ = computed(() => {
    const card = this.playerCardState();
    if (!card) return {} as { [damageType: string]: 'neutral' | 'vulnerable' | 'resistant' | 'immune' };

    const manual = (card as any).defensesManual || {};
    const result: { [damageType: string]: 'neutral' | 'vulnerable' | 'resistant' | 'immune' } = { ...manual };

    // Helper that merges a single (kind, type) into result with precedence
    const merge = (kind: string, dmg: string) => {
      if (!dmg || !kind) return;
      const k = String(kind).toLowerCase();
      const t = String(dmg).toLowerCase();
      const prev = result[t] || 'neutral';
      // Precedence rules: immune overrides all; resistant and vulnerable cancel -> neutral; otherwise last one wins according to logic
      if (k === 'immune') { result[t] = 'immune'; return; }
      if (prev === 'immune') { return; }
      if (k === 'resistant' && prev === 'vulnerable') { result[t] = 'neutral'; return; }
      if (k === 'vulnerable' && prev === 'resistant') { result[t] = 'neutral'; return; }
      if (k === 'resistant' || k === 'vulnerable') { result[t] = k as any; return; }
    };

    // Equipped items (equipped !== false)
    const items = Array.isArray(card.loot) ? card.loot : [];
    for (const it of items as any[]) {
      const equipped = (it?.equipped !== false);
      const effects = it?.properties?.effects;
      if (!equipped || !Array.isArray(effects)) continue;
      for (const e of effects) {
        if (!e || typeof e !== 'object') continue;
        if (String(e.type) !== 'DEFENSE') continue;
        const kind = e?.properties?.defenseKind;
        const dmg = e?.properties?.damageType;
        merge(kind, dmg);
      }
    }

    // Passive spells marked equipped for defenses
    const spells = Array.isArray(card.spells) ? card.spells : [];
    for (const sp of spells as any[]) {
      const isPassive = !!sp?.isPassive;
      const equipped = sp?.defensesEquipped !== false; // default true for passive
      if (!isPassive || !equipped) continue;
      const effects = Array.isArray(sp?.effects) ? sp.effects : [];
      for (const e of effects) {
        if (!e || typeof e !== 'object') continue;
        if (String(e.type) !== 'DEFENSE') continue;
        const kind = e?.properties?.defenseKind;
        const dmg = e?.properties?.damageType;
        merge(kind, dmg);
      }
    }

    return result;
  });

  private mechanics = inject(MechanicsService);
  constructor(private sessionStorageService: SessionStorageService) {
    this.loadFromSession();
  }


  private loadFromSession(): void {
    const storedCard = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);

    if (storedCard) {
      try {
        const parsedCard = JSON.parse(storedCard);
        console.log('[State] loadFromSession: parsed HERO from session', { lootLen: Array.isArray(parsedCard?.loot) ? parsedCard.loot.length : 'n/a' });
        // One-time, idempotent spell normalization to new model
        if (parsedCard && Array.isArray(parsedCard.spells)) {
          parsedCard.spells = parsedCard.spells.map((s: any) => {
            if (!s || typeof s !== 'object') return s;
            const normalized: any = { ...s };
            // Ensure required new fields
            if (typeof normalized.level !== 'number') normalized.level = 0;
            if (typeof normalized.isPassive !== 'boolean') normalized.isPassive = true;
            if (normalized.isPassive) delete normalized.castType;
            // Ensure effects is a flat array
            if (!Array.isArray(normalized.effects)) {
              // Some legacy forms nested under properties.effects
              const propsEffects = normalized?.properties?.effects;
              normalized.effects = Array.isArray(propsEffects) ? propsEffects : [];
            }
            // Default new flag: consider main-armor AC as equipped unless explicitly false
            if (typeof normalized.armorAsMainEquipped !== 'boolean') {
              normalized.armorAsMainEquipped = true;
            }
            return normalized;
          });
        }
        // Ensure savingThrows default structure exists
        try {
          const ensureSaves = (src: any) => {
            const base = (src && typeof src === 'object' && src.savingThrows) ? src.savingThrows : {};
            const coerce = (v: any) => ({ proficient: !!(v && v.proficient), doubleprof: !!(v && v.doubleprof) });
            return {
              str: coerce(base.str),
              dex: coerce(base.dex),
              con: coerce(base.con),
              int: coerce(base.int),
              wis: coerce(base.wis),
              cha: coerce(base.cha)
            };
          };
          parsedCard.savingThrows = ensureSaves(parsedCard);
        } catch {}
        this.playerCardState.set(parsedCard);
        this.refreshServerMechanics(parsedCard.level, parsedCard.abilities);
      } catch (error) {
        const def = this.createDefaultPlayerCard();
        this.playerCardState.set(def);
        this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.HERO, JSON.stringify(def));
        this.refreshServerMechanics(def.level, def.abilities);
      }
    } else {
      const def = this.createDefaultPlayerCard();
      this.playerCardState.set(def);
      this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.HERO, JSON.stringify(def));
      this.refreshServerMechanics(def.level, def.abilities);
    }

    // Read from new key, fallback to legacy key for migration
    const storedSummary = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SUMMARY)
      || this.sessionStorageService.getItemFromSessionStorage('SUMMERY');
    if (storedSummary) {
      try {
        const parsed = JSON.parse(storedSummary);
        this.campaignSummaryState.set(parsed);
        console.log('[Summary Debug] Loaded existing summary from storage:', {
          adventureHistoryLength: parsed.adventureHistory?.length || 0,
          keyRelationshipsLength: parsed.keyRelationships?.length || 0
        });
      } catch (error) {
        console.error('[Summary Debug] Failed to load summary from storage:', error);
      }
    } else {
      console.log('[Summary Debug] No existing summary found in storage');
    }
  }

  updateCampaignSummary(updatedSummery: AdventureSummary): void {
    console.log('[Summary Debug] Updating campaign summary:', {
      adventureHistoryLength: updatedSummery.adventureHistory?.length || 0,
      keyRelationshipsLength: updatedSummery.keyRelationships?.length || 0
    });
    this.campaignSummaryState.set(updatedSummery);
    // Persist entire summary object (v2-friendly), fallback to strings if needed
    try {
      this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.SUMMARY, JSON.stringify(updatedSummery));
      // Clean up legacy key if present
      try { sessionStorage.removeItem('SUMMERY'); } catch {}
    } catch {
      this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.SUMMARY, JSON.stringify({
        adventureHistory: updatedSummery?.adventureHistory || '',
        keyRelationships: updatedSummery?.keyRelationships || ''
      }));
    }
  }

  parseAndSaveSummary(newSummary: string): void {
    try {
      const parsed = JSON.parse(newSummary);
      const summary = parsed?.summary ?? parsed?.summery;
      console.log('[Summary Debug] Parsed summary from API:', {
        adventureHistoryLength: summary?.adventureHistory?.length || 0,
        keyRelationshipsLength: summary?.keyRelationships?.length || 0
      });

      // Store whole object to preserve units and indices if present
      this.campaignSummaryState.set(summary as AdventureSummary);
      this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.SUMMARY, JSON.stringify(summary));
      try { sessionStorage.removeItem('SUMMERY'); } catch {}
      console.log('[Summary Debug] Summary saved to session storage');
    } catch (error) {
      console.error('[Summary Debug] Failed to parse and save summary:', error, 'Raw response:', newSummary);
    }
  }

  updatePlayerCard(updatedCard: PlayerCard): void {
    const lootLen = Array.isArray(updatedCard?.loot) ? updatedCard.loot.length : 0;
    console.log('[State] updatePlayerCard', { lootLen, name: (updatedCard as any)?.name, ts: Date.now() });
    this.playerCardState.set(updatedCard);
    this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.HERO, JSON.stringify(updatedCard));
    try { this.refreshServerMechanics(updatedCard.level, (updatedCard as any).abilities || {}); } catch {}
  }

  private refreshServerMechanics(level: number, abilities: any): void {
    // Compute effective abilities with item/spell SET_ABILITY_SCORE floors applied before sending to server
    const effective = this.computeEffectiveAbilitiesWithFloors(abilities);
    const plain: { [k: string]: number } = effective;
    this.mechanics.compute(level ?? 1, plain).pipe(take(1)).subscribe({
      next: res => this.serverMechanics$.set(res),
      error: () => this.serverMechanics$.set(null)
    });
  }

  private computeEffectiveAbilitiesWithFloors(abilities: any): { [k: string]: number } {
    const base: { [k: string]: number } = {
      str: Number(abilities?.str ?? 0),
      dex: Number(abilities?.dex ?? 0),
      con: Number(abilities?.con ?? 0),
      int: Number(abilities?.int ?? 0),
      wis: Number(abilities?.wis ?? 0),
      cha: Number(abilities?.cha ?? 0)
    };

    const floors: { [k: string]: number } = {};
    const card = this.playerCardState();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];

    // Items: equipped only
    for (const it of items) {
      const equipped = (it?.equipped !== false);
      if (!equipped) continue;
      const effects = Array.isArray((it as any)?.properties?.effects) ? (it as any).properties.effects : [];
      for (const e of effects) {
        if (e?.type !== 'SET_ABILITY_SCORE') continue;
        const abil = String(e?.properties?.ability || '').toLowerCase();
        const target = Number(e?.properties?.targetScore ?? 0);
        if (!abil || !Number.isFinite(target)) continue;
        floors[abil] = Math.max(floors[abil] || 0, target);
      }
    }

    // Spells: passive only
    for (const sp of spells) {
      const isPassive = !!(sp as any)?.isPassive;
      if (!isPassive) continue;
      const effects = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      for (const e of effects) {
        if (e?.type !== 'SET_ABILITY_SCORE') continue;
        const abil = String(e?.properties?.ability || '').toLowerCase();
        const target = Number(e?.properties?.targetScore ?? 0);
        if (!abil || !Number.isFinite(target)) continue;
        floors[abil] = Math.max(floors[abil] || 0, target);
      }
    }

    return {
      str: Math.max(base.str, floors.str || 0),
      dex: Math.max(base.dex, floors.dex || 0),
      con: Math.max(base.con, floors.con || 0),
      int: Math.max(base.int, floors.int || 0),
      wis: Math.max(base.wis, floors.wis || 0),
      cha: Math.max(base.cha, floors.cha || 0)
    };
  }

  // Equip/Unequip helpers
  private isItemIdMatch(item: any, targetId: string): boolean {
    const currentItemId = (item as any).item_id_suggestion || (item as any).id_suggestion;
    return currentItemId === targetId;
  }

  equipItem(itemId: string): void {
    const currentCard = this.playerCardState();
    if (!currentCard) return;
    const now = Date.now();
    const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
    const updatedLoot = currentLoot.map(it => this.isItemIdMatch(it, itemId) ? { ...it, equipped: true, equippedAt: now } : it);
    this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
  }

  unequipItem(itemId: string): void {
    const currentCard = this.playerCardState();
    if (!currentCard) return;
    const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
    const updatedLoot = currentLoot.map(it => this.isItemIdMatch(it, itemId) ? { ...it, equipped: false, equippedAt: undefined } : it);
    this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
  }

  toggleEquip(itemId: string): void {
    const currentCard = this.playerCardState();
    if (!currentCard) return;
    const now = Date.now();
    const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
    const updatedLoot = currentLoot.map(it => {
      if (!this.isItemIdMatch(it, itemId)) return it;
      const equippedNow = (it as any)?.equipped !== false; // default true
      const next = !equippedNow;
      console.log('[State] toggleEquip', {
        itemId,
        name: (it as any).name,
        type: (it as any).type,
        fromEquipped: equippedNow,
        toEquipped: next,
        now
      });
      if (equippedNow) {
        return { ...it, equipped: false, equippedAt: undefined };
      } else {
        return { ...it, equipped: true, equippedAt: now };
      }
    });
    this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
  }

  /** Toggle whether a passive spell/ability with main-armor AC is considered equipped for AC calc. */
  toggleSpellArmorEquipped(spellId: string): void {
    const currentCard = this.playerCardState();
    if (!currentCard) return;
    const now = Date.now();
    const currentSpells = Array.isArray(currentCard.spells) ? currentCard.spells : [];
    const updatedSpells = currentSpells.map(spell => {
      const currentId = (spell as any).id_suggestion;
      if (currentId !== spellId) return spell;
      const current = (spell as any).armorAsMainEquipped;
      const next = (current === false) ? true : false; // flip; default/true -> false, false -> true
      console.log('[State] toggleSpellArmorEquipped', {
        spellId: currentId,
        name: (spell as any).name,
        from: current,
        to: next,
        now
      });
      return next
        ? ({ ...spell, armorAsMainEquipped: next, armorAsMainEquippedAt: now } as any)
        : ({ ...spell, armorAsMainEquipped: next, armorAsMainEquippedAt: undefined } as any);
    });
    this.updatePlayerCard({ ...currentCard, spells: updatedSpells as any });
  }

  addItemToInventory(newItem: InventoryItem): void {
    const currentCard = this.playerCardState();
    if (currentCard) {
      const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
      const updatedLoot = [...currentLoot, newItem];
      console.log('[State] addItemToInventory', { before: currentLoot.length, after: updatedLoot.length, id: (newItem as any)?.item_id_suggestion || (newItem as any)?.id_suggestion, name: (newItem as any)?.name });
      this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
    }
  }

  updateItemInInventory(updatedItem: InventoryItem): void {
    const currentCard = this.playerCardState();
    if (currentCard) {
      const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
      // Handle both property names for compatibility
      const updatedItemId = (updatedItem as any).item_id_suggestion || (updatedItem as any).id_suggestion;

      const updatedLoot = currentLoot.map(item => {
        const currentItemId = (item as any).item_id_suggestion || (item as any).id_suggestion;
        return currentItemId === updatedItemId ? updatedItem : item;
      });
      console.log('[State] updateItemInInventory', { id: updatedItemId, before: currentLoot.length, after: updatedLoot.length });
      this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
    }
  }

  removeItemFromInventory(itemId: string): void {
    const currentCard = this.playerCardState();
    if (currentCard) {
      const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
      const updatedLoot = currentLoot.filter(item => ((item as any).item_id_suggestion || (item as any).id_suggestion) !== itemId);
      console.log('[State] removeItemFromInventory', { id: itemId, before: currentLoot.length, after: updatedLoot.length });
      this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
    }
  }

  getProficiencyBonus(level: number): number {
    if (level < 1) return 0;
    return 1 + Math.ceil(level / 4);
  }

  private createDefaultPlayerCard(): PlayerCard {
    return {
      name: '',
      race: '',
      class: '',
      background: '',
      level: 1,
      exp: 0,
      expLog: '',
      hp: { current: 8, maximum: 8 },
      hpLog: '',
      currency: 0,
      currencyLog: '',
      chargesLog: '',
      abilities: { str: 8, dex: 8, con: 8, int: 8, wis: 8, cha: 8 },
      skills: {
        acrobatics: { proficient: false, doubleprof: false },
        animal_handling: { proficient: false, doubleprof: false },
        arcana: { proficient: false, doubleprof: false },
        athletics: { proficient: false, doubleprof: false },
        deception: { proficient: false, doubleprof: false },
        history: { proficient: false, doubleprof: false },
        insight: { proficient: false, doubleprof: false },
        intimidation: { proficient: false, doubleprof: false },
        investigation: { proficient: false, doubleprof: false },
        medicine: { proficient: false, doubleprof: false },
        nature: { proficient: false, doubleprof: false },
        perception: { proficient: false, doubleprof: false },
        performance: { proficient: false, doubleprof: false },
        persuasion: { proficient: false, doubleprof: false },
        religion: { proficient: false, doubleprof: false },
        sleight_of_hand: { proficient: false, doubleprof: false },
        stealth: { proficient: false, doubleprof: false },
        survival: { proficient: false, doubleprof: false }
      },
      savingThrows: {
        str: { proficient: false, doubleprof: false },
        dex: { proficient: false, doubleprof: false },
        con: { proficient: false, doubleprof: false },
        int: { proficient: false, doubleprof: false },
        wis: { proficient: false, doubleprof: false },
        cha: { proficient: false, doubleprof: false }
      },
      isUpdated: false,
      loot: [],
      spells: []
    };
  }
}
