import { Injectable, inject, signal, WritableSignal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, of, BehaviorSubject, firstValueFrom } from 'rxjs';
import { tap, catchError, map } from 'rxjs/operators';
import { environment } from '../../environment/environment';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

export interface SessionCreateResponse {
  sessionId: string;
  createdAt: string;
}

export interface SessionValidateResponse {
  sessionId: string;
  valid: boolean;
  format: 'backend' | 'legacy' | 'invalid';
}

/**
 * Backend-authoritative session ID management service.
 * 
 * This service centralizes all session ID operations:
 * - Creates new session IDs via backend API
 * - Caches session IDs locally for offline resilience
 * - Validates session ID formats
 * - Provides a single source of truth for the current session ID
 * 
 * Migration note: Legacy client-generated IDs (Date.now().toString(36)) are still
 * accepted for backward compatibility but new sessions should always be created
 * via the backend.
 */
@Injectable({ providedIn: 'root' })
export class SessionIdService {
  private http = inject(HttpClient);
  private sessionStorage = inject(SessionStorageService);
  private apiUrl = environment.apiUrl;

  // Current session ID state
  private readonly sessionIdState: WritableSignal<string | null> = signal<string | null>(null);
  
  // Observable for components that need to react to session ID changes
  private readonly sessionIdSubject = new BehaviorSubject<string | null>(null);
  public readonly sessionId$ = this.sessionIdSubject.asObservable();

  // Track if we're currently creating a session (to prevent duplicate calls)
  private creatingSession = false;
  private creationPromise: Promise<string> | null = null;

  constructor() {
    // Initialize from local cache on startup
    this.initializeFromCache();
  }

  /**
   * Get the current session ID synchronously.
   * Returns null if no session exists.
   */
  getSessionId(): string | null {
    return this.sessionIdState();
  }

  /**
   * Get the session ID signal for reactive access.
   */
  sessionId$Signal() {
    return this.sessionIdState.asReadonly();
  }

  /**
   * Ensure a session ID exists, creating one from backend if needed.
   * This is the primary method components should use.
   * 
   * @returns Promise resolving to the session ID (existing or newly created)
   */
  async ensureSessionId(): Promise<string> {
    // Return existing session ID if available
    const existing = this.sessionIdState();
    if (existing) {
      return existing;
    }

    // Check local cache (in case state wasn't initialized)
    const cached = this.getFromCache();
    if (cached) {
      this.setSessionId(cached);
      return cached;
    }

    // Create new session ID from backend
    return this.createNewSessionId();
  }

  /**
   * Create a new session ID from the backend.
   * Used when starting a new campaign/adventure.
   * 
   * @returns Promise resolving to the new session ID
   */
  async createNewSessionId(): Promise<string> {
    // Prevent duplicate concurrent creation calls
    if (this.creatingSession && this.creationPromise) {
      console.log('[SessionIdService] Session creation already in progress, waiting...');
      return this.creationPromise;
    }

    this.creatingSession = true;
    this.creationPromise = this.doCreateSession();
    
    try {
      const sessionId = await this.creationPromise;
      return sessionId;
    } finally {
      this.creatingSession = false;
      this.creationPromise = null;
    }
  }

  /**
   * Set the session ID (e.g., when loading from a saved campaign).
   * Updates both state and cache.
   */
  setSessionId(sessionId: string | null): void {
    const previous = this.sessionIdState();
    if (previous !== sessionId) {
      console.log('[SessionIdService] Session ID changed:', { previous, new: sessionId });
    }
    
    this.sessionIdState.set(sessionId);
    this.sessionIdSubject.next(sessionId);
    
    if (sessionId) {
      this.persistToCache(sessionId);
    } else {
      this.clearCache();
    }
  }

  /**
   * Clear the current session ID.
   * Used when starting fresh or logging out.
   */
  clearSession(): void {
    console.log('[SessionIdService] Clearing session');
    this.setSessionId(null);
  }

  /**
   * Validate a session ID format via backend.
   */
  validateSessionId(sessionId: string): Observable<SessionValidateResponse> {
    return this.http.get<SessionValidateResponse>(`${this.apiUrl}/sessions/validate/${sessionId}`).pipe(
      tap(response => console.log('[SessionIdService] Validation response:', response)),
      catchError((error) => {
        console.error('[SessionIdService] Validation error:', error);
        // Return a conservative "valid" for legacy IDs on error
        const isLegacy = this.isLegacyFormat(sessionId);
        return of({
          sessionId,
          valid: isLegacy,
          format: isLegacy ? 'legacy' : 'invalid'
        } as SessionValidateResponse);
      })
    );
  }

  /**
   * Check if a session ID is in the legacy client-generated format.
   */
  isLegacyFormat(sessionId: string): boolean {
    if (!sessionId || sessionId.length < 6 || sessionId.length > 12) {
      return false;
    }
    // Legacy format was pure base36 timestamp
    if (sessionId.includes('_')) {
      return false; // New format uses underscore
    }
    try {
      const num = parseInt(sessionId, 36);
      return !isNaN(num) && num > 0;
    } catch {
      return false;
    }
  }

  /**
   * Check if a session ID is in the new backend format.
   */
  isBackendFormat(sessionId: string): boolean {
    if (!sessionId || !sessionId.includes('_')) {
      return false;
    }
    const parts = sessionId.split('_', 2);
    if (parts.length !== 2) return false;
    try {
      const timestamp = parseInt(parts[0], 36);
      return !isNaN(timestamp) && timestamp > 0 && parts[1].length >= 8;
    } catch {
      return false;
    }
  }

  // ============ Private Methods ============

  private async doCreateSession(): Promise<string> {
    console.log('[SessionIdService] Creating new session ID via backend...');
    
    try {
      const response = await firstValueFrom(
        this.http.post<SessionCreateResponse>(`${this.apiUrl}/sessions/create`, {}).pipe(
          tap(res => console.log('[SessionIdService] Backend response:', res)),
          catchError((error) => {
            console.error('[SessionIdService] Backend session creation failed:', error);
            // Fallback to legacy format for offline resilience
            return of(this.createFallbackSession());
          })
        )
      );

      const sessionId = response.sessionId;
      this.setSessionId(sessionId);
      console.log('[SessionIdService] Session created:', sessionId);
      return sessionId;
    } catch (error) {
      console.error('[SessionIdService] Unexpected error creating session:', error);
      // Fallback to legacy format
      const fallback = this.createFallbackSession();
      this.setSessionId(fallback.sessionId);
      return fallback.sessionId;
    }
  }

  /**
   * Create a fallback session ID when backend is unavailable.
   * Uses the legacy format for backward compatibility.
   */
  private createFallbackSession(): SessionCreateResponse {
    const sessionId = Date.now().toString(36);
    console.warn('[SessionIdService] Using fallback session ID (offline mode):', sessionId);
    return {
      sessionId,
      createdAt: String(Date.now())
    };
  }

  private initializeFromCache(): void {
    const cached = this.getFromCache();
    if (cached) {
      console.log('[SessionIdService] Initialized from cache:', cached);
      this.sessionIdState.set(cached);
      this.sessionIdSubject.next(cached);
    }
  }

  private getFromCache(): string | null {
    try {
      return this.sessionStorage.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    } catch {
      return null;
    }
  }

  private persistToCache(sessionId: string): void {
    try {
      this.sessionStorage.saveItemToSessionStorage(sessionStorageKeys.SESSION_ID, sessionId);
      // Also persist to localStorage for cross-tab awareness
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem('LAST_SESSION_ID', sessionId);
      }
    } catch (e) {
      console.warn('[SessionIdService] Failed to persist session ID:', e);
    }
  }

  private clearCache(): void {
    try {
      this.sessionStorage.removeItem(sessionStorageKeys.SESSION_ID);
      if (typeof localStorage !== 'undefined') {
        localStorage.removeItem('LAST_SESSION_ID');
      }
    } catch {}
  }
}

