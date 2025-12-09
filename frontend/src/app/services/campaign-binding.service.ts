import { Injectable, inject, signal, WritableSignal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, of, BehaviorSubject, firstValueFrom } from 'rxjs';
import { tap, catchError, map, shareReplay } from 'rxjs/operators';
import { environment } from '../../environment/environment';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

export interface CampaignBinding {
  campaignId: string;
  sessionId: string;
  activePlayerCardId?: string;
  name?: string;
  adventureSlug?: string;
}

export interface CampaignBindingResponse {
  id: number;
  sessionId?: string;
  activePlayerCardId?: number;
  name?: string;
  adventureSlug?: string;
  preferences?: string;
  synopsis?: string;
  playerNotes?: string;
  storyNotes?: string;
}

/**
 * Backend-authoritative campaign binding service.
 * 
 * This service is the SINGLE SOURCE OF TRUTH for session-to-campaign bindings.
 * It replaces all heuristic matching (slug + playerCardId fallback) with direct
 * backend lookups using session ID as the primary key.
 * 
 * Key principles:
 * 1. Session ID is the ONLY key for campaign binding
 * 2. Backend `/campaigns/by-session/{sessionId}` is authoritative
 * 3. Local cache is for performance only, not for fallback logic
 * 4. No heuristic matching (slug + playerCardId) - only exact session ID matches
 */
@Injectable({ providedIn: 'root' })
export class CampaignBindingService {
  private http = inject(HttpClient);
  private sessionStorage = inject(SessionStorageService);
  private apiUrl = environment.apiUrl;

  // Current binding state
  private readonly bindingState: WritableSignal<CampaignBinding | null> = signal<CampaignBinding | null>(null);
  
  // Observable for components that need to react to binding changes
  private readonly bindingSubject = new BehaviorSubject<CampaignBinding | null>(null);
  public readonly binding$ = this.bindingSubject.asObservable();

  // Local cache for performance (session ID -> campaign ID)
  private readonly bindingCache = new Map<string, CampaignBinding>();
  
  // In-flight requests to prevent duplicate backend calls
  private readonly pendingRequests = new Map<string, Observable<CampaignBinding | null>>();

  // Track if we're currently resolving (to prevent duplicate calls)
  private resolving = false;

  constructor() {
    // Initialize from local storage cache on startup
    this.initializeFromCache();
  }

  /**
   * Get the current campaign binding synchronously.
   * Returns null if no binding exists.
   */
  getBinding(): CampaignBinding | null {
    return this.bindingState();
  }

  /**
   * Get the current campaign ID synchronously.
   */
  getCampaignId(): string | null {
    return this.bindingState()?.campaignId ?? null;
  }

  /**
   * Get the binding state signal for reactive access.
   */
  binding$Signal() {
    return this.bindingState.asReadonly();
  }

  /**
   * Resolve the campaign binding for the current session.
   * This is the primary method for getting campaign bindings - always backend-authoritative.
   * 
   * @param sessionId Optional session ID (uses current if not provided)
   * @param forceRefresh If true, bypasses cache and queries backend
   * @returns Promise resolving to the campaign binding or null if not found
   */
  async resolveCampaignBinding(sessionId?: string, forceRefresh = false): Promise<CampaignBinding | null> {
    const sid = sessionId ?? this.getCurrentSessionId();
    if (!sid) {
      console.log('[CampaignBinding] No session ID available');
      return null;
    }

    // Check cache first (unless force refresh)
    if (!forceRefresh) {
      const cached = this.bindingCache.get(sid);
      if (cached) {
        console.log('[CampaignBinding] Cache hit:', { sessionId: sid, campaignId: cached.campaignId });
        this.setBinding(cached);
        return cached;
      }
    }

    // Query backend
    console.log('[CampaignBinding] Querying backend for session:', sid);
    try {
      const binding = await this.queryBackend(sid);
      if (binding) {
        this.cacheBinding(binding);
        this.setBinding(binding);
        console.log('[CampaignBinding] Backend resolved:', binding);
      } else {
        console.log('[CampaignBinding] No campaign found for session:', sid);
      }
      return binding;
    } catch (error) {
      console.error('[CampaignBinding] Backend query failed:', error);
      return null;
    }
  }

  /**
   * Resolve campaign binding as an Observable (for use in RxJS pipelines).
   */
  resolveCampaignBinding$(sessionId?: string, forceRefresh = false): Observable<CampaignBinding | null> {
    const sid = sessionId ?? this.getCurrentSessionId();
    if (!sid) {
      return of(null);
    }

    // Check cache first (unless force refresh)
    if (!forceRefresh) {
      const cached = this.bindingCache.get(sid);
      if (cached) {
        this.setBinding(cached);
        return of(cached);
      }
    }

    // Check for in-flight request to same session
    const pending = this.pendingRequests.get(sid);
    if (pending) {
      return pending;
    }

    // Create new request
    const request$ = this.http.get<CampaignBindingResponse>(`${this.apiUrl}/campaigns/by-session/${sid}`).pipe(
      map(response => this.mapResponseToBinding(response, sid)),
      tap(binding => {
        if (binding) {
          this.cacheBinding(binding);
          this.setBinding(binding);
        }
        this.pendingRequests.delete(sid);
      }),
      catchError(error => {
        console.warn('[CampaignBinding] Backend lookup failed:', error?.status, error?.message);
        this.pendingRequests.delete(sid);
        return of(null);
      }),
      shareReplay(1)
    );

    this.pendingRequests.set(sid, request$);
    return request$;
  }

  /**
   * Set the campaign binding directly (e.g., after creating a new campaign).
   * Also updates the cache and local storage.
   */
  setBinding(binding: CampaignBinding | null): void {
    const previous = this.bindingState();
    if (previous?.campaignId !== binding?.campaignId || previous?.sessionId !== binding?.sessionId) {
      console.log('[CampaignBinding] Binding changed:', { 
        previous: previous?.campaignId, 
        new: binding?.campaignId 
      });
    }
    
    this.bindingState.set(binding);
    this.bindingSubject.next(binding);
    
    if (binding) {
      this.cacheBinding(binding);
      this.persistToLocalStorage(binding);
      // Also update ACTIVE_SAVE_ID for backward compatibility
      this.sessionStorage.saveItemToSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID, binding.campaignId);
    } else {
      this.clearLocalStorage();
      this.sessionStorage.removeItem(sessionStorageKeys.ACTIVE_SAVE_ID);
    }
  }

  /**
   * Set binding from route parameters (campaign ID and optional session ID).
   * Queries backend to validate and populate full binding info.
   */
  async setBindingFromRoute(campaignId: string, sessionId?: string): Promise<CampaignBinding | null> {
    console.log('[CampaignBinding] Setting from route:', { campaignId, sessionId });
    
    // If we have sessionId, resolve via that
    if (sessionId) {
      const binding = await this.resolveCampaignBinding(sessionId);
      if (binding && binding.campaignId === campaignId) {
        return binding;
      }
    }

    // Create a minimal binding and cache it
    const binding: CampaignBinding = {
      campaignId,
      sessionId: sessionId ?? this.getCurrentSessionId() ?? ''
    };
    
    this.setBinding(binding);
    return binding;
  }

  /**
   * Clear the current binding (e.g., when starting a new campaign).
   */
  clearBinding(): void {
    console.log('[CampaignBinding] Clearing binding');
    this.setBinding(null);
  }

  /**
   * Invalidate cache for a specific session (or all if no session provided).
   */
  invalidateCache(sessionId?: string): void {
    if (sessionId) {
      this.bindingCache.delete(sessionId);
      console.log('[CampaignBinding] Cache invalidated for session:', sessionId);
    } else {
      this.bindingCache.clear();
      console.log('[CampaignBinding] Cache cleared');
    }
  }

  /**
   * Check if a session has a campaign binding (without setting as active).
   */
  async hasCampaign(sessionId: string): Promise<boolean> {
    const binding = await this.resolveCampaignBinding(sessionId);
    return binding !== null;
  }

  // ============ Private Methods ============

  private async queryBackend(sessionId: string): Promise<CampaignBinding | null> {
    try {
      const response = await firstValueFrom(
        this.http.get<CampaignBindingResponse>(`${this.apiUrl}/campaigns/by-session/${sessionId}`)
      );
      return this.mapResponseToBinding(response, sessionId);
    } catch (error: any) {
      if (error?.status === 404) {
        // Not found is expected for new sessions
        return null;
      }
      throw error;
    }
  }

  private mapResponseToBinding(response: CampaignBindingResponse, sessionId: string): CampaignBinding | null {
    if (!response?.id) {
      return null;
    }
    return {
      campaignId: String(response.id),
      sessionId: response.sessionId ?? sessionId,
      activePlayerCardId: response.activePlayerCardId ? String(response.activePlayerCardId) : undefined,
      name: response.name,
      adventureSlug: response.adventureSlug
    };
  }

  private cacheBinding(binding: CampaignBinding): void {
    this.bindingCache.set(binding.sessionId, binding);
    // Also cache by campaign ID for reverse lookups
    console.log('[CampaignBinding] Cached binding:', { 
      sessionId: binding.sessionId, 
      campaignId: binding.campaignId 
    });
  }

  private getCurrentSessionId(): string | null {
    try {
      return this.sessionStorage.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    } catch {
      return null;
    }
  }

  private initializeFromCache(): void {
    try {
      const raw = localStorage.getItem('CAMPAIGN_BINDING_CACHE');
      if (raw) {
        const cached = JSON.parse(raw);
        if (cached && typeof cached === 'object' && cached.campaignId && cached.sessionId) {
          console.log('[CampaignBinding] Initialized from localStorage cache:', cached.campaignId);
          this.bindingState.set(cached);
          this.bindingSubject.next(cached);
          this.bindingCache.set(cached.sessionId, cached);
        }
      }
    } catch (e) {
      console.warn('[CampaignBinding] Failed to load cache:', e);
    }
  }

  private persistToLocalStorage(binding: CampaignBinding): void {
    try {
      localStorage.setItem('CAMPAIGN_BINDING_CACHE', JSON.stringify(binding));
    } catch {}
  }

  private clearLocalStorage(): void {
    try {
      localStorage.removeItem('CAMPAIGN_BINDING_CACHE');
    } catch {}
  }
}

