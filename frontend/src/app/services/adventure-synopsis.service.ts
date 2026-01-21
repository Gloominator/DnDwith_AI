import { Injectable, signal, WritableSignal, inject, Injector } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { Subject } from 'rxjs';
import { debounceTime, switchMap, filter } from 'rxjs/operators';

@Injectable({ providedIn: 'root' })
export class AdventureSynopsisService {
  private readonly STORAGE_KEY = 'ADVENTURE_SYNOPSIS';
  private readonly MAX_LEN = 30000; // synopsis cap enforced at UI level
  private readonly DEBOUNCE_MS = 1500; // debounce backend saves

  private readonly synopsisState: WritableSignal<string> = signal<string>('');
  
  // Legacy dirty flag for piggybacking on chat (kept for backward compatibility)
  private isDirty: boolean = false;
  
  // Backend sync
  private injector = inject(Injector);
  private session = inject(SessionStorageService);
  private saveSubject = new Subject<{ synopsis: string; sessionId: string }>();
  private isHydrated = false;

  constructor() {
    // Load initial value from localStorage (cache/fallback)
    const nsKey = this.getStorageKey();
    const readLocal = (key: string) => (typeof localStorage !== 'undefined') ? (localStorage.getItem(key) || '') : '';
    let initial = readLocal(nsKey);
    if (!initial) {
      // Migrate from legacy global key if present
      const legacy = readLocal(this.STORAGE_KEY);
      initial = legacy && legacy.length > 0 ? legacy : '';
    }
    const clamped = this.clamp(initial);
    this.synopsisState.set(clamped);
    this.persistLocal();
    // Do not mark dirty on init; send only when user changes it
    this.isDirty = false;

    // Setup debounced backend save
    this.setupBackendSync();
  }

  private setupBackendSync(): void {
    this.saveSubject.pipe(
      debounceTime(this.DEBOUNCE_MS),
      filter(({ synopsis, sessionId }) => {
        const currentSessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
        const isValid = !!sessionId && sessionId.length > 0;
        const isSameSession = sessionId === currentSessionId;
        const synopsisTrimmed = (synopsis || '').trim();
        
        console.log('[SYNOPSIS_DEBUG] Backend sync filter - capturedSessionId:', sessionId, 'currentSessionId:', currentSessionId, 'isSameSession:', isSameSession, 'synopsisLen:', synopsisTrimmed.length);
        
        if (!isValid) {
          console.warn('[SYNOPSIS_DEBUG] ⚠️ Skipping backend save - no valid session captured');
          return false;
        }
        if (!isSameSession) {
          console.warn('[SYNOPSIS_DEBUG] ⚠️ Skipping backend save - session changed (would save to wrong campaign)');
          return false;
        }
        // PROTECTION: Never save empty synopsis - this prevents accidental erasure
        // Synopsis is set at campaign start and should only change via explicit edits
        if (synopsisTrimmed.length === 0) {
          console.warn('[SYNOPSIS_DEBUG] ⚠️ Skipping backend save - synopsis is empty (protection against erasure)');
          return false;
        }
        return true;
      }),
      switchMap(async ({ synopsis, sessionId }) => {
        console.log('[SYNOPSIS_DEBUG] 🔄 Attempting backend save, synopsisLen:', synopsis?.length, 'sessionId:', sessionId);
        try {
          const { ChatService } = await import('../api/chat.service');
          const chatService = this.injector.get(ChatService);
          const result = await chatService.updateSynopsisForSession(synopsis, sessionId).toPromise();
          console.log('[SYNOPSIS_DEBUG] Backend save result:', result);
          return result;
        } catch (e: any) {
          // Handle 404 specifically - this means campaign doesn't exist yet (expected during new campaign flow)
          const status = e?.status || e?.error?.status;
          if (status === 404) {
            console.warn('[SYNOPSIS_DEBUG] ⚠️ Backend save got 404 - campaign does not exist yet (this is normal during new campaign creation)');
            return { success: false, error: 'Campaign not yet created', is404: true };
          }
          console.error('[SYNOPSIS_DEBUG] ❌ Failed to save synopsis to backend:', e);
          return null;
        }
      })
    ).subscribe({
      next: (result) => {
        if (result?.success) {
          console.log('[SYNOPSIS_DEBUG] ✅ Synopsis saved to backend successfully');
        } else if (result) {
          console.warn('[SYNOPSIS_DEBUG] ⚠️ Backend save returned non-success:', result);
        }
      },
      error: (err) => console.error('[SYNOPSIS_DEBUG] ❌ Backend sync subscription error:', err)
    });
  }

  private hasValidSession(): boolean {
    try {
      const sid = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
      return !!sid && sid.length > 0;
    } catch {
      return false;
    }
  }

  synopsis$() {
    return this.synopsisState;
  }

  getSynopsis(): string {
    return this.synopsisState();
  }

  /**
   * Set synopsis - updates local state, localStorage cache, and triggers backend save.
   * @param next The new synopsis string
   * @param fromBackend If true, skip backend save (used during hydration)
   */
  setSynopsis(next: string, fromBackend: boolean = false): void {
    const clamped = this.clamp(next || '');
    const changed = clamped !== this.synopsisState();
    const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
    console.log('[SYNOPSIS_DEBUG] setSynopsis called - fromBackend:', fromBackend, 'changed:', changed, 'len:', clamped?.length, 'sessionId:', sessionId);
    
    if (changed) {
      this.synopsisState.set(clamped);
      this.persistLocal();
      
      if (!fromBackend) {
        this.isDirty = true;
        console.log('[SYNOPSIS_DEBUG] 📤 Queueing backend save (user edit) with captured sessionId:', sessionId);
        this.saveSubject.next({ synopsis: clamped, sessionId });
      } else {
        console.log('[SYNOPSIS_DEBUG] ⏭️ Skipping backend save (fromBackend=true)');
      }
    }
  }

  /**
   * Hydrate synopsis from backend campaign data.
   */
  hydrateFromBackend(synopsis: string | null | undefined): void {
    const value = synopsis ?? '';
    console.log('[SYNOPSIS_DEBUG] 📥 hydrateFromBackend called - received len:', synopsis?.length ?? 'null/undefined');
    this.setSynopsis(value, true);
    this.isHydrated = true;
    this.isDirty = false;
    console.log('[SYNOPSIS_DEBUG] ✅ Hydration complete');
  }

  hasHydrated(): boolean {
    return this.isHydrated;
  }

  resetHydration(): void {
    this.isHydrated = false;
  }

  /**
   * Legacy: Consume dirty payload for piggybacking on chat messages.
   * @deprecated Use backend sync instead
   * 
   * PROTECTION: Never sends empty synopsis to prevent accidental erasure.
   * Synopsis should only change via explicit user edits.
   */
  consumeDirtyPayload(): { synopsisUpdated: boolean; synopsis: string } | null {
    if (!this.isDirty) return null;
    const current = this.synopsisState();
    // PROTECTION: Never send empty synopsis - this prevents accidental erasure
    // Synopsis is set at campaign start and should only change via explicit edits
    if (!current || current.trim().length === 0) {
      console.warn('[SYNOPSIS_DEBUG] ⚠️ consumeDirtyPayload called with empty synopsis - SKIPPING to prevent erasure');
      this.isDirty = false;
      return null;
    }
    this.isDirty = false;
    return { synopsisUpdated: true, synopsis: current };
  }

  async forceSaveToBackend(): Promise<boolean> {
    if (!this.hasValidSession()) {
      console.warn('[SYNOPSIS_DEBUG] Cannot force save - no valid session');
      return false;
    }
    try {
      const { ChatService } = await import('../api/chat.service');
      const chatService = this.injector.get(ChatService);
      const result = await chatService.updateSynopsis(this.synopsisState()).toPromise();
      if (result?.success) {
        console.log('[SYNOPSIS_DEBUG] Force save successful');
        this.isDirty = false;
        return true;
      }
      return false;
    } catch (e) {
      console.error('[SYNOPSIS_DEBUG] Force save error:', e);
      return false;
    }
  }

  private clamp(text: string): string {
    if (!text) return '';
    return text.length > this.MAX_LEN ? text.slice(0, this.MAX_LEN) : text;
  }

  private persistLocal(): void {
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem(this.getStorageKey(), this.synopsisState());
      }
    } catch {}
  }

  private getStorageKey(): string {
    try {
      const sid = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
      return sid ? `${this.STORAGE_KEY}::${sid}` : this.STORAGE_KEY;
    } catch {
      return this.STORAGE_KEY;
    }
  }

  clearForNewCampaign(): void {
    this.synopsisState.set('');
    this.persistLocal();
    this.isDirty = false;
    this.isHydrated = false;
  }
}
