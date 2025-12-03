import { Injectable, signal, WritableSignal, computed, inject, effect } from '@angular/core';
import { PlayerCard } from '../shared/interfaces/player-card.interface';
import { ChatService } from '../api/chat.service';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { InventoryItem } from '../shared/interfaces/inventory.interface';
import { AdventureSummary } from '../shared/interfaces/sammery';
import { MechanicsService } from '../api/mechanics.service';
import { CatalogService } from './catalog.service';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environment/environment';
import { AuthService } from './auth.service';
import { take } from 'rxjs/operators';
import { SavedGamesService } from './saved-games.service';
import { effectiveItemTags, effectiveSpellTags } from '../shared/utils/tags.util';
import { ChargesService } from './charges.service';

const ALL_SKILL_KEYS = [
  'acrobatics','animal_handling','arcana','athletics','deception','history','insight',
  'intimidation','investigation','medicine','nature','perception','performance',
  'persuasion','religion','sleight_of_hand','stealth','survival'
] as const;

const ALL_SAVE_KEYS = ['str','dex','con','int','wis','cha'] as const;

const PENDING_SUMMARY_KEY = '__pending__';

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

    // Spells can contribute defenses when:
    // - Passive and equipped, OR
    // - Toggleable and currently active (isActive !== false) and equipped
    const spells = Array.isArray(card.spells) ? card.spells : [];
    for (const sp of spells as any[]) {
      const isPassive = !!sp?.isPassive;
      const equipped = sp?.defensesEquipped !== false; // default true
      const effsAll = Array.isArray(sp?.effects) ? sp.effects : [];
      const hasToggle = (() => {
        try { return Array.isArray(effsAll) && effsAll.some((e: any) => String(e?.type) === 'TOGGLEABLE'); } catch { return false; }
      })();
      // Gate by toggle state when toggle present
      if (hasToggle && sp?.isActive === false) {
        continue; // inactive -> contributes nothing
      }
      // Eligibility: passive or toggleable-active; must be equipped
      const eligible = equipped && (isPassive || hasToggle);
      if (!eligible) continue;
      const effects = Array.isArray(effsAll) ? effsAll : [];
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

  // Aggregates active SHAPESHIFT effects from equipped items and eligible spells (passive or toggle-active)
  // Produces max floors per category: abilityMods, saveMods, armorClass, and per-skill floors
  public readonly shapeshiftFloors$ = computed(() => {
    const card = this.playerCardState();
    const out = {
      abilityMods: { str: undefined as number | undefined, dex: undefined as number | undefined, con: undefined as number | undefined, int: undefined as number | undefined, wis: undefined as number | undefined, cha: undefined as number | undefined },
      saveMods: { str: undefined as number | undefined, dex: undefined as number | undefined, con: undefined as number | undefined, int: undefined as number | undefined, wis: undefined as number | undefined, cha: undefined as number | undefined },
      armorClass: undefined as number | undefined,
      skills: {} as { [key: string]: number }
    };
    if (!card) return out;

    const items: any[] = Array.isArray((card as any)?.loot) ? (card as any).loot : [];
    const spells: any[] = Array.isArray((card as any)?.spells) ? (card as any).spells : [];

    const considerShape = (eff: any) => {
      if (!eff || String(eff?.type) !== 'SHAPESHIFT') return;
      const p = eff?.properties || {};
      const abs = (obj: any) => (obj && typeof obj === 'object') ? obj : {};
      const abil = abs(p.abilityMods);
      const save = abs(p.saveMods);
      const ac = (typeof p.armorClass === 'number' && Number.isFinite(p.armorClass)) ? Number(p.armorClass) : undefined;
      const skillsArr: Array<{ key: string; mod: number }> = Array.isArray(p.skills) ? p.skills : [];
      // Merge by max per field; negatives allowed
      const upd = (dst: any, k: string, v: any) => {
        if (typeof v !== 'number' || !Number.isFinite(v)) return;
        dst[k] = (typeof dst[k] === 'number') ? Math.max(dst[k] as number, v) : v;
      };
      upd(out.abilityMods, 'str', abil.str);
      upd(out.abilityMods, 'dex', abil.dex);
      upd(out.abilityMods, 'con', abil.con);
      upd(out.abilityMods, 'int', abil.int);
      upd(out.abilityMods, 'wis', abil.wis);
      upd(out.abilityMods, 'cha', abil.cha);
      upd(out.saveMods, 'str', save.str);
      upd(out.saveMods, 'dex', save.dex);
      upd(out.saveMods, 'con', save.con);
      upd(out.saveMods, 'int', save.int);
      upd(out.saveMods, 'wis', save.wis);
      upd(out.saveMods, 'cha', save.cha);
      if (typeof ac === 'number') out.armorClass = (typeof out.armorClass === 'number') ? Math.max(out.armorClass as number, ac) : ac;
      for (const row of skillsArr) {
        const key = String((row as any)?.key || '').toLowerCase();
        const mod = Number((row as any)?.mod);
        if (!key || !Number.isFinite(mod)) continue;
        out.skills[key] = (typeof out.skills[key] === 'number') ? Math.max(out.skills[key], mod) : mod;
      }
    };

    // Equipped items only
    for (const it of (items || [])) {
      const equipped = (it?.equipped !== false);
      if (!equipped) continue;
      const effs = Array.isArray((it as any)?.properties?.effects) ? (it as any).properties.effects : [];
      for (const e of effs) considerShape(e);
    }
    // Spells: passive or toggleable-active (isActive !== false)
    for (const sp of (spells || [])) {
      const effsAll = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      let eligible = !!(sp as any)?.isPassive;
      try {
        const hasToggle = Array.isArray(effsAll) && effsAll.some((e: any) => String(e?.type) === 'TOGGLEABLE');
        if (hasToggle) eligible = (sp as any)?.isActive !== false;
      } catch {}
      if (!eligible) continue;
      for (const e of effsAll) considerShape(e);
    }

    return out;
  });

  private mechanics = inject(MechanicsService);
  private catalog = inject(CatalogService);
  private saves = inject(SavedGamesService);
  private http = inject(HttpClient);
  private auth = inject(AuthService);
  private chargesService = inject(ChargesService);
  private chat = inject(ChatService);
  
  private isHydrating = true; // Suppress autosave during initial load
  // Hint to decide whether to run an immediate backend save: 'manual' for user edits, 'ai' for agent-driven edits
  private _immediateSaveHint: 'none' | 'manual' | 'ai' = 'none';
  constructor(private sessionStorageService: SessionStorageService) {
    this.loadFromSession();
    try {
      const activeSaveSignal = this.saves.activeSaveId$();
      effect(() => {
        const activeId = activeSaveSignal();
        this.hydrateSummaryForActiveSave(activeId);
        this.rewriteHeroScopeForCurrentContext();
      });
    } catch {}
  }
  /**
   * Reconcile an incoming server snapshot against session HERO using lastLocalEditAt, then apply the newer one.
   * If session wins and user is authenticated, schedule an autosave to push it to backend.
   */
  reconcileWithServerSnapshot(serverJson: string | null | undefined): void {
    try {

      const serverCard = (serverJson && typeof serverJson === 'string' && serverJson.trim()) ? JSON.parse(serverJson) : null;
      const sessionRaw = this.getHeroRawFromSessionStorage();
      const sessionCard = sessionRaw ? (() => { try { return JSON.parse(sessionRaw); } catch { return null; } })() : null;
      const localRawLS = this.getHeroRawFromLocalStorage();
      const localCardLS = localRawLS ? (() => { try { return JSON.parse(localRawLS!); } catch { return null; } })() : null;
      const serverTs = Number((serverCard as any)?.lastLocalEditAt || 0) || 0;
      const sessionTs = Number((sessionCard as any)?.lastLocalEditAt || 0) || 0;
      const localLsTs = Number((localCardLS as any)?.lastLocalEditAt || 0) || 0;
      const localTs = Math.max(sessionTs, localLsTs);
      let preferLocal = localTs > serverTs;

      // Heuristic: if server is only slightly newer (< 5s) but snapshot is thinner than local (fewer loot/spells), still prefer local
      try {
        if (!preferLocal && serverCard) {
          const serverLootLen = Array.isArray((serverCard as any)?.loot) ? (serverCard as any).loot.length : 0;
          const serverSpellsLen = Array.isArray((serverCard as any)?.spells) ? (serverCard as any).spells.length : 0;
          const sessLootLen = Array.isArray((sessionCard as any)?.loot) ? (sessionCard as any).loot.length : 0;
          const sessSpellsLen = Array.isArray((sessionCard as any)?.spells) ? (sessionCard as any).spells.length : 0;
          const lsLootLen = Array.isArray((localCardLS as any)?.loot) ? (localCardLS as any).loot.length : 0;
          const lsSpellsLen = Array.isArray((localCardLS as any)?.spells) ? (localCardLS as any).spells.length : 0;
          const bestLocalLoot = Math.max(sessLootLen, lsLootLen);
          const bestLocalSpells = Math.max(sessSpellsLen, lsSpellsLen);
          const tsDelta = serverTs - localTs;
          const serverThinner = (serverLootLen < bestLocalLoot) || (serverSpellsLen < bestLocalSpells);
          if (tsDelta > 0 && tsDelta < 5000 && serverThinner) {
            preferLocal = true;
          }
        }
      } catch {}

      try {
        const summarizeEffects = (host: any): Array<{ id?: string; type?: string }> => {
          try {
            const effs = Array.isArray(host?.effects) ? host.effects : (Array.isArray(host?.properties?.effects) ? host.properties.effects : []);
            return (effs || []).map((e: any) => ({ id: e?.id, type: e?.type })).slice(0, 10);
          } catch { return []; }
        };
        const serverLootSig = Array.isArray((serverCard as any)?.loot) ? (serverCard as any).loot.map((it: any) => ({ id: (it?.item_id_suggestion || it?.id_suggestion), effectsSig: summarizeEffects(it) })) : [];
        const sessionLootSig = Array.isArray((sessionCard as any)?.loot) ? (sessionCard as any).loot.map((it: any) => ({ id: (it?.item_id_suggestion || it?.id_suggestion), effectsSig: summarizeEffects(it) })) : [];
        const serverMeta = { len: (serverJson || '').length, loot: serverLootSig.length, spells: Array.isArray((serverCard as any)?.spells) ? (serverCard as any).spells.length : 0 };
        const sessionMeta = { len: (sessionRaw || '').length, loot: sessionLootSig.length, spells: Array.isArray((sessionCard as any)?.spells) ? (sessionCard as any).spells.length : 0 };
        console.log('[Reconcile] Compare', { serverTs, localTs, preferLocal, serverMeta, sessionMeta, serverLootSig, sessionLootSig });
      } catch {}

      const bestLocalCard = ((): any | null => {
        if (sessionTs >= localLsTs) return sessionCard;
        return localCardLS;
      })();
      const chosenSource = (() => {
        if (preferLocal && bestLocalCard) return localLsTs >= sessionTs ? 'localStorage' : 'session';
        if (!preferLocal && serverCard) return 'server';
        if (!serverCard && bestLocalCard) return localLsTs >= sessionTs ? 'localStorage_fallback' : 'session_fallback';
        if (!bestLocalCard && serverCard) return 'server_fallback';
        return 'none';
      })();
      const chosen = preferLocal && bestLocalCard ? bestLocalCard : (serverCard || bestLocalCard);
      if (!chosen) return;
      try {
        console.log('[Reconcile] Chosen source =', chosenSource, {
          chosenTs: Number((chosen as any)?.lastLocalEditAt || 0) || 0,
          loot: Array.isArray((chosen as any)?.loot) ? (chosen as any).loot.length : 0,
          spells: Array.isArray((chosen as any)?.spells) ? (chosen as any).spells.length : 0
        });
      } catch {}
      this.updatePlayerCard(chosen as any);
      if (preferLocal) {
        try { this.scheduleAutosave(chosen as any); } catch {}
      }
    } catch {}
  }


  private loadFromSession(): void {
    try { console.log('[Hydrate] loadFromSession START'); } catch {}
    const storedCard = this.getHeroRawFromAnyStorage();
    try { console.log('[Hydrate] loadFromSession HERO length=', storedCard ? storedCard.length : 'null'); } catch {}
    // Helper: summarize effects of an entity array for debug logs
    const summarizeEffects = (host: any): Array<{ id?: string; type?: string }> => {
      try {
        const effs = Array.isArray(host?.effects) ? host.effects : (Array.isArray(host?.properties?.effects) ? host.properties.effects : []);
        return (effs || []).map((e: any) => ({ id: e?.id, type: e?.type })).slice(0, 10);
      } catch { return []; }
    };

    if (storedCard) {
      try {
        const parsedCard = JSON.parse(storedCard);
        try { console.log('[Hydrate] Parsed HERO loot=', Array.isArray(parsedCard?.loot) ? parsedCard.loot.length : 'n/a', 'spells=', Array.isArray(parsedCard?.spells) ? parsedCard.spells.length : 'n/a'); } catch {}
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
            // Default new flags
            // Consider main-armor AC as equipped unless explicitly false
            if (typeof normalized.armorAsMainEquipped !== 'boolean') {
              normalized.armorAsMainEquipped = true;
            }
            // If spell has a TOGGLEABLE effect, default isActive strictly from properties.defaultOn (else false)
            try {
              const hasToggle = Array.isArray(normalized.effects) && normalized.effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
              if (hasToggle) {
                if (typeof normalized.isActive !== 'boolean') {
                  const defRaw = (normalized.effects.find((e: any) => String(e?.type) === 'TOGGLEABLE') as any)?.properties?.defaultOn;
                  const defBool = (typeof defRaw === 'boolean') ? defRaw
                    : (typeof defRaw === 'string' ? (defRaw.trim().toLowerCase() === 'true') : false);
                  normalized.isActive = !!defBool;
                }
              }
            } catch {}
            return normalized;
          });
        }
        // Ensure savingThrows default structure exists
        try {
          const ensureSaves = (src: any) => {
            const base = (src && typeof src === 'object' && src.savingThrows) ? src.savingThrows : {};
            const coerce = (v: any) => {
              if (typeof v === 'boolean') return { proficient: v, doubleprof: false };
              return { proficient: !!(v && v.proficient), doubleprof: !!(v && v.doubleprof) };
            };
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
        // Normalize derived children on load as well
    // Ensure tempHP numeric default
    if (typeof (parsedCard as any)?.tempHP !== 'number') (parsedCard as any).tempHP = 0;
    const normalizedSkillsSaves = this.ensureSkillsAndSaves(parsedCard as PlayerCard);
    const normalizedOnLoad = this.applyDerivedEntities(normalizedSkillsSaves);
        try {
          const lootSig = Array.isArray(normalizedOnLoad?.loot) ? normalizedOnLoad.loot.map((it: any) => ({ id: (it?.item_id_suggestion || it?.id_suggestion), effectsSig: summarizeEffects(it) })) : [];
          console.log('[Hydrate] Session snapshot summary', { lastLocalEditAt: (parsedCard as any)?.lastLocalEditAt, lootSig });
        } catch {}
        this.playerCardState.set(normalizedOnLoad);
        try { console.log('[Hydrate] Normalized on load loot=', Array.isArray(normalizedOnLoad?.loot) ? normalizedOnLoad.loot.length : 'n/a', 'spells=', Array.isArray(normalizedOnLoad?.spells) ? normalizedOnLoad.spells.length : 'n/a'); } catch {}
        this.refreshServerMechanics(normalizedOnLoad.level, normalizedOnLoad.abilities);
        queueMicrotask(() => this.upgradeDerivedFromDb());
        // Don't autosave on initial load - only save on session 0 complete or user edits
      } catch (error) {
        const def = this.createDefaultPlayerCard();
        const normalizedDefault = this.applyDerivedEntities(def);
        this.playerCardState.set(normalizedDefault);
        try { console.log('[Hydrate] Default load loot=', Array.isArray(normalizedDefault?.loot) ? normalizedDefault.loot.length : 'n/a', 'spells=', Array.isArray(normalizedDefault?.spells) ? normalizedDefault.spells.length : 'n/a'); } catch {}
        this.persistHeroJson(JSON.stringify(normalizedDefault));
        this.refreshServerMechanics(normalizedDefault.level, normalizedDefault.abilities);
        queueMicrotask(() => this.upgradeDerivedFromDb());
        // Don't autosave on initial load - only save on session 0 complete or user edits
      }
    } else {
      const def = this.createDefaultPlayerCard();
      const normalizedDefault = this.applyDerivedEntities(def);
      this.playerCardState.set(normalizedDefault);
      try { console.log('[Hydrate] No HERO; default card loot=', Array.isArray(normalizedDefault?.loot) ? normalizedDefault.loot.length : 'n/a', 'spells=', Array.isArray(normalizedDefault?.spells) ? normalizedDefault.spells.length : 'n/a'); } catch {}
      this.persistHeroJson(JSON.stringify(normalizedDefault));
      this.refreshServerMechanics(normalizedDefault.level, normalizedDefault.abilities);
      queueMicrotask(() => this.upgradeDerivedFromDb());
      // Don't autosave on initial load - only save on session 0 complete or user edits
    }

    // If a backend save exists, hydrate from it; else fallback to active player card id
    try {
      const activeSaveId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      try { console.log('[Hydrate] ACTIVE_SAVE_ID=', activeSaveId || 'none'); } catch {}
      if (activeSaveId && this.auth.isAuthenticated()) {
        // Pull latest save from backend and hydrate HERO
        const savesService = (this as any).saves as SavedGamesService;
        if (savesService && typeof savesService.read === 'function') {
          savesService.read(activeSaveId).subscribe({
            next: (res: any) => {
              try {
                const pcJson = res?.playerCardJson;
                try { console.log('[Hydrate] saves/read returned playerCardJson len=', pcJson ? pcJson.length : 'null'); } catch {}
                if (pcJson && typeof pcJson === 'string' && pcJson.trim()) {
                  const serverCard = JSON.parse(pcJson);
                try {
                  const toggles = Array.isArray((serverCard as any)?.spells)
                    ? (serverCard as any).spells
                        .filter((sp: any) => Array.isArray(sp?.effects) && sp.effects.some((e: any) => String(e?.type) === 'TOGGLEABLE'))
                        .map((sp: any) => ({
                          id: (sp as any)?.id_suggestion,
                          isActive: (sp as any)?.isActive,
                          defaultOn: (() => {
                            try { return (sp.effects.find((e: any) => String(e?.type) === 'TOGGLEABLE') as any)?.properties?.defaultOn; } catch { return undefined; }
                          })()
                        }))
                    : [];
                  console.log('[TogglePersist] Hydrate from backend snapshot toggles', toggles);
                } catch {}
                  if (typeof (serverCard as any)?.tempHP !== 'number') (serverCard as any).tempHP = 0;
                  const sessionRaw = this.getHeroRawFromAnyStorage();
                  const sessionCard = sessionRaw ? (() => { try { return JSON.parse(sessionRaw); } catch { return null; } })() : null;
                  const serverTs = Number((serverCard as any)?.lastLocalEditAt || 0) || 0;
                  const localTs = Number((sessionCard as any)?.lastLocalEditAt || 0) || 0;
      const serverId = Number((serverCard as any)?.id);
      const sessionId = Number((sessionCard as any)?.id);
      const preferLocal = (sessionId === serverId && localTs > serverTs);
                  try {
                    const serverLootSig = Array.isArray((serverCard as any)?.loot) ? (serverCard as any).loot.map((it: any) => ({ id: (it?.item_id_suggestion || it?.id_suggestion), effectsSig: summarizeEffects(it) })) : [];
                    const sessionLootSig = Array.isArray((sessionCard as any)?.loot) ? (sessionCard as any).loot.map((it: any) => ({ id: (it?.item_id_suggestion || it?.id_suggestion), effectsSig: summarizeEffects(it) })) : [];
                    console.log('[Hydrate] Compare timestamps', { serverTs, localTs, preferLocal, serverLootSig, sessionLootSig });
                  } catch {}
      const chosen = preferLocal && sessionCard && sessionId === serverId ? sessionCard : serverCard;
                  // Persist id from chosen snapshot if present
                  try {
                    const parsedId = (chosen as any)?.id;
                    if (typeof parsedId === 'number' && Number.isFinite(parsedId)) {
                      this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.PLAYER_CARD_ID, String(parsedId));
                    }
                  } catch {}
                  this.updatePlayerCard(chosen);
                  // If we preferred local over server, push it up immediately to avoid reversion
                  if (preferLocal) {
                    try { this.scheduleAutosave(chosen); } catch {}
                  }
                  try { console.log('[Hydrate] Hydration complete, enabling autosave'); } catch {}
                  this.isHydrating = false; // Enable autosave after successful hydration
                } else {
                  // Fallback to active player card id stored in session
                  const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
                  try { console.warn('[Hydrate] No playerCardJson in save; PLAYER_CARD_ID=', playerCardIdStr || 'none'); } catch {}
                  const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
                  if (Number.isFinite(playerCardId)) {
                    this.http.get<{ id: string; playerCard: string }>(`${environment.apiUrl}/characters/read`, { params: { id: String(playerCardId) } }).subscribe({
                      next: (resp: any) => {
                        try {
                          const parsed = resp && typeof resp.playerCard === 'string' ? JSON.parse(resp.playerCard) : null;
                          if (parsed) {
                            try { console.log('[Hydrate] Fallback readCharacter parsed loot=', Array.isArray(parsed?.loot) ? parsed.loot.length : 'n/a', 'spells=', Array.isArray(parsed?.spells) ? parsed.spells.length : 'n/a'); } catch {}
                            this.updatePlayerCard(parsed);
                            try { console.log('[Hydrate] Fallback hydration complete, enabling autosave'); } catch {}
                            this.isHydrating = false;
                          } else {
                            console.warn('[Hydrate] Fallback readCharacter returned empty');
                            this.isHydrating = false; // Enable autosave even if fallback failed
                          }
                        } catch (e) { 
                          console.warn('[Hydrate] Fallback readCharacter parse error', e);
                          this.isHydrating = false;
                        }
                      },
                      error: (e: any) => {
                        try { console.warn('[Hydrate] Fallback readCharacter failed', e); } catch {}
                        this.isHydrating = false; // Enable autosave even if fallback failed
                      }
                    });
                  } else {
                    // No backend data available, enable autosave
                    this.isHydrating = false;
                  }
                }
              } catch {}
            },
            error: () => {
              // Backend read failed, enable autosave
              this.isHydrating = false;
            }
          });
        } else {
          // No saves service, enable autosave
          this.isHydrating = false;
        }
      } else {
        // Not authenticated or no active save, enable autosave
        this.isHydrating = false;
      }
    } catch {
      this.isHydrating = false;
    }

    // Read from new key, fallback to legacy key for migration
    const initialActiveSaveId = this.getActiveSaveIdSnapshot();
    this.hydrateSummaryForActiveSave(initialActiveSaveId);
  }

  updateCampaignSummary(updatedSummery: AdventureSummary): void {
    this.campaignSummaryState.set(updatedSummery);
    this.persistSummaryForActiveContext(updatedSummery);
  }

  parseAndSaveSummary(newSummary: string): void {
    try {
      const parsed = JSON.parse(newSummary);
      const summary = parsed?.summary ?? parsed?.summery;
      
      console.log('[Summary Debug] parseAndSaveSummary received:', {
        hasLastSummarizedMessageIndex: summary?.lastSummarizedMessageIndex !== undefined,
        lastSummarizedMessageIndex: summary?.lastSummarizedMessageIndex ?? 'NOT_PRESENT',
        historyUnitsCount: summary?.historyUnits?.length ?? 0,
        relUnitsCount: summary?.relationshipsUnits?.length ?? 0,
        version: summary?.version
      });
      
      // Ignore known error/fallback responses and empty summaries
      const ah = String(summary?.adventureHistory || '').trim().toLowerCase();
      const kr = String(summary?.keyRelationships || '').trim().toLowerCase();
      const hasErrorMarker = ah.includes('summary unavailable') || ah.includes('unable to generate summary')
        || kr.includes('summary unavailable') || kr.includes('unable to generate summary') || kr.includes('dm unavailable');
      const bothEmpty = !ah && !kr;
      if (hasErrorMarker || bothEmpty) {
        console.warn('[Summary Debug] Ignoring error/empty summary response - hasErrorMarker:', hasErrorMarker, 'bothEmpty:', bothEmpty);
        return;
      }

      // Log the previous state before updating
      const previousSummary = this.campaignSummaryState();
      console.log('[Summary Debug] Previous summary state:', {
        previousLastSummarizedIdx: previousSummary?.lastSummarizedMessageIndex ?? -1,
        previousHistoryUnitsCount: previousSummary?.historyUnits?.length ?? 0
      });

      // Store whole object to preserve units and indices if present
      this.campaignSummaryState.set(summary as AdventureSummary);
      this.persistSummaryForActiveContext(summary as AdventureSummary);
      
      console.log('[Summary Debug] Summary state UPDATED:', {
        newLastSummarizedIdx: summary?.lastSummarizedMessageIndex ?? -1,
        newHistoryUnitsCount: summary?.historyUnits?.length ?? 0
      });
      
    } catch (error) {
      console.error('[Summary Debug] Failed to parse and save summary:', error, 'Raw response:', newSummary);
    }
  }

  clearSummaryForNewSession(): void {
    this.hydrateSummaryForActiveSave(null);
  }

  private hydrateSummaryForActiveSave(saveId?: string | null): void {
    const normalizedId = (typeof saveId === 'string' && saveId.trim().length > 0) ? saveId : null;
    const buckets = { ...this.readSummaryBuckets() };
    if (normalizedId && buckets[PENDING_SUMMARY_KEY] && !buckets[normalizedId]) {
      buckets[normalizedId] = buckets[PENDING_SUMMARY_KEY];
      delete buckets[PENDING_SUMMARY_KEY];
      this.writeSummaryBuckets(buckets);
    }
    const nextSummary = normalizedId ? buckets[normalizedId] ?? null : buckets[PENDING_SUMMARY_KEY] ?? null;
    this.campaignSummaryState.set(nextSummary ?? null);
  }

  private persistSummaryForActiveContext(summary: AdventureSummary | null): void {
    try { sessionStorage.removeItem('SUMMERY'); } catch {}
    const activeId = this.getActiveSaveIdSnapshot();
    const targetKey = (activeId && activeId.trim().length > 0) ? activeId : PENDING_SUMMARY_KEY;
    const buckets = { ...this.readSummaryBuckets() };
    if (summary) {
      buckets[targetKey] = summary;
    } else {
      delete buckets[targetKey];
    }
    this.writeSummaryBuckets(buckets);
  }

  private getActiveSaveIdSnapshot(): string | null {
    try {
      const fromService = this.saves?.activeSaveId?.();
      if (fromService && fromService.trim().length > 0) {
        return fromService;
      }
    } catch {}
    try {
      const fromSession = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      return fromSession && fromSession.trim().length > 0 ? fromSession : null;
    } catch {
      return null;
    }
  }

  private getSessionScopeKey(): string | null {
    try {
      const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
      return sessionId && sessionId.trim().length > 0 ? `session:${sessionId.trim()}` : null;
    } catch {
      return null;
    }
  }

  private getHeroScopeKeyForCurrentContext(): string | null {
    const activeId = this.getActiveSaveIdSnapshot();
    if (activeId && activeId.trim().length > 0) {
      return `save:${activeId.trim()}`;
    }
    return this.getSessionScopeKey();
  }

  private readStoredHeroScope(): string | null {
    const sessionScope = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO_SCOPE);
    if (sessionScope && sessionScope.trim().length > 0) {
      return sessionScope;
    }
    try {
      if (typeof localStorage !== 'undefined') {
        const localScope = localStorage.getItem(String(sessionStorageKeys.HERO_SCOPE));
        return localScope && localScope.trim().length > 0 ? localScope : null;
      }
    } catch {}
    return null;
  }

  private isScopeValid(scope: string | null): boolean {
    if (!scope || scope.trim().length === 0) return false;
    const currentScope = this.getHeroScopeKeyForCurrentContext();
    const sessionScope = this.getSessionScopeKey();
    if (currentScope && scope === currentScope) return true;
    if (sessionScope && scope === sessionScope) return true;
    return false;
  }

  private getHeroRawFromSessionStorage(): string | null {
    const scope = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO_SCOPE);
    if (!this.isScopeValid(scope)) return null;
    const raw = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);
    return raw && raw.trim().length > 0 ? raw : null;
  }

  private getHeroRawFromLocalStorage(): string | null {
    try {
      if (typeof localStorage === 'undefined') return null;
      const scope = localStorage.getItem(String(sessionStorageKeys.HERO_SCOPE));
      if (!this.isScopeValid(scope)) return null;
      const raw = localStorage.getItem(String(sessionStorageKeys.HERO));
      return raw && raw.trim().length > 0 ? raw : null;
    } catch {
      return null;
    }
  }

  private getHeroRawFromAnyStorage(): string | null {
    return this.getHeroRawFromSessionStorage() ?? this.getHeroRawFromLocalStorage();
  }

  private heroScopeMatchesCurrentContext(): boolean {
    return this.isScopeValid(this.readStoredHeroScope());
  }

  private persistHeroJson(json: string): void {
    this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.HERO, json);
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem(String(sessionStorageKeys.HERO), json);
      }
    } catch {}
    const scope = this.getHeroScopeKeyForCurrentContext() || this.getSessionScopeKey();
    if (scope) {
      this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.HERO_SCOPE, scope);
      try {
        if (typeof localStorage !== 'undefined') {
          localStorage.setItem(String(sessionStorageKeys.HERO_SCOPE), scope);
        }
      } catch {}
    } else {
      this.sessionStorageService.removeItem(sessionStorageKeys.HERO_SCOPE);
      try {
        if (typeof localStorage !== 'undefined') {
          localStorage.removeItem(String(sessionStorageKeys.HERO_SCOPE));
        }
      } catch {}
    }
  }

  private rewriteHeroScopeForCurrentContext(): void {
    const heroJson = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);
    if (!heroJson) return;
    const targetScope = this.getHeroScopeKeyForCurrentContext() || this.getSessionScopeKey();
    const storedScope = this.readStoredHeroScope();
    if (!targetScope || storedScope === targetScope) return;
    this.persistHeroJson(heroJson);
  }

  private readSummaryBuckets(): Record<string, AdventureSummary | null> {
    const raw = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SUMMARY);
    if (raw) {
      try {
        const parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
          if (this.looksLikeSummaryObject(parsed)) {
            const key = this.getActiveSaveIdSnapshot() || PENDING_SUMMARY_KEY;
            const singleton = { [key]: parsed as AdventureSummary };
            this.writeSummaryBuckets(singleton);
            return singleton;
          }
          return { ...parsed };
        }
      } catch (error) {
        console.error('[Summary Debug] Failed to parse summary buckets:', error);
      }
    }
    try {
      const legacyRaw = sessionStorage.getItem('SUMMERY');
      if (legacyRaw) {
        sessionStorage.removeItem('SUMMERY');
        const legacyParsed = JSON.parse(legacyRaw);
        if (this.looksLikeSummaryObject(legacyParsed)) {
          const key = this.getActiveSaveIdSnapshot() || PENDING_SUMMARY_KEY;
          const singleton = { [key]: legacyParsed as AdventureSummary };
          this.writeSummaryBuckets(singleton);
          return singleton;
        }
      }
    } catch {}
    return {};
  }

  private writeSummaryBuckets(buckets: Record<string, AdventureSummary | null>): void {
    const entries = Object.entries(buckets).filter(([, value]) => !!value);
    if (!entries.length) {
      this.sessionStorageService.removeItem(sessionStorageKeys.SUMMARY);
      return;
    }
    const serializable = entries.reduce<Record<string, AdventureSummary>>((acc, [key, value]) => {
      if (value) {
        acc[key] = value;
      }
      return acc;
    }, {});
    this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.SUMMARY, JSON.stringify(serializable));
  }

  private looksLikeSummaryObject(candidate: any): candidate is AdventureSummary {
    if (!candidate || typeof candidate !== 'object') return false;
    return Object.prototype.hasOwnProperty.call(candidate, 'adventureHistory')
      || Object.prototype.hasOwnProperty.call(candidate, 'historyUnits')
      || Object.prototype.hasOwnProperty.call(candidate, 'relationshipsUnits');
  }

  updatePlayerCard(updatedCard: PlayerCard): void {
    const prevState = this.playerCardState();
    // Stamp local edit time only for true local edits (not during hydration)
    const cardWithEditStamp: PlayerCard = (this.isHydrating)
      ? updatedCard
      : ({ ...(updatedCard as any), lastLocalEditAt: Date.now() } as PlayerCard);

    try {
      const lootTags = Array.isArray((cardWithEditStamp as any)?.loot)
        ? (cardWithEditStamp as any).loot.map((it: any, idx: number) => ({
            idx,
            id: (it?.item_id_suggestion || it?.id_suggestion),
            explicitTags: Array.isArray(it?.properties?.tags) ? it.properties.tags : undefined
          }))
        : [];
      console.log('[Derived] updatePlayerCard', {
        level: (cardWithEditStamp as any)?.level,
        lootCount: Array.isArray((cardWithEditStamp as any)?.loot) ? (cardWithEditStamp as any).loot.length : 0,
        spellsCount: Array.isArray((cardWithEditStamp as any)?.spells) ? (cardWithEditStamp as any).spells.length : 0,
        lootExplicitTags: lootTags
      });
    } catch {}
    // If parent spells were deleted, clear suppression keys originating from their ADD_CHILD_ENTITY effects
    const clearForDeletedSpellParents = (() => {
      try {
        const prevSpells: any[] = Array.isArray((prevState as any)?.spells) ? (prevState as any).spells : [];
        const nextSpells: any[] = Array.isArray((cardWithEditStamp as any)?.spells) ? (cardWithEditStamp as any).spells : [];
        const nextIds = new Set(nextSpells.map((s: any) => String((s?.id_suggestion || '')).trim()));
        const removedParents = prevSpells.filter((s: any) => {
          const id = String((s?.id_suggestion || '')).trim();
          return !!id && !nextIds.has(id);
        });
        if (!removedParents.length) return cardWithEditStamp;
        let cleared = cardWithEditStamp as any;
        for (const sp of removedParents) {
          const effs = Array.isArray(sp?.effects) ? sp.effects : (Array.isArray(sp?.properties?.effects) ? sp.properties.effects : []);
          cleared = this.clearSuppressionsForParent(cleared as any, { properties: { effects: effs } });
        }
        return cleared as PlayerCard;
      } catch {
        return cardWithEditStamp;
      }
    })();

    // Normalize toggle defaults for spells so missing isActive becomes false when TOGGLEABLE present
    const withToggleDefaults = this.normalizeSpellToggleDefaults(clearForDeletedSpellParents);
    // Capture suppressions for removed derived child EFFECTS before recompute
    const withCapturedSuppression = this.captureSuppressedChildEffects(this.playerCardState(), withToggleDefaults);
    // First compute effective tags for items/spells, then apply derived entities and derived child effects.
    const withNormalizedSkills = this.ensureSkillsAndSaves(withCapturedSuppression);
    const withTags = this.withEffectiveTags(withNormalizedSkills);
    try {
      const dbg = Array.isArray((withTags as any)?.loot)
        ? (withTags as any).loot.map((it: any, idx: number) => ({ idx, id: (it?.item_id_suggestion || it?.id_suggestion), explicitTags: it?.properties?.tags, effectiveTags: (it as any)?._effectiveTags }))
        : [];
      console.log('[Tags] after withEffectiveTags', dbg);
    } catch {}
    // Normalize derived children from ADD_CHILD_ENTITY effects (idempotent)
    const afterEntities = this.applyDerivedEntities(withTags);
    // Normalize derived child effects (idempotent)
    const normalized = this.applyDerivedChildEffects(afterEntities);
    this.playerCardState.set(normalized);
    try {
      const beforeStore = Array.isArray((normalized as any)?.loot)
        ? (normalized as any).loot.map((it: any) => ({ id: (it?.item_id_suggestion || it?.id_suggestion), explicitTags: it?.properties?.tags, effectiveTags: (it as any)?._effectiveTags }))
        : [];
      console.log('[Store] HERO about to save, loot meta=', beforeStore);
    } catch {}
    // Persist to sessionStorage and localStorage so state survives tab closes (sanitized)
    const sanitizedForStorage = this.sanitizePlayerCardForBackend(normalized);
    try {
      const toggles = Array.isArray((sanitizedForStorage as any)?.spells)
        ? (sanitizedForStorage as any).spells
            .filter((sp: any) => Array.isArray(sp?.effects) && sp.effects.some((e: any) => String(e?.type) === 'TOGGLEABLE'))
            .map((sp: any) => ({
              id: (sp as any)?.id_suggestion,
              isActive: (sp as any)?.isActive,
              defaultOn: (() => {
                try { return (sp.effects.find((e: any) => String(e?.type) === 'TOGGLEABLE') as any)?.properties?.defaultOn; } catch { return undefined; }
              })()
            }))
        : [];
      console.log('[TogglePersist] Before store/save snapshot toggles', toggles);
    } catch {}
    const heroJson = JSON.stringify(sanitizedForStorage);
    this.persistHeroJson(heroJson);
    try { console.log('[Autosave] updatePlayerCard -> stored HERO len=', heroJson.length); } catch {}
    try { this.refreshServerMechanics(normalized.level, (normalized as any).abilities || {}); } catch {}
    // Fire and forget: upgrade derived placeholders from DB when possible
    queueMicrotask(() => this.upgradeDerivedFromDb());
    // Immediate backend save on manual edits (non-hydration) to avoid losing changes on tab close
    try {
      if (!this.isHydrating && this.auth.isAuthenticated() && this._immediateSaveHint !== 'none') {
        const activeSaveId = this.saves.activeSaveId();
        const prevTs = Number((prevState as any)?.lastLocalEditAt || 0) || 0;
        const newTs = Number((normalized as any)?.lastLocalEditAt || 0) || 0;
        const increased = newTs > prevTs;

        if (!increased) {
        } else {
          const sanitized = this.sanitizePlayerCardForBackend(normalized);
          const payload = {
            // Allow create when active id is not numeric; backend will clean id and return a proper numeric id
            id: activeSaveId || '',
            name: (sanitized as any)?.name || 'Unnamed Character',
            lastPlayed: Date.now(),
            playerCardJson: JSON.stringify(sanitized)
          } as any;
          try {
            const lootSig = Array.isArray((normalized as any)?.loot) ? (normalized as any).loot.map((it: any) => ({ id: (it?.item_id_suggestion || it?.id_suggestion), effectsLen: Array.isArray(it?.properties?.effects) ? it.properties.effects.length : 0 })).slice(0, 8) : [];
          } catch {}
          this.saves.createOrUpdate(payload).subscribe({
            next: () => {
              try {
                // Ensure session snapshot matches what we just persisted
                this.persistHeroJson(JSON.stringify(this.sanitizePlayerCardForBackend(normalized)));
              } catch {}
            },
            error: (e: any) => {
              try {
                console.error('[INVENTORY_DEBUG] IMMEDIATE SAVE FAILED', e, {
                  saveId: payload.id,
                  lootCount: Array.isArray((normalized as any)?.loot) ? (normalized as any).loot.length : 0,
                  spellsCount: Array.isArray((normalized as any)?.spells) ? (normalized as any).spells.length : 0
                });
              } catch {}
            }
          });
        }
        // Keep hint until after autosave scheduling below
      } else {
      }
    } catch { try { console.warn('[INVENTORY_DEBUG] Exception while attempting immediate save'); } catch {} }
  // Debounced persist to backend save so state survives restarts — only for manual/AI edits
  try {
    if (this._immediateSaveHint === 'manual' || this._immediateSaveHint === 'ai') {
      this.scheduleAutosave(normalized);
    } else {
      console.log('[Autosave] skip: no manual/AI hint');
    }
  } catch { this.scheduleAutosave(normalized); }
  // Now reset hint
  this._immediateSaveHint = 'none';
  }

  private ensureSkillsAndSaves(card: PlayerCard): PlayerCard {
    try {
      if (!card) return card;
      const normalizedSkills = this.normalizeSkillMap(card.skills);
      const normalizedSaves = this.normalizeSaveMap(card.savingThrows);
      const skillsChanged = normalizedSkills !== card.skills;
      const savesChanged = normalizedSaves !== card.savingThrows;
      if (!skillsChanged && !savesChanged) return card;
      return { ...(card as any), skills: normalizedSkills, savingThrows: normalizedSaves } as PlayerCard;
    } catch {
      return card;
    }
  }

  private normalizeSkillMap(skills: any): any {
    try {
      const src = (skills && typeof skills === 'object') ? skills : {};
      let changed = false;
      const out: any = {};
      for (const key of ALL_SKILL_KEYS) {
        const existing = (src as any)?.[key];
        if (existing && typeof existing === 'object') {
          const prof = typeof existing.proficient === 'boolean' ? existing.proficient : !!existing.proficient;
          const dbl = typeof existing.doubleprof === 'boolean' ? existing.doubleprof : !!existing.doubleprof;
          if (prof === existing.proficient && dbl === existing.doubleprof) {
            out[key] = existing;
          } else {
            out[key] = { ...(existing as any), proficient: prof, doubleprof: dbl };
            changed = true;
          }
        } else {
          out[key] = { proficient: false, doubleprof: false };
          changed = true;
        }
      }
      // Preserve any extra skill entries outside the canonical list
      for (const extra of Object.keys(src)) {
        if (ALL_SKILL_KEYS.includes(extra as any)) continue;
        out[extra] = src[extra];
      }
      return changed ? out : skills;
    } catch {
      return skills;
    }
  }

  private normalizeSaveMap(saves: any): any {
    try {
      const src = (saves && typeof saves === 'object') ? saves : {};
      let changed = false;
      const out: any = {};
      for (const key of ALL_SAVE_KEYS) {
        const existing = (src as any)?.[key];
        if (existing && typeof existing === 'object') {
          const prof = typeof existing.proficient === 'boolean' ? existing.proficient : !!existing.proficient;
          const dbl = typeof existing.doubleprof === 'boolean' ? existing.doubleprof : !!existing.doubleprof;
          if (prof === existing.proficient && dbl === existing.doubleprof) {
            out[key] = existing;
          } else {
            out[key] = { ...(existing as any), proficient: prof, doubleprof: dbl };
            changed = true;
          }
        } else {
          out[key] = { proficient: false, doubleprof: false };
          changed = true;
        }
      }
      return changed ? out : saves;
    } catch {
      return saves;
    }
  }

  /** Compute runtime effective tags for items and spells (union of explicit and inferred). */
  private withEffectiveTags(card: PlayerCard): PlayerCard {
    const nextLoot = Array.isArray((card as any)?.loot)
      ? (card as any).loot.map((it: any) => {
          const tags = effectiveItemTags(it);
          return { ...it, _effectiveTags: tags };
        })
      : [];
    const nextSpells = Array.isArray((card as any)?.spells)
      ? (card as any).spells.map((sp: any) => {
          const tags = effectiveSpellTags(sp);
          return { ...sp, _effectiveTags: tags };
        })
      : [];
    return { ...(card as any), loot: nextLoot, spells: nextSpells } as PlayerCard;
  }

  /**
   * Pure, idempotent normalization that materializes/removes derived children
   * based on ADD_CHILD_ENTITY effects on equipped items and all spells.
   */
  private applyDerivedEntities(card: PlayerCard): PlayerCard {
    try {
      const level = Number(card?.level ?? 1) || 1;
      const currentLoot: any[] = Array.isArray(card?.loot) ? [...card.loot as any[]] : [];
      const currentSpells: any[] = Array.isArray(card?.spells) ? [...card.spells as any[]] : [];
      const suppressed: Set<string> = new Set(Array.isArray((card as any)?.suppressedDerivedKeys) ? (card as any).suppressedDerivedKeys : []);
      console.log('[Derived] applyDerivedEntities start', { level, equippedItems: currentLoot.filter(i => (i?.equipped !== false)).length, spells: currentSpells.length, suppressedKeys: Array.from(suppressed) });
      try {
        // Snapshot current spell meta to detect lost derived flags
        const dbgSpells = currentSpells.map((s: any, idx: number) => ({
          idx,
          id: String((s?.id_suggestion || '')).trim(),
          name: String((s?.name || '')).trim(),
          isDerived: !!(s?.grantedBy?.isDerived),
          derivedKey: (s?.grantedBy?.key || null),
          userEdited: !!(s?.grantedBy?.userEdited)
        }));
        console.log('[Derived][DBG] spells snapshot', dbgSpells);
        // Spell shapes: top-level vs properties
        const dbgSpellShapes = currentSpells.map((s: any) => ({
          id: s?.id_suggestion,
          levelTop: s?.level,
          isPassiveTop: s?.isPassive,
          castTypeTop: s?.castType,
          effectsTopLen: Array.isArray(s?.effects) ? s.effects.length : 0,
          effectsPropsLen: Array.isArray(s?.properties?.effects) ? s.properties.effects.length : 0
        }));
        console.log('[Derived][DBG] spell shapes (top vs props)', dbgSpellShapes);
      } catch {}

      // Helpers
      const isEquipped = (item: any) => (item?.equipped !== false);
      const getEffects = (host: any): any[] => {
        if (!host) return [];
        // Items: effects under properties.effects; Spells: effects flat
        if (Array.isArray(host?.effects)) return host.effects;
        const propsEff = host?.properties?.effects;
        return Array.isArray(propsEff) ? propsEff : [];
      };
      const ensureArray = <T>(arr: T[] | undefined | null): T[] => Array.isArray(arr) ? arr : [];
      const toKey = (target: 'SPELL' | 'ITEM', id?: string, inline?: any): string => {
        if (typeof id === 'string' && id.trim()) return `${target}:${id.trim().toLowerCase()}`;
        try { return `${target}:inline:${btoa(unescape(encodeURIComponent(JSON.stringify(inline || {}))).slice(0,64))}`; } catch { return `${target}:inline:unknown`; }
      };

      // 1) Collect active parents and their ADD_CHILD_ENTITY intents
      type ParentRef = { kind: 'ITEM' | 'SPELL'; id: string };
      type Intent = { key: string; target: 'SPELL' | 'ITEM'; id?: string; inline?: any; quantity?: number; parents: ParentRef[] };
      const intents = new Map<string, Intent>();

      const maybeAddIntent = (parent: ParentRef, eff: any) => {
        const t = String(eff?.type || '').trim().toUpperCase();
        if (!eff || t !== 'ADD_CHILD_ENTITY') { try { console.log('[Derived][INTENT] ignore effect type', { parent, type: t }); } catch {} return; }
        const p = eff?.properties || {};
        const target = (p?.target === 'ITEM' ? 'ITEM' : 'SPELL') as 'SPELL' | 'ITEM';
        const minLevel = Number(p?.minLevel ?? 0) || 0;
        if (level < minLevel) { try { console.log('[Derived][INTENT] skip due to minLevel', { parent, target, minLevel, level }); } catch {} return; }
        if (parent.kind === 'ITEM') {
          const we = (p?.whileEquipped !== false); // default true
          if (we) {
            // parent item must be equipped; enforced by caller selecting equipped items only
            try { console.log('[Derived][INTENT] item parent requires equipped (enforced upstream)', { parent }); } catch {}
          }
        }
        const childId = typeof p?.id === 'string' ? p.id : undefined;
        const inline = p?.inline;
        const key = typeof p?.uniqueKey === 'string' && p.uniqueKey.trim() ? p.uniqueKey.trim() : toKey(target, childId, inline);
        const quantity = Number(p?.quantity ?? 1) || 1;
        try {
          console.log('[Derived][INTENT] collected', {
            parent,
            target,
            childId,
            hasInline: !!inline,
            inlineType: typeof inline,
            inlineLevel: (inline && typeof inline === 'object') ? inline.level : undefined,
            minLevel,
            whileEquipped: p?.whileEquipped,
            key,
            quantity
          });
        } catch {}
        const prior = intents.get(key);
        if (prior) {
          // accumulate parents
          prior.parents.push(parent);
          // prefer explicit id, keep first inline fallback
          if (!prior.id && childId) prior.id = childId;
          if (!prior.inline && inline) prior.inline = inline;
          if (target === 'ITEM') prior.quantity = Math.max(prior.quantity || 1, quantity);
        } else {
          const payload: any = { key, target, id: childId, inline, quantity: target === 'ITEM' ? quantity : undefined, parents: [parent] };
          intents.set(key, payload as Intent);
        }
      };

      // Items as parents: only equipped items are active parents
      for (const it of currentLoot) {
        if (!isEquipped(it)) continue;
        const pid = String((it?.item_id_suggestion || it?.id_suggestion || '')).trim();
        if (!pid) continue;
        const effs = getEffects(it);
        for (const e of effs) maybeAddIntent({ kind: 'ITEM', id: pid }, e);
      }
      // Spells as parents: active only when either no TOGGLEABLE present, or TOGGLEABLE present and isActive === true
      for (const sp of currentSpells) {
        const sid = String((sp?.id_suggestion || '')).trim();
        if (!sid) continue;
        // Gate by TOGGLEABLE
        try {
          const effsAll = getEffects(sp);
          const hasToggle = Array.isArray(effsAll) && effsAll.some((e: any) => String(e?.type) === 'TOGGLEABLE');
          const active = hasToggle ? ((sp as any)?.isActive === true) : true;
          if (!active) {
            try { console.log('[Derived][PARENT] skip inactive toggled spell', { id: sid }); } catch {}
            continue; // inactive spell contributes nothing as a parent
          }
        } catch {}
        const effs = getEffects(sp);
        if (!effs.length) console.log('[Derived] spell has no effects ->', sid);
        else {
          try {
            const types = effs.map((e: any) => String(e?.type || '').trim().toUpperCase());
            const aceCount = types.filter((x: string) => x === 'ADD_CHILD_ENTITY').length;
            console.log('[Derived][PARENT] spell effects found', { id: sid, total: effs.length, types, addChildEntity: aceCount });
          } catch {}
        }
        for (const e of effs) maybeAddIntent({ kind: 'SPELL', id: sid }, e);
      }

      // 2) Materialize derived children set: spells and items separately
      const byKeySpells = new Map<string, any>();
      const byKeyItems = new Map<string, any>();

      // Index existing derived by key
      for (const sp of ensureArray(card.spells)) {
        const key: string | undefined = (sp as any)?.grantedBy?.key;
        if (key && typeof key === 'string') byKeySpells.set(key, sp);
      }
      for (const it of ensureArray(card.loot)) {
        const key: string | undefined = (it as any)?.grantedBy?.key;
        if (key && typeof key === 'string') byKeyItems.set(key, it);
      }
      try {
        console.log('[Derived][DBG] existing derived keys', {
          spells: Array.from(byKeySpells.keys()),
          items: Array.from(byKeyItems.keys())
        });
      } catch {}

      // DB lookup placeholder: leverage inline when present; otherwise keep minimal shell
      const resolveSpell = (id?: string, inline?: any) => {
        try {
          console.log('[Derived][RESOLVE_SPELL] choose source', {
            hasInline: !!inline,
            inlineType: typeof inline,
            id
          });
        } catch {}
        if (inline && typeof inline === 'object') {
          try { console.log('[Derived][RESOLVE_SPELL] using inline object', { level: inline.level, isPassive: inline?.isPassive }); } catch {}
          return { ...inline };
        }
        if (id) {
          // Minimal placeholder; DB upgrade handled elsewhere
          try { console.warn('[Derived][PLACEHOLDER] creating derived spell shell (no effects/template yet)', { id, parentCount: intents.size }); } catch {}
          try { console.log('[Derived][RESOLVE_SPELL] using placeholder from id', { id, level: 0 }); } catch {}
          return { id_suggestion: id, name: inline?.name || id, type: 'SPELL', level: 0, isPassive: true, template: '{{name}}', effects: [] };
        }
        try { console.warn('[Derived][RESOLVE_SPELL] no inline/id source -> null'); } catch {}
        return null;
      };
      const resolveItem = (id?: string, inline?: any, quantity?: number) => {
        const qty = Number(quantity ?? 1) || 1;
        try { console.log('[Derived][RESOLVE_ITEM] choose source', { hasInline: !!inline, id, qty }); } catch {}
        if (inline && typeof inline === 'object') return { ...inline, quantity: inline.quantity ?? qty };
        if (id) {
          try { console.warn('[Derived][PLACEHOLDER] creating derived item shell', { id, qty }); } catch {}
          return { item_id_suggestion: id, name: inline?.name || id, type: 'OTHER', quantity: qty, properties: { effects: [] }, template: inline?.template };
        }
        return null;
      };

      // 3) Build next arrays: start from non-derived + derived that still have parents; then apply intents
      const nonDerivedSpells = ensureArray(card.spells).filter(s => !(s as any)?.grantedBy?.isDerived);
      const nonDerivedItems = ensureArray(card.loot).filter(i => !(i as any)?.grantedBy?.isDerived);

      const nextSpells: any[] = [...nonDerivedSpells];
      const nextItems: any[] = [...nonDerivedItems];

      // Apply intents (dedup by key; update parents for existing derived; create missing)
      console.log('[Derived] intents count', intents.size);
      try {
        // Warn if any non-derived spell matches an intent id (likely lost grantedBy)
        const intentById = new Map<string, any>();
        intents.forEach((v: any) => { if (v.target === 'SPELL' && typeof v.id === 'string') intentById.set(String(v.id).trim().toLowerCase(), v); });
        const suspects = nonDerivedSpells
          .map((s: any, idx: number) => ({ idx, id: String((s?.id_suggestion || '')).trim().toLowerCase(), name: s?.name }))
          .filter(x => !!x.id && intentById.has(x.id));
        if (suspects.length) {
          console.warn('[Derived][WARN] Found non-derived spells that match derived intents (possible lost grantedBy):', suspects);
        }
      } catch {}
      intents.forEach((intent: any) => {
        // Skip creating suppressed derived children until parent is re-equipped (handled by clearing suppressions on re-equip elsewhere)
        if (suppressed.has(intent.key)) { try { console.warn('[Derived][SUPPRESSED] skip creating derived child due to suppression', intent.key); } catch {} return; }
        if (intent.target === 'SPELL') {
          const existing = byKeySpells.get(intent.key);
          if (existing) {
            console.log('[Derived] keep existing derived spell for key', intent.key);
            nextSpells.push({ ...existing, grantedBy: { isDerived: true, key: intent.key, parents: intent.parents, suggestionId: intent.id, userEdited: (existing as any)?.grantedBy?.userEdited === true } });
          } else {
            const base = resolveSpell(intent.id, intent.inline);
            console.log('[Derived] create derived spell placeholder for key', intent.key, '->', !!base);
            if (base) {
              try { console.log('[Derived] derived SPELL base summary', { key: intent.key, level: (base as any)?.level, levelType: typeof (base as any)?.level, isPassive: (base as any)?.isPassive }); } catch {}
              nextSpells.push({ ...base, grantedBy: { isDerived: true, key: intent.key, parents: intent.parents, suggestionId: intent.id } });
            }
          }
        } else {
          const existing = byKeyItems.get(intent.key);
          if (existing) {
            const qty = Number(intent.quantity ?? (existing as any)?.quantity ?? 1) || 1;
            console.log('[Derived] keep existing derived item for key', intent.key, 'qty=', qty);
            nextItems.push({ ...existing, quantity: qty, grantedBy: { isDerived: true, key: intent.key, parents: intent.parents, suggestionId: intent.id, userEdited: (existing as any)?.grantedBy?.userEdited === true } });
          } else {
            const base = resolveItem(intent.id, intent.inline, intent.quantity);
            console.log('[Derived] create derived item placeholder for key', intent.key, 'qty=', intent.quantity, '->', !!base);
            if (base) nextItems.push({ ...base, grantedBy: { isDerived: true, key: intent.key, parents: intent.parents, suggestionId: intent.id } });
          }
        }
      });

      // Return normalized card
      try {
        const derivedSpellsDebug = nextSpells
          .filter((s: any) => !!(s?.grantedBy?.isDerived))
          .map((s: any) => ({ id: s?.id_suggestion, tplLen: (s?.template ? String(s.template).length : 0), effTop: Array.isArray(s?.effects) ? s.effects.length : -1, effProps: Array.isArray(s?.properties?.effects) ? s.properties.effects.length : -1 }));
        console.log('[Derived] normalized counts', { spells: nextSpells.length, items: nextItems.length, derivedSpells: derivedSpellsDebug });
      } catch {}
      return { ...card, loot: nextItems, spells: nextSpells } as PlayerCard;
    } catch {
      return card;
    }
  }

  /**
   * Idempotently attach/remove child effects onto items/spells based on ADD_CHILD_EFFECT intents
   * found on equipped items and all spells. Mirrors ADD_CHILD_ENTITY but targets Effect arrays.
   */
  private applyDerivedChildEffects(card: PlayerCard): PlayerCard {
    try {
      if (!card) return card;
      const level = Number((card as any)?.level ?? 1) || 1;
      const suppressed: Set<string> = new Set(Array.isArray((card as any)?.suppressedDerivedKeys) ? (card as any).suppressedDerivedKeys : []);

      const currentLoot: any[] = Array.isArray((card as any)?.loot) ? [...(card as any).loot] : [];
      const currentSpells: any[] = Array.isArray((card as any)?.spells) ? [...(card as any).spells] : [];

      // Helpers
      const isEquipped = (item: any) => (item?.equipped !== false);
      const getEffects = (host: any): any[] => {
        if (!host) return [];
        if (Array.isArray(host?.effects)) return host.effects;
        const propsEff = host?.properties?.effects;
        return Array.isArray(propsEff) ? propsEff : [];
      };
      const setEffects = (host: any, next: any[]): any => {
        if (!host) return host;
        if (Array.isArray(host?.effects)) return { ...host, effects: next };
        const props = { ...(host?.properties || {}), effects: next };
        return { ...host, properties: props };
      };
      const entityId = (host: any): string => String((host?.item_id_suggestion || host?.id_suggestion || '')).trim();
      const getTags = (host: any): string[] => Array.isArray((host as any)?._effectiveTags) ? (host as any)._effectiveTags : [];

      type ParentRef = { kind: 'ITEM' | 'SPELL'; id: string };
      type Intent = {
        uniqueBaseKey: string; // base key per effect identity
        whileEquipped: boolean;
        minLevel: number;
        target: 'ITEM' | 'SPELL' | 'BOTH';
        match: { anyOf?: string[]; allOf?: string[]; noneOf?: string[] };
        child: { type: string; properties?: any; id?: string; isSystemEffect?: boolean };
        parentEffectName?: string; // display name from the ADD_CHILD_EFFECT on the parent
        parents: ParentRef[];
      };

      const intents: Intent[] = [];
      const normTags = (arr: any): string[] => (Array.isArray(arr) ? arr : []).map((t: any) => String(t || '').trim().toLowerCase());

      const pushIntent = (parent: ParentRef, eff: any) => {
        if (!eff || String(eff?.type) !== 'ADD_CHILD_EFFECT') return;
        const p = eff?.properties || {};
        const target = (p?.target === 'ITEM' || p?.target === 'SPELL' || p?.target === 'BOTH') ? p.target : 'ITEM';
        const minLevel = Number(p?.minLevel ?? 0) || 0;
        if (level < minLevel) return;
        if (parent.kind === 'ITEM') {
          const we = (p?.whileEquipped !== false); // default true for items
          if (we) {
            // require equipped; enforcement by selecting only equipped parents below
          }
        }
        const match = {
          anyOf: normTags(p?.match?.anyOf),
          allOf: normTags(p?.match?.allOf),
          noneOf: normTags(p?.match?.noneOf)
        };
        const child = {
          type: String(p?.child?.type || ''),
          properties: p?.child?.properties || {},
          id: p?.child?.id,
          isSystemEffect: !!p?.child?.isSystemEffect
        };
        if (!child.type) return;
        const parentEffectName = (typeof eff?.name === 'string' && eff.name.trim()) ? String(eff.name).trim() : undefined;
        const baseKey = typeof p?.uniqueKey === 'string' && p.uniqueKey.trim()
          ? p.uniqueKey.trim()
          : `EFF:${child.type}:${btoa(unescape(encodeURIComponent(JSON.stringify(child.properties || {}))).slice(0,64))}`;
        // Accumulate intents by same base identity
        const prior = intents.find(i => i.uniqueBaseKey === baseKey && i.target === target);
        if (prior) {
          prior.parents.push(parent);
          // Prefer first non-empty parent name
          if (!prior.parentEffectName && parentEffectName) prior.parentEffectName = parentEffectName;
        } else {
          intents.push({ uniqueBaseKey: baseKey, whileEquipped: (p?.whileEquipped !== false), minLevel, target, match, child, parentEffectName, parents: [parent] });
        }
      };

      // Collect intents from equipped items
      for (const it of currentLoot) {
        if (!isEquipped(it)) continue;
        const pid = entityId(it);
        if (!pid) continue;
        const effs = getEffects(it);
        for (const e of effs) pushIntent({ kind: 'ITEM', id: pid }, e);
      }
      // Collect intents from spells, gated by TOGGLEABLE/isActive
      for (const sp of currentSpells) {
        const sid = entityId(sp);
        if (!sid) continue;
        try {
          const effsAll = getEffects(sp);
          const hasToggle = Array.isArray(effsAll) && effsAll.some((e: any) => String(e?.type) === 'TOGGLEABLE');
          const active = hasToggle ? ((sp as any)?.isActive === true) : true;
          if (!active) {
            continue; // inactive spell contributes nothing as a parent
          }
        } catch {}
        const effs = getEffects(sp);
        for (const e of effs) pushIntent({ kind: 'SPELL', id: sid }, e);
      }

      const matchesSpec = (tags: string[], spec: { anyOf?: string[]; allOf?: string[]; noneOf?: string[] }): boolean => {
        const set = new Set(tags || []);
        if (Array.isArray(spec?.allOf) && spec.allOf.length) {
          for (const t of spec.allOf) { if (!set.has(t)) return false; }
        }
        if (Array.isArray(spec?.noneOf) && spec.noneOf.length) {
          for (const t of spec.noneOf) { if (set.has(t)) return false; }
        }
        if (Array.isArray(spec?.anyOf) && spec.anyOf.length) {
          let ok = false; for (const t of spec.anyOf) { if (set.has(t)) { ok = true; break; } }
          if (!ok) return false;
        }
        return true;
      };

      // For each target entity, build next effects array
      const rebuild = (host: any): any => {
        const eid = entityId(host);
        if (!eid) return host;
        const tags = getTags(host);
        const baseEffs = getEffects(host);
        const nonDerived = baseEffs.filter((e: any) => !(e?.grantedBy?.isDerivedEffect));
        const existingDerivedByKey = new Map<string, any>();
        baseEffs.forEach((e: any) => { const k = e?.grantedBy?.key; if (e?.grantedBy?.isDerivedEffect && typeof k === 'string') existingDerivedByKey.set(k, e); });

        const fromIntents: any[] = [];
        // Track which derived effects are newly created this pass (for template updates)
        const newlyAddedDerivedIds: string[] = [];
        intents.forEach(intent => {
          const appliesHere = (intent.target === 'BOTH')
            || (intent.target === 'ITEM' && !!host?.properties)
            || (intent.target === 'SPELL' && Array.isArray(host?.effects));
          if (!appliesHere) return;
          if (!matchesSpec(tags, intent.match)) return;
          const key = `${intent.uniqueBaseKey}::${eid}`;
          if (suppressed.has(key)) return;
          const existing = existingDerivedByKey.get(key);
          if (existing) {
            // Keep existing, update parents list; preserve userEdited
            fromIntents.push({ ...existing, grantedBy: { ...existing.grantedBy, parents: intent.parents } });
          } else {
            const childId = intent.child.id || `derived_${intent.child.type}_${Date.now()}_${Math.random().toString(36).slice(2,7)}`;
            // If parent ADD_CHILD_EFFECT has a display name, use it for the child; otherwise fall back to type
            const parentDisplayName = (typeof intent.parentEffectName === 'string' && intent.parentEffectName.trim())
              ? intent.parentEffectName.trim()
              : ((): string => {
                  try {
                    const injected = intent?.child?.properties?.__parentName;
                    return (typeof injected === 'string' && injected.trim()) ? injected.trim() : intent.child.type;
                  } catch { return intent.child.type; }
                })();
            fromIntents.push({
              id: childId,
              name: parentDisplayName,
              type: intent.child.type,
              description: '',
              properties: intent.child.properties || {},
              isSystemEffect: intent.child.isSystemEffect !== false,
              order: (nonDerived.length + fromIntents.length + 1),
              grantedBy: { isDerivedEffect: true, key, parents: intent.parents }
            });
            newlyAddedDerivedIds.push(childId);
          }
        });

        const nextEffects = [...nonDerived, ...fromIntents];

        // --- Keep item/spell template in sync with derived inline combat effects (DAMAGE/HEALING) ---
        try {
          // Helpers local to this rebuild
          const escapeRegExp = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
          const hasPlaceholder = (tpl: string, id: string) => {
            const re = new RegExp(`\\{\\{\\s*${escapeRegExp(id)}\\s*\\}}`);
            return re.test(tpl);
          };
          const removePlaceholder = (tpl: string, id: string) => {
            const re = new RegExp(`\\{\\{\\s*${escapeRegExp(id)}\\s*\\}}`, 'g');
            let out = String(tpl || '').replace(re, '');
            // normalize leftover whitespace
            out = out
              .replace(/\s{2,}/g, ' ')
              .replace(/\s+([,.!?;:])/g, '$1')
              .replace(/\(\s+/g, '(')
              .replace(/\s+\)/g, ')')
              .trim();
            return out;
          };
          const shouldAutoInsert = (type: any) => String(type) === 'DAMAGE' || String(type) === 'HEALING';

          // Current template string on host
          let nextTemplate: string = String((host as any)?.template || '');

          // 1) Remove placeholders for derived effects that are disappearing
          const prevDerivedIds = baseEffs
            .filter((e: any) => (e?.grantedBy?.isDerivedEffect))
            .map((e: any) => String(e?.id || '').trim())
            .filter(Boolean);
          const nextDerivedIds = nextEffects
            .filter((e: any) => (e?.grantedBy?.isDerivedEffect))
            .map((e: any) => String(e?.id || '').trim())
            .filter(Boolean);
          const nextDerivedIdSet = new Set(nextDerivedIds);
          prevDerivedIds.forEach(id => {
            if (!nextDerivedIdSet.has(id)) {
              nextTemplate = removePlaceholder(nextTemplate, id);
            }
          });

          // 2) Append placeholders for newly added derived inline effects (DAMAGE/HEALING)
          const addedDerivedInlineIds = fromIntents
            .filter((e: any) => newlyAddedDerivedIds.includes(e?.id) && shouldAutoInsert(e?.type))
            .map((e: any) => String(e?.id));
          addedDerivedInlineIds.forEach(id => {
            if (!hasPlaceholder(nextTemplate, id)) {
              nextTemplate = (nextTemplate || '{{name}}') + ` {{${id}}}`;
            }
          });

          // 3) Also ensure any existing derived inline effects that somehow lack placeholders are appended once
          const existingDerivedInlineIds = nextEffects
            .filter((e: any) => (e?.grantedBy?.isDerivedEffect) && shouldAutoInsert(e?.type))
            .map((e: any) => String(e?.id));
          existingDerivedInlineIds.forEach(id => {
            if (!hasPlaceholder(nextTemplate, id)) {
              nextTemplate = (nextTemplate || '{{name}}') + ` {{${id}}}`;
            }
          });

          // 4) Special handling for derived ATTACK_STAT: place immediately after the first ATTACK_STAT placeholder
          //    If no ATTACK_STAT placeholder exists, place after PROFICIENCY; else after D20_ROLL; else append at end.
          try {
            const escapeId = (id: string) => id.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
            const findFirstPlaceholderIdByType = (type: string): string | null => {
              const matches = Array.from(String(nextTemplate || '').matchAll(/\{\{([^}]+)\}\}/g));
              for (const m of matches) {
                const pid = String(m[1]).trim();
                const eff = (nextEffects as any[]).find((entry: any) => String((entry as any)?.id) === pid);
                if (eff && String((eff as any)?.type) === type) {
                  return pid;
                }
              }
              return null;
            };
            const insertAfterPlaceholder = (tpl: string, anchorId: string, newId: string): string => {
              if (!tpl || !anchorId || !newId) return tpl;
              const re = new RegExp(`\\{\\{\\s*${escapeId(anchorId)}\\s*\\}}`);
              // Insert as "+{{newId}}" immediately after the anchor placeholder
              return String(tpl).replace(re, (match: string) => `${match}+{{${newId}}}`);
            };

            // Collect derived ATTACK_STAT ids that are missing from the template
            const newlyAddedAttackIds: string[] = fromIntents
              .filter((e: any) => newlyAddedDerivedIds.includes(String(e?.id)) && String(e?.type) === 'ATTACK_STAT')
              .map((e: any) => String(e?.id));
            const existingMissingAttackIds: string[] = nextEffects
              .filter((e: any) => (e?.grantedBy?.isDerivedEffect) && String(e?.type) === 'ATTACK_STAT' && !hasPlaceholder(nextTemplate, String(e?.id)))
              .map((e: any) => String(e?.id));
            const pendingAttackIds: string[] = Array.from(new Set([...newlyAddedAttackIds, ...existingMissingAttackIds]));

            if (pendingAttackIds.length > 0) {
              // Determine anchor ids in priority order
              const baseAttackAnchor = findFirstPlaceholderIdByType('ATTACK_STAT');
              const profAnchor = findFirstPlaceholderIdByType('PROFICIENCY');
              const d20Anchor = findFirstPlaceholderIdByType('D20_ROLL');

              for (const derivedId of pendingAttackIds) {
                if (hasPlaceholder(nextTemplate, derivedId)) continue;
                if (baseAttackAnchor) {
                  nextTemplate = insertAfterPlaceholder(nextTemplate, baseAttackAnchor, derivedId);
                  continue;
                }
                if (profAnchor) {
                  nextTemplate = insertAfterPlaceholder(nextTemplate, profAnchor, derivedId);
                  continue;
                }
                if (d20Anchor) {
                  nextTemplate = insertAfterPlaceholder(nextTemplate, d20Anchor, derivedId);
                  continue;
                }
                // Fallback: append at end with a leading plus
                nextTemplate = (nextTemplate || '{{name}}') + ` +{{${derivedId}}}`;
              }
            }
          } catch {}

          // Return host with updated effects and template
          if (Array.isArray(host?.effects)) {
            return { ...host, effects: nextEffects, template: nextTemplate };
          } else {
            const props = { ...(host?.properties || {}), effects: nextEffects };
            return { ...host, properties: props, template: nextTemplate };
          }
        } catch {
          // Fallback: effects only
          return setEffects(host, nextEffects);
        }
      };

      const nextLoot = currentLoot.map(rebuild);
      const nextSpells = currentSpells.map(rebuild);
      return { ...(card as any), loot: nextLoot, spells: nextSpells } as PlayerCard;
    } catch {
      return card;
    }
  }

  /** Capture suppression when user deletes a derived child effect from an entity. */
  private captureSuppressedChildEffects(prev: PlayerCard | null, next: PlayerCard): PlayerCard {
    try {
      if (!prev || !next) return next;
      const prevLoot: any[] = Array.isArray((prev as any).loot) ? (prev as any).loot : [];
      const nextLoot: any[] = Array.isArray((next as any).loot) ? (next as any).loot : [];
      const prevSpells: any[] = Array.isArray((prev as any).spells) ? (prev as any).spells : [];
      const nextSpells: any[] = Array.isArray((next as any).spells) ? (next as any).spells : [];
      const suppressed: Set<string> = new Set(Array.isArray((prev as any)?.suppressedDerivedKeys) ? (prev as any).suppressedDerivedKeys : []);

      const indexById = (arr: any[]) => {
        const map = new Map<string, any>();
        for (const h of arr) { const id = String((h?.item_id_suggestion || h?.id_suggestion || '')).trim(); if (id) map.set(id, h); }
        return map;
      };
      const prevItems = indexById(prevLoot); const nextItems = indexById(nextLoot);
      const prevSpMap = indexById(prevSpells); const nextSpMap = indexById(nextSpells);

      const collectSuppressed = (before: any, after: any) => {
        if (!before || !after) return;
        const beforeEff = Array.isArray(before?.effects) ? before.effects : (Array.isArray(before?.properties?.effects) ? before.properties.effects : []);
        const afterEff = Array.isArray(after?.effects) ? after.effects : (Array.isArray(after?.properties?.effects) ? after.properties.effects : []);
        const beforeKeys = new Set((beforeEff || []).map((e: any) => (e?.grantedBy?.isDerivedEffect && typeof e?.grantedBy?.key === 'string') ? e.grantedBy.key : null).filter(Boolean));
        const afterKeys = new Set((afterEff || []).map((e: any) => (e?.grantedBy?.isDerivedEffect && typeof e?.grantedBy?.key === 'string') ? e.grantedBy.key : null).filter(Boolean));
        beforeKeys.forEach(k => { if (!afterKeys.has(k)) suppressed.add(k as string); });
      };

      // Compare items
      nextItems.forEach((after, id) => collectSuppressed(prevItems.get(id), after));
      // Compare spells
      nextSpMap.forEach((after, id) => collectSuppressed(prevSpMap.get(id), after));

      const out: any = { ...next };
      out.suppressedDerivedKeys = Array.from(suppressed);
      return out as PlayerCard;
    } catch {
      return next;
    }
  }

  /** After saving, asynchronously upgrade derived placeholders with DB-backed definitions when possible. */
  private upgradeDerivedFromDb(): void {
    try {
      const current = this.playerCardState();
      if (!current) return;
      const suppressed: Set<string> = new Set(Array.isArray((current as any)?.suppressedDerivedKeys) ? (current as any).suppressedDerivedKeys : []);
      const campaignId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
      const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
      console.log('[Derived/DB] upgrade start', { campaignId, playerCardId, hasCampaignId: !!campaignId, hasPlayerCardId: Number.isFinite(playerCardId) });
      const pendingSpellUpgrades: Array<Promise<any>> = [];
      const pendingItemUpgrades: Array<Promise<any>> = [];

      const nextSpells = Array.isArray(current.spells) ? [...current.spells] : [];
      try {
        const dbg = nextSpells
          .map((s: any, idx: number) => ({ idx, id: s?.id_suggestion, derived: !!(s as any)?.grantedBy?.isDerived, tlen: (s?.template ? String(s.template).length : 0) }))
          .filter(x => x.derived);
        console.log('[Derived/DB] current derived spells before upgrade', dbg);
      } catch {}
      const nextItems = Array.isArray(current.loot) ? [...current.loot] : [];

      // Build upgrade tasks
      nextSpells.forEach((sp, idx) => {
        const meta: any = (sp as any)?.grantedBy;
        if (!meta?.isDerived) return;
        if (meta?.userEdited === true) return; // do not upgrade user-edited derived entries
        if (typeof meta?.key === 'string' && suppressed.has(meta.key)) return; // suppressed
        if (typeof meta?.suggestionId === 'string' && meta.suggestionId) {
          if (!campaignId || !Number.isFinite(playerCardId)) {
            console.warn('[Derived/DB] skip suggestion lookup for spell (missing ids)', { idx, suggestionId: meta.suggestionId });
          } else {
            pendingSpellUpgrades.push(this.catalog.getBySuggestion(meta.suggestionId, campaignId, playerCardId).toPromise().then(db => ({ kind: 'SPELL', idx, db })).catch(() => null));
          }
        }
      });
      nextItems.forEach((it, idx) => {
        const meta: any = (it as any)?.grantedBy;
        if (!meta?.isDerived) return;
        if (meta?.userEdited === true) return; // do not upgrade user-edited derived entries
        if (typeof meta?.key === 'string' && suppressed.has(meta.key)) return; // suppressed
        if (typeof meta?.suggestionId === 'string' && meta.suggestionId) {
          if (!campaignId || !Number.isFinite(playerCardId)) {
            console.warn('[Derived/DB] skip suggestion lookup for item (missing ids)', { idx, suggestionId: meta.suggestionId });
          } else {
            pendingItemUpgrades.push(this.catalog.getBySuggestion(meta.suggestionId, campaignId, playerCardId).toPromise().then(db => ({ kind: 'ITEM', idx, db })).catch(() => null));
          }
        }
      });

      const all = [...pendingSpellUpgrades, ...pendingItemUpgrades];
      console.log('[Derived/DB] planned upgrades', { spells: pendingSpellUpgrades.length, items: pendingItemUpgrades.length });
      if (!all.length) return;

      Promise.all(all).then(results => {
        const cur = this.playerCardState();
        if (!cur) return;
        let spells = Array.isArray(cur.spells) ? [...cur.spells] : [];
        let items = Array.isArray(cur.loot) ? [...cur.loot] : [];

        results.forEach(res => {
          if (!res || !res.db) return;
          if (res.kind === 'SPELL') {
            const old = spells[res.idx] as any;
            if (!old) return;
            // Preserve grantedBy and UI-only flags
            const preservedMeta = (old as any)?.grantedBy;
            const resolvedId = (res.db as any)?.id_suggestion || (res.db as any)?.item_id_suggestion || (res.db as any)?.itemIdSuggestion || (old as any)?.id_suggestion;
            const resolvedEffects = Array.isArray((res.db as any)?.effects) ? (res.db as any).effects : (Array.isArray((res.db as any)?.properties?.effects) ? (res.db as any).properties.effects : []);
            const oldTpl = String((old as any)?.template || '');
            const newTpl = String((res.db as any)?.template || '');
            console.log('[Derived/DB] merging spell idx=', res.idx, {
              resolvedId,
              type: (res.db as any)?.type,
              effectsLen: Array.isArray(resolvedEffects) ? resolvedEffects.length : -1,
              oldTemplateLen: oldTpl.length,
              newTemplateLen: newTpl.length,
              oldTemplatePreview: oldTpl.slice(0, 60),
              newTemplatePreview: newTpl.slice(0, 60)
            });
            try { console.log('[Derived/DB] spell raw keys', Object.keys(res.db || {})); } catch {}
            const incomingTemplate = (res.db as any)?.template;
            const safeTemplate = (typeof incomingTemplate === 'string' && incomingTemplate.length > 0)
              ? incomingTemplate
              : (typeof (old as any)?.template === 'string' ? (old as any).template : undefined);
            // Normalize flags from either top-level or properties
            const normIsPassive = (typeof (res.db as any)?.isPassive === 'boolean')
              ? (res.db as any).isPassive
              : (typeof (res.db as any)?.properties?.isPassive === 'boolean' ? (res.db as any).properties.isPassive : false);
            const normCastTypeRaw = (typeof (res.db as any)?.castType === 'string')
              ? (res.db as any).castType
              : (typeof (res.db as any)?.properties?.castType === 'string' ? (res.db as any).properties.castType : undefined);
            const normCastType = normIsPassive ? undefined : (normCastTypeRaw || 'utility');

            // Resolve level from DB (prefer top-level, then properties), fallback to old
            const dbLevelTop = typeof (res.db as any)?.level === 'number' ? (res.db as any).level : undefined;
            const dbLevelProps = typeof (res.db as any)?.properties?.level === 'number' ? (res.db as any).properties.level : undefined;
            const oldLevel = typeof (old as any)?.level === 'number' ? (old as any).level : undefined;
            const levelSource = (dbLevelTop != null) ? 'db.top' : ((dbLevelProps != null) ? 'db.props' : ((oldLevel != null) ? 'old' : 'default'));
            const mergedLevel = (dbLevelTop != null) ? dbLevelTop : ((dbLevelProps != null) ? dbLevelProps : ((oldLevel != null) ? oldLevel : 0));

            // Avoid duplicating level/isPassive/castType inside properties
            const mergedPropsRaw = ((res.db as any)?.properties && typeof (res.db as any).properties === 'object') ? { ...(res.db as any).properties } : {};
            if (typeof (mergedPropsRaw as any).level === 'number') delete (mergedPropsRaw as any).level;
            if (typeof (mergedPropsRaw as any).isPassive === 'boolean') delete (mergedPropsRaw as any).isPassive;
            if (typeof (mergedPropsRaw as any).castType === 'string') delete (mergedPropsRaw as any).castType;

            const merged = { ...res.db, id_suggestion: resolvedId, level: mergedLevel, template: safeTemplate, effects: resolvedEffects, properties: mergedPropsRaw, grantedBy: preservedMeta, isPassive: normIsPassive, ...(normCastType ? { castType: normCastType } : {}) } as any;
            try { console.log('[Derived/DB] normalized flags for spell', { idx: res.idx, id: resolvedId, isPassive: merged.isPassive, castType: merged.castType, level: mergedLevel, levelSource }); } catch {}
            // Preserve armor pills toggles
            if (typeof (old as any)?.armorAsMainEquipped !== 'undefined') merged.armorAsMainEquipped = (old as any).armorAsMainEquipped;
            if (typeof (old as any)?.armorAsMainEquippedAt !== 'undefined') merged.armorAsMainEquippedAt = (old as any).armorAsMainEquippedAt;
            spells[res.idx] = merged;
          } else {
            const old = items[res.idx] as any;
            if (!old) return;
            const preservedMeta = (old as any)?.grantedBy;
            const qty = typeof old?.quantity === 'number' ? old.quantity : 1;
            const resolvedId = (res.db as any)?.item_id_suggestion || (res.db as any)?.id_suggestion || (res.db as any)?.itemIdSuggestion || (old as any)?.item_id_suggestion;
            const resolvedEffects = Array.isArray((res.db as any)?.properties?.effects) ? (res.db as any).properties.effects : [];
            console.log('[Derived/DB] merging item idx=', res.idx, {
              resolvedId,
              type: (res.db as any)?.type,
              effectsLen: Array.isArray(resolvedEffects) ? resolvedEffects.length : -1
            });
            const merged = { ...res.db, item_id_suggestion: resolvedId, quantity: qty, properties: { ...(res.db as any)?.properties || {}, effects: resolvedEffects }, grantedBy: preservedMeta } as any;
            // Preserve equipped flags
            if (typeof old?.equipped !== 'undefined') merged.equipped = old.equipped;
            if (typeof old?.equippedAt !== 'undefined') merged.equippedAt = old.equippedAt;
            items[res.idx] = merged;
          }
        });

        // Save upgraded state only if anything changed
        this.playerCardState.set({ ...cur, spells, loot: items });
        this.persistHeroJson(JSON.stringify({ ...cur, spells, loot: items }));
        console.log('[Derived/DB] upgrade complete', { spells: spells.length, items: items.length });
      }).catch(() => {});
    } catch {}
  }

  private refreshServerMechanics(level: number, abilities: any): void {
    const plain: { [k: string]: number } = {
      str: Number(abilities?.str ?? 0),
      dex: Number(abilities?.dex ?? 0),
      con: Number(abilities?.con ?? 0),
      int: Number(abilities?.int ?? 0),
      wis: Number(abilities?.wis ?? 0),
      cha: Number(abilities?.cha ?? 0)
    };
    this.mechanics.compute(level ?? 1, plain).pipe(take(1)).subscribe({
      next: res => this.serverMechanics$.set(res),
      error: () => this.serverMechanics$.set(null)
    });
  }

  // ===== Autosave (debounced) =====
  private _autosaveTimer: any = null;
  private scheduleAutosave(card: PlayerCard): void {
    try { if (this._autosaveTimer) clearTimeout(this._autosaveTimer); } catch {}
    this._autosaveTimer = setTimeout(() => {
      try {
        if (this.isHydrating) {
          try { console.log('[Autosave] skip: still hydrating from backend'); } catch {}
          return;
        }
        if (!this.auth.isAuthenticated()) {
          try { console.log('[Autosave] skip: not authenticated'); } catch {}
          return;
        }
        const activeSaveId = this.saves.activeSaveId();
        try { console.log('[Autosave] firing. activeSaveId=', activeSaveId || 'none'); } catch {}
        const payload = {
          id: activeSaveId || (typeof crypto !== 'undefined' && (crypto as any).randomUUID ? (crypto as any).randomUUID() : ('id-' + Math.random().toString(36).slice(2) + Date.now().toString(36))),
          name: (card as any)?.name || 'Unnamed Character',
          lastPlayed: Date.now(),
          playerCardJson: JSON.stringify(this.sanitizePlayerCardForBackend(card))
        } as any;
        if (!activeSaveId) {
          this.saves.setActiveSaveId(payload.id);
        }
        this.saves.createOrUpdate(payload).subscribe({
          next: () => {},
          error: (err: any) => {
            // If 403, the campaign was likely deleted; clear stale ACTIVE_SAVE_ID
            if (err?.status === 403) {
              try {
                console.warn('[Autosave] 403 error, clearing stale ACTIVE_SAVE_ID');
                sessionStorage.removeItem(sessionStorageKeys.ACTIVE_SAVE_ID as any);
                this.saves.setActiveSaveId(null);
              } catch {}
            }
          }
        });
      } catch {}
    }, 750);
  }

  /** Remove editor-only fields (like effect.description) before sending snapshots to backend. */
  private sanitizePlayerCardForBackend(card: PlayerCard): PlayerCard {
    const sanitizeEffect = (eff: any) => {
      if (!eff || typeof eff !== 'object') return eff;
      const { description, ...rest } = eff as any;
      return { ...rest };
    };
    const sanitizeItem = (it: any) => {
      if (!it || typeof it !== 'object') return it;
      const props = (it as any).properties;
      if (props && typeof props === 'object' && Array.isArray((props as any).effects)) {
        const nextEffects = (props as any).effects.map(sanitizeEffect);
        const nextProps = { ...props, effects: nextEffects } as any;
        return { ...it, properties: nextProps } as any;
      }
      return it;
    };
    const sanitizeSpell = (sp: any) => {
      if (!sp || typeof sp !== 'object') return sp;
      if (Array.isArray((sp as any).effects)) {
        const nextEffects = (sp as any).effects.map(sanitizeEffect);
        return { ...sp, effects: nextEffects } as any;
      }
      return sp;
    };
    const nextLoot = Array.isArray((card as any)?.loot) ? (card as any).loot.map(sanitizeItem) : [];
    const nextSpells = Array.isArray((card as any)?.spells) ? (card as any).spells.map(sanitizeSpell) : [];

    // Sanitize skills: remove 'prof' key if present (LLM artifact that breaks backend)
    let nextSkills = (card as any)?.skills;
    if (nextSkills && typeof nextSkills === 'object') {
      const { prof, ...rest } = nextSkills;
      nextSkills = rest;
    }

    // Attach derived chargesOverview for serialization only (exclude unlimited and max=0; sort by id)
    const overview = this.computeChargesOverview({ ...(card as any), loot: nextLoot, spells: nextSpells } as PlayerCard);

    return { ...(card as any), loot: nextLoot, spells: nextSpells, skills: nextSkills, chargesOverview: overview } as PlayerCard;
  }

  /** Public wrapper for sanitizing a player card before persistence. */
  public getSanitizedPlayerCardForBackend(card: PlayerCard): PlayerCard {
    return this.sanitizePlayerCardForBackend(card);
  }

  /** Compute simplified charges overview from current card state (derived; excludes unlimited and max=0). */
  private computeChargesOverview(card: PlayerCard): Array<{ id: string; effectId: string; used: number; max: number }> {
    try {
      if (!card) return [];
      const level = Number((card as any)?.level ?? 1);
      const abilityModifiers = (() => {
        const src = (card as any)?.abilities || {};
        const out: { [k: string]: number } = {};
        const keys = ['str','dex','con','int','wis','cha'];
        for (const k of keys) {
          const v = Number((src as any)?.[k] ?? 10);
          out[k] = Math.floor((v - 10) / 2);
        }
        return out;
      })();
      const pb = this.getProficiencyBonus(level);

      const entries: Array<{ id: string; effectId: string; used: number; max: number }> = [];

      const pushFromEffects = (parentId: string, effs: any[]) => {
        if (!parentId || !Array.isArray(effs)) return;
        for (const e of effs) {
          if (!e || String(e?.type) !== 'CHARGES') continue;
          const max = this.chargesService.computeMax((e?.properties || {}), { level, abilityModifiers, proficiencyBonus: pb });
          if (max === 'unlimited') continue;
          const m = Number(max || 0);
          if (!Number.isFinite(m) || m <= 0) continue;
          const used = Number(e?.properties?.chargesUsed ?? 0);
          const effectId = String(e?.id || '').trim();
          if (!effectId) continue;
          entries.push({
            id: String(parentId).trim(),
            effectId,
            used: Number.isFinite(used) ? Math.max(0, Math.floor(used)) : 0,
            max: m
          });
        }
      };

      const spells = Array.isArray((card as any)?.spells) ? (card as any).spells : [];
      for (const sp of spells) {
        const parentId = String((sp as any)?.id_suggestion || '').trim();
        if (!parentId) continue;
        const effs = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
        pushFromEffects(parentId, effs);
      }

      const loot = Array.isArray((card as any)?.loot) ? (card as any).loot : [];
      for (const it of loot) {
        const parentId = String(((it as any)?.item_id_suggestion || (it as any)?.id_suggestion) || '').trim();
        if (!parentId) continue;
        const effs = Array.isArray((it as any)?.properties?.effects) ? (it as any).properties.effects : [];
        pushFromEffects(parentId, effs);
      }

      entries.sort((a, b) => a.id.localeCompare(b.id));
      return entries;
    } catch {
      return [];
    }
  }

  /** Mark the next update as a manual edit to trigger immediate save. */
  public markManualEdit(): void {
    this._immediateSaveHint = 'manual';
  }

  public resetLocalSnapshots(): void {
    try {
      this.playerCardState.set(null);
      this.sessionStorageService.removeItem(sessionStorageKeys.HERO);
      this.sessionStorageService.removeItem(sessionStorageKeys.HERO_SCOPE);
      this.sessionStorageService.removeItem(sessionStorageKeys.PLAYER_CARD_ID);
    } catch {}
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.removeItem(sessionStorageKeys.HERO as any);
        localStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
        localStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      }
    } catch {}
  }

  /** Ensure spells with TOGGLEABLE effect have explicit isActive; default strictly from defaultOn (else false). */
  private normalizeSpellToggleDefaults(card: PlayerCard): PlayerCard {
    try {
      if (!card || !Array.isArray((card as any)?.spells)) return card;
      const nextSpells = (card as any).spells.map((sp: any) => {
        try {
          const effs = Array.isArray(sp?.effects) ? sp.effects : (Array.isArray(sp?.properties?.effects) ? sp.properties.effects : []);
          const hasToggle = Array.isArray(effs) && effs.some((e: any) => String(e?.type) === 'TOGGLEABLE');
          if (!hasToggle) return sp;
          if (typeof sp?.isActive === 'boolean') return sp;
          const toggle = Array.isArray(effs) ? effs.find((e: any) => String(e?.type) === 'TOGGLEABLE') : null;
          const raw = (toggle as any)?.properties?.defaultOn;
          const def = (typeof raw === 'boolean') ? raw : (typeof raw === 'string' ? raw.trim().toLowerCase() === 'true' : false);
          try { console.log('[TogglePersist] normalizeSpellToggleDefaults applied', { id: (sp as any)?.id_suggestion, defaultOnRaw: raw, isActiveSetTo: !!def }); } catch {}
          return { ...sp, isActive: !!def };
        } catch {
          return sp;
        }
      });
      return { ...(card as any), spells: nextSpells } as PlayerCard;
    } catch {
      return card;
    }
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
    // Clear suppressions for derived children of this parent upon re-equip
    const parent = currentLoot.find(it => this.isItemIdMatch(it, itemId)) as any;
    const cleared = this.clearSuppressionsForParent(currentCard as any, parent);
    // Persist via backend: resolve slot and equip (best-effort)
    try {
      const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
      const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
      const campaignId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      const suggestion = String(itemId);
      if (this.auth.isAuthenticated() && Number.isFinite(playerCardId) && suggestion && campaignId) {
        this.catalog.getBySuggestion(suggestion, campaignId, playerCardId).pipe(take(1)).subscribe({
          next: (dto: any) => {
            try {
              const dbItemId = Number(dto?.id);
              if (!Number.isFinite(dbItemId)) return;
              this.http.get<any[]>(`${environment.apiUrl}/api/inventory/player/${playerCardId}`).pipe(take(1)).subscribe({
                next: (slots: any[]) => {
                  try {
                    const match = Array.isArray(slots) ? slots.find((s: any) => Number(s?.item?.id) === dbItemId) : null;
                    const slotId = Number(match?.id);
                    if (Number.isFinite(slotId)) {
                      this.http.put(`${environment.apiUrl}/api/inventory/slot/${slotId}/equip`, {}).pipe(take(1)).subscribe({ next: () => {}, error: () => {} });
                    }
                  } catch {}
                },
                error: () => {}
              });
            } catch {}
          },
          error: () => {}
        });
      }
    } catch {}
    this._immediateSaveHint = 'manual';
    this.updatePlayerCard({ ...(cleared as any), loot: updatedLoot });
  }

  unequipItem(itemId: string): void {
    const currentCard = this.playerCardState();
    if (!currentCard) return;
    const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
    const updatedLoot = currentLoot.map(it => this.isItemIdMatch(it, itemId) ? { ...it, equipped: false, equippedAt: undefined } : it);
    // Persist via backend: resolve slot and unequip (best-effort)
    try {
      const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
      const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
      const campaignId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      const suggestion = String(itemId);
      if (this.auth.isAuthenticated() && Number.isFinite(playerCardId) && suggestion && campaignId) {
        this.catalog.getBySuggestion(suggestion, campaignId, playerCardId).pipe(take(1)).subscribe({
          next: (dto: any) => {
            try {
              const dbItemId = Number(dto?.id);
              if (!Number.isFinite(dbItemId)) return;
              this.http.get<any[]>(`${environment.apiUrl}/api/inventory/player/${playerCardId}`).pipe(take(1)).subscribe({
                next: (slots: any[]) => {
                  try {
                    const match = Array.isArray(slots) ? slots.find((s: any) => Number(s?.item?.id) === dbItemId) : null;
                    const slotId = Number(match?.id);
                    if (Number.isFinite(slotId)) {
                      this.http.put(`${environment.apiUrl}/api/inventory/slot/${slotId}/unequip`, {}).pipe(take(1)).subscribe({ next: () => {}, error: () => {} });
                    }
                  } catch {}
                },
                error: () => {}
              });
            } catch {}
          },
          error: () => {}
        });
      }
    } catch {}
    this._immediateSaveHint = 'manual';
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
      
      if (equippedNow) {
        return { ...it, equipped: false, equippedAt: undefined };
      } else {
        return { ...it, equipped: true, equippedAt: now };
      }
    });
    // If transitioning to equipped, clear suppressions for this parent
    const parent = currentLoot.find(it => this.isItemIdMatch(it, itemId)) as any;
    const wasEquipped = (parent as any)?.equipped !== false;
    const willBeEquipped = !wasEquipped;
    const baseCard: any = willBeEquipped ? this.clearSuppressionsForParent(currentCard as any, parent) : currentCard;
    // Persist via backend: equip or unequip (best-effort)
    try {
      const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
      const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
      const campaignId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      const suggestion = String(itemId);
      if (this.auth.isAuthenticated() && Number.isFinite(playerCardId) && suggestion && campaignId) {
        this.catalog.getBySuggestion(suggestion, campaignId, playerCardId).pipe(take(1)).subscribe({
          next: (dto: any) => {
            try {
              const dbItemId = Number(dto?.id);
              if (!Number.isFinite(dbItemId)) return;
              this.http.get<any[]>(`${environment.apiUrl}/api/inventory/player/${playerCardId}`).pipe(take(1)).subscribe({
                next: (slots: any[]) => {
                  try {
                    const match = Array.isArray(slots) ? slots.find((s: any) => Number(s?.item?.id) === dbItemId) : null;
                    const slotId = Number(match?.id);
                    if (Number.isFinite(slotId)) {
                      const url = willBeEquipped
                        ? `${environment.apiUrl}/api/inventory/slot/${slotId}/equip`
                        : `${environment.apiUrl}/api/inventory/slot/${slotId}/unequip`;
                      this.http.put(url, {}).pipe(take(1)).subscribe({ next: () => {}, error: () => {} });
                    }
                  } catch {}
                },
                error: () => {}
              });
            } catch {}
          },
          error: () => {}
        });
      }
    } catch {}
    this._immediateSaveHint = 'manual';
    this.updatePlayerCard({ ...(baseCard as any), loot: updatedLoot });
  }

  /** Toggle whether a passive spell/ability with main-armor AC is considered equipped for AC calc. */
  toggleSpellArmorEquipped(spellId: string): void {
    const currentCard = this.playerCardState();
    if (!currentCard) return;
    const now = Date.now();
    const currentSpells = Array.isArray(currentCard.spells) ? currentCard.spells : [];
    try { console.log('[TogglePersist] toggleSpellArmorEquipped called', { spellId }); } catch {}
    const updatedSpells = currentSpells.map(spell => {
      const currentId = (spell as any).id_suggestion;
      if (currentId !== spellId) return spell;
      const current = (spell as any).armorAsMainEquipped;
      const next = (current === false) ? true : false; // flip; default/true -> false, false -> true
      // Also flip isActive if TOGGLEABLE exists so a single pill can drive both when present
      try {
        const hasToggle = Array.isArray((spell as any)?.effects) && (spell as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
        if (hasToggle) {
          const nextActive = next; // mirror
          return next
            ? ({ ...spell, armorAsMainEquipped: next, armorAsMainEquippedAt: now, isActive: nextActive, activeAt: now } as any)
            : ({ ...spell, armorAsMainEquipped: next, armorAsMainEquippedAt: undefined, isActive: nextActive, activeAt: undefined } as any);
        }
      } catch {}
      return next
        ? ({ ...spell, armorAsMainEquipped: next, armorAsMainEquippedAt: now } as any)
        : ({ ...spell, armorAsMainEquipped: next, armorAsMainEquippedAt: undefined } as any);
    });
    // Persist immediately for toggles
    this._immediateSaveHint = 'manual';
    this.updatePlayerCard({ ...currentCard, spells: updatedSpells as any });
  }

  /** Unified toggle for TOGGLEABLE spells (and armor pill when present). */
  toggleSpellActive(spellId: string): void {
    const currentCard = this.playerCardState();
    if (!currentCard) return;
    const now = Date.now();
    const currentSpells = Array.isArray(currentCard.spells) ? currentCard.spells : [];
    const updatedSpells = currentSpells.map(spell => {
      const currentId = (spell as any).id_suggestion;
      if (currentId !== spellId) return spell;
      const currentActive = (spell as any).isActive;
      const nextActive = (currentActive === false) ? true : false; // default/true -> false
      // Always mirror armorAsMainEquipped for main-armor AC spells to keep precedence working with single pill
      const hasMainArmor = Array.isArray((spell as any)?.effects) && (spell as any).effects.some((e: any) => String(e?.type) === 'ARMOR_CLASS' && (e as any)?.properties?.isMainArmor === true);
      if (nextActive) {
        return {
          ...spell,
          isActive: nextActive,
          activeAt: now,
          ...(hasMainArmor ? { armorAsMainEquipped: true, armorAsMainEquippedAt: now } : {})
        } as any;
      } else {
        return {
          ...spell,
          isActive: nextActive,
          activeAt: undefined,
          ...(hasMainArmor ? { armorAsMainEquipped: false, armorAsMainEquippedAt: undefined } : {})
        } as any;
      }
    });

    // Clear suppressions for derived children of this parent when toggling ON (mirror re-equip semantics)
    const parent = currentSpells.find(sp => (sp as any).id_suggestion === spellId) as any;
    const wasActive = (parent as any)?.isActive !== false;
    const willBeActive = !wasActive;
    const baseCard: any = willBeActive ? this.clearSuppressionsForParent(currentCard as any, { properties: { effects: Array.isArray(parent?.effects) ? parent.effects : [] } }) : currentCard;
    try { console.log('[TogglePersist] toggleSpellActive', { spellId, wasActive, willBeActive, activeAt: willBeActive ? now : undefined }); } catch {}
    // Persist immediately for toggles
    this._immediateSaveHint = 'manual';
    this.updatePlayerCard({ ...(baseCard as any), spells: updatedSpells as any });
  }

  addItemToInventory(newItem: InventoryItem): void {
    const currentCard = this.playerCardState();
    if (currentCard) {
      const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
      // Dedup guard: ignore add if an item with the same suggestion id already exists
      const newItemId = (newItem as any).item_id_suggestion || (newItem as any).id_suggestion;
      if (newItemId) {
        const alreadyExists = currentLoot.some(it => (((it as any).item_id_suggestion || (it as any).id_suggestion) === newItemId));
        if (alreadyExists) {
          return; // silently ignore duplicate add
        }
      }

      // Persist via backend inventory endpoint (best-effort, non-blocking)
      try {
        const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
        const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
        const campaignId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
        const suggestion = newItemId;
        if (this.auth.isAuthenticated() && Number.isFinite(playerCardId) && suggestion && campaignId) {
          this.catalog.getBySuggestion(String(suggestion), campaignId, playerCardId).pipe(take(1)).subscribe({
            next: (dto: any) => {
              try {
                const dbItemId = Number(dto?.id);
                if (Number.isFinite(dbItemId)) {
                  const equipped = (newItem as any)?.equipped !== false;
                  const quantity = Number((newItem as any)?.quantity ?? 1) || 1;
                  this.http.post(`${environment.apiUrl}/api/inventory/player/${playerCardId}/add`, {
                    itemId: dbItemId, quantity, equipped, attuned: false
                  }).pipe(take(1)).subscribe({
                    next: () => {},
                    error: () => {}
                  });
                }
              } catch {}
            },
            error: () => {}
          });
        }
      } catch {}

      const updatedLoot = [...currentLoot, newItem];
      
      // Trigger immediate + debounced save for manual edits
      this._immediateSaveHint = 'manual';
      this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
    }
  }

  updateItemInInventory(updatedItem: InventoryItem): void {
    const currentCard = this.playerCardState();
    if (currentCard) {
      const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
      // Handle both property names for compatibility
      const updatedItemId = (updatedItem as any).item_id_suggestion || (updatedItem as any).id_suggestion;
      // If this is a derived item, mark as userEdited to skip DB upgrades
      const gb = (updatedItem as any)?.grantedBy;
      const patchedUpdated: any = (gb && gb.isDerived)
        ? ({ ...updatedItem, grantedBy: { ...gb, userEdited: true } } as any)
        : updatedItem;

      try {
        const before = currentLoot.find(i => ((i as any).item_id_suggestion || (i as any).id_suggestion) === updatedItemId) as any;
        const beforeEffs = Array.isArray(before?.properties?.effects) ? before.properties.effects : [];
        const afterEffs = Array.isArray(patchedUpdated?.properties?.effects) ? patchedUpdated.properties.effects : [];
        console.log('[PCSS] updateItemInInventory', {
          id: updatedItemId,
          beforeEffectsCount: beforeEffs.length,
          beforeSig: beforeEffs.map((e: any) => ({ id: e?.id, type: e?.type })).slice(0, 10),
          afterEffectsCount: afterEffs.length,
          afterSig: afterEffs.map((e: any) => ({ id: e?.id, type: e?.type })).slice(0, 10)
        });
        // Persist quantity change via backend when quantity differs (best-effort)
        const prevQty = Number((before as any)?.quantity ?? 1) || 1;
        const nextQty = Number((patchedUpdated as any)?.quantity ?? prevQty) || prevQty;
        if (nextQty !== prevQty) {
          try {
            const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
            const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
            const campaignId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
            const suggestion = String(updatedItemId);
            if (this.auth.isAuthenticated() && Number.isFinite(playerCardId) && suggestion && campaignId) {
              this.catalog.getBySuggestion(suggestion, campaignId, playerCardId).pipe(take(1)).subscribe({
                next: (dto: any) => {
                  try {
                    const dbItemId = Number(dto?.id);
                    if (!Number.isFinite(dbItemId)) return;
                    this.http.get<any[]>(`${environment.apiUrl}/api/inventory/player/${playerCardId}`).pipe(take(1)).subscribe({
                      next: (slots: any[]) => {
                        try {
                          const match = Array.isArray(slots) ? slots.find((s: any) => Number(s?.item?.id) === dbItemId) : null;
                          const slotId = Number(match?.id);
                          if (Number.isFinite(slotId)) {
                            this.http.put(`${environment.apiUrl}/api/inventory/slot/${slotId}`, { quantity: nextQty }).pipe(take(1)).subscribe({ next: () => {}, error: () => {} });
                          }
                        } catch {}
                      },
                      error: () => {}
                    });
                  } catch {}
                },
                error: () => {}
              });
            }
          } catch {}
        }
      } catch {}

      const updatedLoot = currentLoot.map(item => {
        const currentItemId = (item as any).item_id_suggestion || (item as any).id_suggestion;
        return currentItemId === updatedItemId ? patchedUpdated : item;
      });
      
      // Trigger immediate + debounced save for manual edits
      this._immediateSaveHint = 'manual';
      this.updatePlayerCard({ ...currentCard, loot: updatedLoot });
    }
  }

  removeItemFromInventory(itemId: string): void {
    const currentCard = this.playerCardState();
    if (currentCard) {
      const currentLoot = Array.isArray(currentCard.loot) ? currentCard.loot : [];
      const toRemove = currentLoot.find(item => ((item as any).item_id_suggestion || (item as any).id_suggestion) === itemId) as any;

      // Persist via backend inventory endpoint (best-effort, non-blocking):
      // 1) Resolve suggestion -> itemId (DB)
      // 2) GET inventory slots for player
      // 3) Find slot where slot.item.id === itemId
      // 4) DELETE the slot
      try {
        const playerCardIdStr = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.PLAYER_CARD_ID);
        const playerCardId = playerCardIdStr ? Number(playerCardIdStr) : NaN;
        const campaignId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
        const suggestion = String(itemId);
        if (this.auth.isAuthenticated() && Number.isFinite(playerCardId) && suggestion && campaignId) {
          this.catalog.getBySuggestion(suggestion, campaignId, playerCardId).pipe(take(1)).subscribe({
            next: (dto: any) => {
              try {
                const dbItemId = Number(dto?.id);
                if (!Number.isFinite(dbItemId)) return;
                this.http.get<any[]>(`${environment.apiUrl}/api/inventory/player/${playerCardId}`).pipe(take(1)).subscribe({
                  next: (slots: any[]) => {
                    try {
                      const match = Array.isArray(slots) ? slots.find((s: any) => Number(s?.item?.id) === dbItemId) : null;
                      const slotId = Number(match?.id);
                      if (Number.isFinite(slotId)) {
                        this.http.delete(`${environment.apiUrl}/api/inventory/slot/${slotId}`).pipe(take(1)).subscribe({
                          next: () => {},
                          error: () => {}
                        });
                      }
                    } catch {}
                  },
                  error: () => {}
                });
              } catch {}
            },
            error: () => {}
          });
        }
      } catch {}

      const updatedLoot = currentLoot.filter(item => ((item as any).item_id_suggestion || (item as any).id_suggestion) !== itemId);
      // If removed item was a derived child, persist suppression key so it stays deleted
      let nextSuppressed: string[] | undefined = Array.isArray((currentCard as any).suppressedDerivedKeys) ? ([...(currentCard as any).suppressedDerivedKeys] as string[]) : undefined;
      const gb = (toRemove as any)?.grantedBy;
      if (gb && gb.isDerived && typeof gb.key === 'string' && gb.key) {
        if (!nextSuppressed) nextSuppressed = [];
        if (!nextSuppressed.includes(gb.key)) nextSuppressed.push(gb.key);
      }
      const nextCard: any = { ...currentCard, loot: updatedLoot };
      if (nextSuppressed) nextCard.suppressedDerivedKeys = nextSuppressed;
      // Trigger immediate + debounced save for manual edits
      this._immediateSaveHint = 'manual';
      this.updatePlayerCard(nextCard);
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
      tempHP: 0,
      hpLog: '',
      currency: 0,
      currencyLog: '',
      chargesLog: '',
      consumablesLog: '',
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
      suppressedDerivedKeys: [],
      isUpdated: false,
      loot: [],
      spells: []
    };
  }

  /** Clear suppressed derived keys that originate from the given parent item. */
  private clearSuppressionsForParent(card: any, parentItem: any): PlayerCard {
    try {
      if (!card || !parentItem) return card;
      const effects = Array.isArray(parentItem?.properties?.effects) ? parentItem.properties.effects : [];
      if (!effects.length) return card;
      const level = Number(card?.level ?? 1) || 1;
      const toKey = (target: 'SPELL' | 'ITEM', id?: string, inline?: any): string => {
        if (typeof id === 'string' && id.trim()) return `${target}:${id.trim().toLowerCase()}`;
        try { return `${target}:inline:${btoa(unescape(encodeURIComponent(JSON.stringify(inline || {}))).slice(0,64))}`; } catch { return `${target}:inline:unknown`; }
      };
      const keysFromParent: string[] = [];
      effects.forEach((eff: any) => {
        if (!eff || String(eff?.type) !== 'ADD_CHILD_ENTITY') return;
        const p = eff?.properties || {};
        const target = (p?.target === 'ITEM' ? 'ITEM' : 'SPELL') as 'SPELL' | 'ITEM';
        const minLevel = Number(p?.minLevel ?? 0) || 0;
        if (level < minLevel) return;
        const childId = typeof p?.id === 'string' ? p.id : undefined;
        const inline = p?.inline;
        const key = typeof p?.uniqueKey === 'string' && p.uniqueKey.trim() ? p.uniqueKey.trim() : toKey(target, childId, inline);
        if (key) keysFromParent.push(key);
      });
      if (!keysFromParent.length) return card;
      const prev: string[] = Array.isArray(card?.suppressedDerivedKeys) ? card.suppressedDerivedKeys : [];
      if (!prev.length) return card;
      const next = prev.filter(k => !keysFromParent.includes(k));
      if (next.length === prev.length) return card;
      return { ...card, suppressedDerivedKeys: next } as PlayerCard;
    } catch {
      return card;
    }
  }
}
