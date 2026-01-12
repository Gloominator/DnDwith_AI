import { Injectable, inject, signal, WritableSignal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environment/environment';
import { Observable, of, from } from 'rxjs';
import { catchError, tap, map } from 'rxjs/operators';

/**
 * Custom Script - User-created adventure scripts
 */
export interface CustomScript {
  id: string;           // Unique identifier (UUID or slug)
  slug: string;         // URL-safe identifier
  title: string;        // Display name
  blurb: string;        // Short description
  synopsis: string;     // The full adventure script content
  createdAt: number;    // Timestamp
  updatedAt?: number;   // Last modified timestamp
}

/**
 * Request payload for creating/updating a script
 */
export interface CustomScriptPayload {
  title: string;
  blurb?: string;
  synopsis: string;
}

/**
 * Quiz answers for script generation
 */
export interface ScriptGenerationRequest {
  quizAnswers: Record<string, any>;
}

/**
 * Response from script generation endpoint
 */
export interface ScriptGenerationResponse {
  script: string;
  success: boolean;
  error?: string;
}

/**
 * Request for pasting a custom script
 */
export interface PasteScriptRequest {
  script: string;
  title?: string;
}

@Injectable({ providedIn: 'root' })
export class CustomScriptsService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;
  
  private readonly STORAGE_KEY = 'CUSTOM_SCRIPTS';
  private readonly scriptsState: WritableSignal<CustomScript[]> = signal<CustomScript[]>([]);
  
  constructor() {
    this.loadFromStorage();
  }
  
  /**
   * Get reactive list of all custom scripts
   */
  list$() {
    return this.scriptsState.asReadonly();
  }
  
  /**
   * Get current list synchronously
   */
  list(): CustomScript[] {
    return this.scriptsState();
  }
  
  /**
   * Check if any custom scripts exist
   */
  hasScripts(): boolean {
    return this.scriptsState().length > 0;
  }
  
  /**
   * Get a single script by slug
   */
  getBySlug(slug: string): CustomScript | null {
    return this.scriptsState().find(s => s.slug === slug) || null;
  }
  
  /**
   * Get a single script by ID
   */
  getById(id: string): CustomScript | null {
    return this.scriptsState().find(s => s.id === id) || null;
  }
  
  /**
   * Create a new custom script
   * Waits for backend sync to complete before returning to avoid race conditions
   * with refresh() on the start-journey page.
   */
  create(payload: CustomScriptPayload): Observable<CustomScript> {
    console.log('[SYNOPSIS_TRACE] 4️⃣ CustomScriptsService.create called - payload.synopsis length:', payload.synopsis?.length ?? 0);
    
    const now = Date.now();
    const id = this.generateId();
    const slug = this.generateSlug(payload.title);
    
    const script: CustomScript = {
      id,
      slug: this.ensureUniqueSlug(slug),
      title: payload.title.trim(),
      blurb: (payload.blurb || '').trim() || 'Custom adventure script',
      synopsis: payload.synopsis,
      createdAt: now,
      updatedAt: now
    };
    
    console.log('[SYNOPSIS_TRACE] 5️⃣ CustomScript object created - synopsis length:', script.synopsis?.length ?? 0, 'id:', id, 'slug:', slug);
    
    // Add to local state immediately (optimistic update)
    this.scriptsState.update(scripts => [...scripts, script]);
    this.persistToStorage();
    
    console.log('[SYNOPSIS_TRACE] 6️⃣ Persisted to localStorage, scriptsState count:', this.scriptsState().length);
    
    // Wait for backend sync to complete before returning
    // This prevents race condition where navigation triggers refresh() before sync completes
    return this.syncToBackend(script).pipe(
      map(() => {
        console.log('[CustomScripts] Backend sync completed for script:', id);
        return script;
      }),
      catchError((err) => {
        // Backend sync failed, but local state is already updated - proceed anyway
        console.warn('[CustomScripts] Backend sync failed, using local state:', err);
        return of(script);
      })
    );
  }
  
  /**
   * Update an existing script
   */
  update(id: string, payload: Partial<CustomScriptPayload>): Observable<CustomScript | null> {
    const existing = this.getById(id);
    if (!existing) {
      return of(null);
    }
    
    const updated: CustomScript = {
      ...existing,
      title: payload.title?.trim() || existing.title,
      blurb: payload.blurb?.trim() || existing.blurb,
      synopsis: payload.synopsis ?? existing.synopsis,
      updatedAt: Date.now()
    };
    
    // Update slug if title changed
    if (payload.title && payload.title !== existing.title) {
      const newSlug = this.generateSlug(payload.title);
      updated.slug = this.ensureUniqueSlug(newSlug, id);
    }
    
    this.scriptsState.update(scripts => 
      scripts.map(s => s.id === id ? updated : s)
    );
    this.persistToStorage();
    
    // Try to sync with backend
    this.syncToBackend(updated).subscribe({
      error: (err) => console.warn('[CustomScripts] Backend sync failed:', err)
    });
    
    return of(updated);
  }
  
  /**
   * Delete a script by ID
   */
  delete(id: string): Observable<boolean> {
    const existing = this.getById(id);
    if (!existing) {
      return of(false);
    }
    
    this.scriptsState.update(scripts => scripts.filter(s => s.id !== id));
    this.persistToStorage();
    
    // Try to delete from backend
    this.deleteFromBackend(id).subscribe({
      error: (err) => console.warn('[CustomScripts] Backend delete failed:', err)
    });
    
    return of(true);
  }
  
  /**
   * Refresh list from backend (if available)
   */
  refresh(): void {
    this.fetchFromBackend().subscribe({
      next: (scripts) => {
        if (scripts && scripts.length > 0) {
          // Merge with local scripts (backend is source of truth)
          this.scriptsState.set(scripts);
          this.persistToStorage();
        }
      },
      error: () => {
        // Backend unavailable, keep local state
        console.log('[CustomScripts] Backend unavailable, using local storage');
      }
    });
  }
  
  /**
   * Generate a new adventure script using the AI Script Writer
   * @param quizAnswers The quiz answers from the script creator quiz
   * @returns Observable containing the generated script markdown
   */
  generateScript(quizAnswers: Record<string, any>): Observable<ScriptGenerationResponse> {
    const request: ScriptGenerationRequest = { quizAnswers };
    return this.http.post<ScriptGenerationResponse>(`${this.apiUrl}/scripts/generate`, request);
  }
  
  /**
   * Save a pasted script directly (no AI generation)
   * @param script The pasted script content
   * @param title Optional title for the script
   * @returns Observable containing the saved CustomScript
   */
  pasteScript(script: string, title?: string): Observable<CustomScript> {
    const request: PasteScriptRequest = { script, title };
    return this.http.post<CustomScript>(`${this.apiUrl}/scripts/paste`, request).pipe(
      tap(saved => {
        // Add to local state
        this.scriptsState.update(scripts => [...scripts, saved]);
        this.persistToStorage();
      })
    );
  }
  
  // =========================================================================
  // Private helpers
  // =========================================================================
  
  private loadFromStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;
      const raw = localStorage.getItem(this.STORAGE_KEY);
      console.log('[SYNOPSIS_TRACE] 📂 loadFromStorage - raw length:', raw?.length ?? 0);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) {
          console.log('[SYNOPSIS_TRACE] 📂 loadFromStorage - parsed scripts count:', parsed.length);
          parsed.forEach((s: any, i: number) => {
            console.log(`[SYNOPSIS_TRACE] 📂 Script ${i}: slug="${s.slug}", synopsis length=${s.synopsis?.length ?? 0}`);
          });
          this.scriptsState.set(parsed);
        }
      }
    } catch (e) {
      console.error('[CustomScripts] Failed to load from storage:', e);
    }
  }
  
  private persistToStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;
      localStorage.setItem(this.STORAGE_KEY, JSON.stringify(this.scriptsState()));
    } catch (e) {
      console.error('[CustomScripts] Failed to persist to storage:', e);
    }
  }
  
  private generateId(): string {
    // Simple UUID v4 generator
    return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
      const r = Math.random() * 16 | 0;
      const v = c === 'x' ? r : (r & 0x3 | 0x8);
      return v.toString(16);
    });
  }
  
  private generateSlug(title: string): string {
    return title
      .toLowerCase()
      .trim()
      .replace(/[^a-z0-9\s-]/g, '')  // Remove special chars
      .replace(/\s+/g, '-')          // Spaces to hyphens
      .replace(/-+/g, '-')           // Collapse multiple hyphens
      .slice(0, 50);                 // Limit length
  }
  
  private ensureUniqueSlug(slug: string, excludeId?: string): string {
    const existing = this.scriptsState()
      .filter(s => excludeId ? s.id !== excludeId : true)
      .map(s => s.slug);
    
    if (!existing.includes(slug)) {
      return slug;
    }
    
    // Add numeric suffix
    let counter = 1;
    let candidate = `${slug}-${counter}`;
    while (existing.includes(candidate)) {
      counter++;
      candidate = `${slug}-${counter}`;
    }
    return candidate;
  }
  
  // =========================================================================
  // Backend sync (Phase 2+)
  // =========================================================================
  
  private fetchFromBackend(): Observable<CustomScript[]> {
    return this.http.get<CustomScript[]>(`${this.apiUrl}/scripts`).pipe(
      catchError(() => of([]))
    );
  }
  
  private syncToBackend(script: CustomScript): Observable<any> {
    return this.http.post(`${this.apiUrl}/scripts`, script).pipe(
      catchError(() => of(null))
    );
  }
  
  private deleteFromBackend(id: string): Observable<any> {
    return this.http.delete(`${this.apiUrl}/scripts/${id}`).pipe(
      catchError(() => of(null))
    );
  }
}

