import { Injectable, inject, signal, WritableSignal, Injector } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environment/environment';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { ChatMessage } from '../api/chat.service';
import { AdventureSummary, AdventureUnit } from '../shared/interfaces/sammery';
import { Observable, of, from } from 'rxjs';
import { catchError, tap, switchMap, map } from 'rxjs/operators';
import { AuthService } from './auth.service';
import { CampaignPhase } from './phase-tracker.service';
import { CampaignBindingService } from './campaign-binding.service';

export interface SavedGame {
  id: string;
  name: string;
  lastPlayed: number;
  adventureSlug?: string;
  sessionId?: string;
  characterName?: string | null;
  phase?: CampaignPhase | null;
}

@Injectable({ providedIn: 'root' })
export class SavedGamesService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;
  private session = inject(SessionStorageService);
  private auth = inject(AuthService);
  private injector = inject(Injector);

  private readonly STORAGE_KEY = 'SAVED_GAMES'; // legacy localseed for first run
  private readonly LAST_CAMPAIGN_CACHE_KEY = 'LAST_CAMPAIGN_ID';
  private readonly LAST_SESSION_CACHE_KEY = 'LAST_SESSION_ID';
  /** @deprecated Use CampaignBindingService instead */
  private readonly SESSION_BINDINGS_KEY = 'SESSION_CAMPAIGN_BINDINGS';
  private readonly gamesState: WritableSignal<SavedGame[]> = signal<SavedGame[]>([]);
  private readonly activeSaveIdState: WritableSignal<string | null> = signal<string | null>(null);

  // Lazy-loaded to avoid circular dependency
  private _campaignBinding: CampaignBindingService | null = null;
  private get campaignBinding(): CampaignBindingService {
    if (!this._campaignBinding) {
      this._campaignBinding = this.injector.get(CampaignBindingService);
    }
    return this._campaignBinding;
  }

  constructor() {
    this.seedIfEmpty();
    this.refresh();

    // Initialize active save id from session storage if present (e.g., set on Start screen)
    try {
      const existing = this.session.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      if (existing) {
        this.activeSaveIdState.set(existing);
      }
    } catch {}

    // Refresh when auth state becomes authenticated (immediately after login)
    try {
      this.auth.currentUser$.subscribe(user => {
        if (user) {
          this.refresh();
        } else {
          // On logout, clear list for safety
          this.gamesState.set([]);
        }
      });
    } catch {}

    // Lightweight realtime updates: focus/visibility/storage
    try {
      if (typeof window !== 'undefined') {
        window.addEventListener('focus', () => this.refresh());
        document.addEventListener('visibilitychange', () => {
          if (document.visibilityState === 'visible') {
            this.refresh();
          }
        });
        window.addEventListener('storage', (ev: StorageEvent) => {
          if (ev.key === 'SAVES_DIRTY' && ev.newValue && ev.newValue !== ev.oldValue) {
            this.refresh();
          }
        });
      }
    } catch {}
  }

  list$() { return this.gamesState.asReadonly(); }
  activeSaveId$() { return this.activeSaveIdState.asReadonly(); }

  list(): SavedGame[] { return this.gamesState(); }
  activeSaveId(): string | null { return this.activeSaveIdState(); }

  setActiveSaveId(id: string | null): void {
    this.activeSaveIdState.set(id);
    try {
      if (id) {
        this.session.saveItemToSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID, id);
      } else {
        this.session.removeItem(sessionStorageKeys.ACTIVE_SAVE_ID);
      }
      if (typeof localStorage !== 'undefined') {
        if (id) {
          localStorage.setItem(this.LAST_CAMPAIGN_CACHE_KEY, id);
        } else {
          localStorage.removeItem(this.LAST_CAMPAIGN_CACHE_KEY);
        }
      }
    } catch {}
  }

  /**
   * Sync campaign binding from route parameters.
   * Uses backend-authoritative CampaignBindingService for binding management.
   */
  syncFromRoute(campaignId: string | null, sessionId?: string | null): void {
    this.setActiveSaveId(campaignId);
    try {
      if (sessionId) {
        this.session.saveItemToSessionStorage(sessionStorageKeys.SESSION_ID, sessionId);
      } else {
        this.session.removeItem(sessionStorageKeys.SESSION_ID);
      }
      if (typeof localStorage !== 'undefined') {
        if (sessionId) {
          localStorage.setItem(this.LAST_SESSION_CACHE_KEY, sessionId);
        } else {
          localStorage.removeItem(this.LAST_SESSION_CACHE_KEY);
        }
      }
      
      // Update CampaignBindingService (backend-authoritative)
      if (campaignId && sessionId) {
        this.campaignBinding.setBinding({
          campaignId,
          sessionId
        });
      } else if (!campaignId) {
        this.campaignBinding.clearBinding();
      }
    } catch {}
  }

  // Backend models for saves (JWT auth handles user automatically)
  createOrUpdate(payload: {
    id: string;
    name: string;
    adventureSlug?: string;
    createdAt?: number;
    lastPlayed: number;
    preferences?: string;
    synopsis?: string;
    playerNotes?: string;
    storyNotes?: string;
    playerCardJson?: string;
    adventureSummary?: any;
    messages?: ChatMessage[];
  }) {
    try {
      const dbg = {
        id: payload?.id,
        nameLen: (payload?.name || '').length,
        slug: payload?.adventureSlug,
        prefsLen: (payload?.preferences || '').length,
        synopsisLen: (payload?.synopsis || '').length,
        pcLen: (payload?.playerCardJson || '').length,
        messages: Array.isArray(payload?.messages) ? payload?.messages.length : 0
      } as any;
      console.log('[Saves] Upsert request debug:', dbg);
    } catch {}
    const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || undefined;
    const hasExistingCampaign = payload?.id && /^\d+$/.test(payload.id);
    const binding = sessionId ? this.lookupSessionBinding(sessionId) : null;
    const skipLookup = !hasExistingCampaign && !binding;
    return this.resolveExistingCampaignId(hasExistingCampaign ? payload.id : binding, sessionId, skipLookup).pipe(
      switchMap((effectiveId) => {
        const cleanId = effectiveId && /^\d+$/.test(effectiveId) ? effectiveId : '';
        const uniqueName = cleanId ? payload.name : `${payload.name || 'Unnamed Character'} — ${new Date().toISOString().slice(0,10)}`;
        const body = { ...payload, id: cleanId, name: uniqueName } as any;
        // Prefer sessionId from payload over sessionStorage (payload is more authoritative)
        const effectiveSessionId = (payload as any).sessionId || sessionId;
        if (effectiveSessionId) {
          body.sessionId = effectiveSessionId;
        }
        console.log('[Saves] Upsert body - id:', cleanId, 'sessionId:', effectiveSessionId, 'payloadSessionId:', (payload as any).sessionId, 'storageSessionId:', sessionId);
        return this.http.post<any>(`${this.apiUrl}/saves/upsert`, body).pipe(
          tap({
            next: (res) => {
              try {
                const returnedId: string | undefined = res?.id ? String(res.id) : undefined;
                const returnedSessionId: string | undefined = res?.sessionId ? String(res.sessionId) : undefined;
                const sentMsgCount = Array.isArray(body?.messages) ? body.messages.length : 0;
                const returnedMsgCount = Array.isArray(res?.messages) ? res.messages.length : 0;
                console.log('[DELETE_DEBUG] Upsert comparison - SENT messages:', sentMsgCount, 'RETURNED messages:', returnedMsgCount);
                if (sentMsgCount !== returnedMsgCount) {
                  console.warn('[DELETE_DEBUG] ⚠️ MESSAGE COUNT MISMATCH! Backend did NOT persist messages. This is the bug.');
                }
                if (returnedId) {
                  this.syncFromRoute(returnedId, returnedSessionId ?? sessionId);
                } else if (returnedSessionId) {
                  this.session.saveItemToSessionStorage(sessionStorageKeys.SESSION_ID, returnedSessionId);
                }
                console.log('[Saves] Upsert response OK. Returned id=', returnedId, 'sessionId=', returnedSessionId);
              } catch {}
              this.broadcastSavesChanged();
              this.refresh();
            },
            error: (e) => {
              console.error('[Saves] Upsert request failed:', e);
            }
          })
        );
      })
    );
  }

  /**
   * Update summary units (chunks) and re-aggregate on the server.
   * Returns the updated AdventureSummary with re-aggregated display strings.
   */
  updateSummaryUnits(campaignId: string, historyUnits: AdventureUnit[], relationshipsUnits: AdventureUnit[]): Observable<AdventureSummary> {
    console.log('[Saves] Updating summary units for campaign', campaignId);
    return this.http.post<AdventureSummary>(`${this.apiUrl}/saves/${campaignId}/summary`, {
      historyUnits,
      relationshipsUnits
    });
  }

  /**
   * Resolve existing campaign ID using backend-authoritative CampaignBindingService.
   * 
   * Priority order:
   * 1. Incoming ID (if already a valid campaign ID)
   * 2. Backend lookup via CampaignBindingService (session ID -> campaign ID)
   * 
   * NOTE: No heuristic fallback (slug + playerCardId) - backend is the ONLY source of truth.
   */
  private resolveExistingCampaignId(incomingId?: string | null, sessionId?: string, skipLookup?: boolean): Observable<string | null> {
    // If we already have a valid campaign ID, use it
    if (incomingId && /^\d+$/.test(incomingId)) {
      console.log('[Saves] resolveExistingCampaignId using incoming id', incomingId);
      return of(incomingId);
    }

    if (!sessionId) {
      console.log('[Saves] resolveExistingCampaignId no sessionId available');
      return of(null);
    }

    if (skipLookup) {
      console.log('[Saves] resolveExistingCampaignId skip backend lookup (no binding yet)', { sessionId });
      return of(null);
    }

    // Use backend-authoritative CampaignBindingService
    console.log('[Saves] resolveExistingCampaignId using CampaignBindingService for session', sessionId);
    return this.campaignBinding.resolveCampaignBinding$(sessionId).pipe(
      map(binding => {
        const id = binding?.campaignId ?? null;
        if (id) {
          console.log('[Saves] resolveExistingCampaignId backend hit via CampaignBindingService', { sessionId, id });
        } else {
          console.log('[Saves] resolveExistingCampaignId no campaign found for session', { sessionId });
        }
        return id;
      }),
      catchError((err) => {
        console.warn('[Saves] Campaign lookup by session failed', err?.message || err);
        return of(null);
      })
    );
  }

  /**
   * @deprecated Use CampaignBindingService.resolveCampaignBinding() instead.
   * Kept for legacy migration - will be removed in future.
   */
  private lookupSessionBinding(sessionId: string): string | null {
    // Delegate to CampaignBindingService
    const binding = this.campaignBinding.getBinding();
    if (binding?.sessionId === sessionId) {
      return binding.campaignId;
    }
    // Legacy fallback - check old local storage
    try {
      const map = this.getSessionBindings();
      return map[sessionId] ?? null;
    } catch {
      return null;
    }
  }

  /**
   * @deprecated Use CampaignBindingService.setBinding() instead.
   * Kept for legacy migration - will be removed in future.
   */
  private rememberSessionBinding(sessionId?: string | null, campaignId?: string | null): void {
    if (!sessionId) return;
    
    // Delegate to CampaignBindingService (primary)
    if (campaignId) {
      this.campaignBinding.setBinding({ campaignId, sessionId });
    }
    
    // Legacy: also update old local storage for backward compatibility
    try {
      const map = this.getSessionBindings();
      if (campaignId) {
        map[sessionId] = campaignId;
      } else {
        delete map[sessionId];
      }
      console.log('[Saves] rememberSessionBinding (legacy)', { sessionId, campaignId });
      const serialized = JSON.stringify(map);
      this.session.saveItemToSessionStorage(this.SESSION_BINDINGS_KEY, serialized);
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem(this.SESSION_BINDINGS_KEY, serialized);
      }
    } catch {}
  }

  /**
   * @deprecated Legacy binding cache - use CampaignBindingService instead.
   */
  private getSessionBindings(): Record<string, string> {
    const raw = this.session.getItemFromSessionStorage(this.SESSION_BINDINGS_KEY)
      || (typeof localStorage !== 'undefined' ? localStorage.getItem(this.SESSION_BINDINGS_KEY) : null);
    if (!raw) return {};
    try {
      const parsed = JSON.parse(raw);
      return parsed && typeof parsed === 'object' ? parsed : {};
    } catch {
      return {};
    }
  }

  read(id: string) {
    return this.http.get<any>(`${this.apiUrl}/saves/read`, { params: { id } });
  }

  delete(id: string) {
    return this.http.delete<any>(`${this.apiUrl}/saves`, { params: { id } }).pipe(
      tap(() => {
        this.broadcastSavesChanged();
        this.refresh();
        // If the deleted id was active, clear it to avoid mismatched restore
        try {
          if (this.activeSaveId() === id) {
            this.setActiveSaveId(null);
          }
        } catch {}
      })
    );
  }

  exportAll() {
    return this.http.get(`${this.apiUrl}/saves/export`, { responseType: 'text' });
  }

  importAll(json: string) {
    // Ensure correct Content-Type and body shape
    return this.http.post<any[]>(`${this.apiUrl}/saves/import`, json, {
      headers: { 'Content-Type': 'application/json' }
    }).pipe(
      tap(() => {
        this.broadcastSavesChanged();
        this.refresh();
      })
    );
  }

  touch(id: string): void {
    // Keep legacy local list in sync for UI immediacy; actual persistence via backend
    const next = this.getFromStorage().map(g => g.id === id ? { ...g, lastPlayed: Date.now() } : g);
    this.setToStorage(next);
    this.refresh();
  }

  refresh(): void {
    // Fetch campaigns from backend (JWT auth provides user context)
    console.log('[Saves] Refreshing saves list...');
    this.http.get<any[]>(`${this.apiUrl}/saves`)
      .pipe(catchError((e) => {
        console.warn('[Saves] Refresh failed, returning empty list:', e?.message || e);
        return of([] as any[]);
      }))
      .subscribe(list => {
        try {
          console.log('[Saves] Refresh received', Array.isArray(list) ? list.length : 0, 'items');
          if (Array.isArray(list)) {
            const dbg = list.map((s: any) => ({ id: s?.id, hasPC: !!s?.playerCardJson, pcLen: s?.playerCardJson ? String(s.playerCardJson).length : 0 }));
            console.log('[Saves] Items summary:', dbg);
          }
        } catch {}
        const games = list && Array.isArray(list)
          ? list.map(s => this.mapBackendSaveToClient(s))
          : [];
        const sorted = games.sort((a, b) => b.lastPlayed - a.lastPlayed);
        this.gamesState.set(sorted);
      });
  }

  private mapBackendSaveToClient(raw: any): SavedGame {
    const id = raw?.id ? String(raw.id) : cryptoRandomId();
    const lastPlayed = Number(raw?.lastPlayed) || 0;
    const base: SavedGame = {
      id,
      name: raw?.name || 'Adventure',
      lastPlayed,
      adventureSlug: raw?.adventureSlug || undefined,
      sessionId: raw?.sessionId ? String(raw.sessionId) : undefined
    };
    const derived = this.extractDerivedFields(raw);
    return { ...base, ...derived };
  }

  private extractDerivedFields(raw: any): Pick<SavedGame, 'characterName' | 'phase'> {
    const parsedCard = this.parsePlayerCardJson(raw?.playerCardJson);
    const characterName = this.extractCharacterName(parsedCard);
    const phase = this.extractPhase(parsedCard, raw?.preferences);
    return { characterName, phase };
  }

  private parsePlayerCardJson(json: unknown): any {
    if (!json || typeof json !== 'string') {
      return null;
    }
    try {
      return JSON.parse(json);
    } catch {
      return null;
    }
  }

  private extractCharacterName(card: any): string | null {
    const rawName = typeof card?.name === 'string' ? card.name.trim() : '';
    return rawName || null;
  }

  private extractPhase(card: any, preferences: unknown): CampaignPhase | null {
    const fromCard = this.extractPhaseFromCard(card);
    if (fromCard) {
      return fromCard;
    }
    return this.extractPhaseFromPreferences(preferences);
  }

  private extractPhaseFromCard(card: any): CampaignPhase | null {
    const rawPhase = typeof card?._phase === 'string' ? card._phase.trim().toLowerCase() : '';
    return this.asCampaignPhase(rawPhase);
  }

  private extractPhaseFromPreferences(preferences: unknown): CampaignPhase | null {
    if (typeof preferences !== 'string') {
      return null;
    }
    const match = preferences.match(/<!--phase:(create|quiz|session0|play)-->/i);
    if (!match) {
      return null;
    }
    const [, phase] = match;
    return this.asCampaignPhase(phase?.toLowerCase());
  }

  private asCampaignPhase(value: string | null | undefined): CampaignPhase | null {
    if (!value) {
      return null;
    }
    switch (value) {
      case 'create':
      case 'quiz':
      case 'session0':
      case 'play':
        return value;
      default:
        return null;
    }
  }

  private broadcastSavesChanged(): void {
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem('SAVES_DIRTY', Date.now().toString());
      }
    } catch {}
  }

  private getFromStorage(): SavedGame[] {
    try {
      if (typeof localStorage === 'undefined') return [];
      const raw = localStorage.getItem(this.STORAGE_KEY);
      if (!raw) return [];
      const parsed = JSON.parse(raw);
      if (!Array.isArray(parsed)) return [];
      return parsed.filter(isSavedGame);
    } catch {
      return [];
    }
  }

  private setToStorage(list: SavedGame[]): void {
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem(this.STORAGE_KEY, JSON.stringify(list));
      }
    } catch {}
  }

  private seedIfEmpty(): void {
    const existing = this.getFromStorage();
    if (existing.length > 0) return;
    const seed: SavedGame[] = [
      {
        id: cryptoRandomId(),
        name: 'The Lost Mine (demo save)',
        lastPlayed: Date.now() - 36_000_00
      }
    ];
    this.setToStorage(seed);
  }
}

function isSavedGame(value: any): value is SavedGame {
  return value && typeof value.id === 'string' && typeof value.name === 'string' && typeof value.lastPlayed === 'number';
}

function cryptoRandomId(): string {
  try {
    if (typeof crypto !== 'undefined' && (crypto as any).randomUUID) {
      return (crypto as any).randomUUID();
    }
    if (typeof crypto !== 'undefined' && (crypto as any).getRandomValues) {
      const arr = new Uint32Array(4);
      (crypto as any).getRandomValues(arr);
      return Array.from(arr).map(n => n.toString(16).padStart(8, '0')).join('-');
    }
  } catch {}
  return 'id-' + Math.random().toString(36).slice(2) + Date.now().toString(36);
}


