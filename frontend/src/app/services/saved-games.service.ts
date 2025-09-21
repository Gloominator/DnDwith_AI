import { Injectable, inject, signal, WritableSignal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environment/environment';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { ChatMessage } from '../api/chat.service';
import { of } from 'rxjs';
import { catchError } from 'rxjs/operators';

export interface SavedGame {
  id: string;
  name: string;
  lastPlayed: number;
}

@Injectable({ providedIn: 'root' })
export class SavedGamesService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;
  private session = inject(SessionStorageService);

  private readonly STORAGE_KEY = 'SAVED_GAMES'; // legacy localseed for first run
  private readonly gamesState: WritableSignal<SavedGame[]> = signal<SavedGame[]>([]);
  private readonly activeSaveIdState: WritableSignal<string | null> = signal<string | null>(null);

  constructor() {
    this.seedIfEmpty();
    this.refresh();
  }

  list$() { return this.gamesState.asReadonly(); }
  activeSaveId$() { return this.activeSaveIdState.asReadonly(); }

  list(): SavedGame[] { return this.gamesState(); }
  activeSaveId(): string | null { return this.activeSaveIdState(); }

  setActiveSaveId(id: string | null): void {
    this.activeSaveIdState.set(id);
    try { if (id) this.session.saveItemToSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID, id); } catch {}
  }

  // Backend models for saves
  createOrUpdate(payload: {
    id: string;
    name: string;
    adventureSlug?: string;
    createdAt?: number;
    lastPlayed: number;
    preferences?: string;
    synopsis?: string;
    playerCardJson?: string;
    adventureSummary?: any;
    messages?: ChatMessage[];
  }) {
    const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) as string;
    return this.http.post<any>(`${this.apiUrl}/saves/upsert`, payload, { params: { sessionId } });
  }

  read(id: string) {
    const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) as string;
    return this.http.get<any>(`${this.apiUrl}/saves/read`, { params: { sessionId, id } });
  }

  delete(id: string) {
    const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) as string;
    return this.http.delete<any>(`${this.apiUrl}/saves`, { params: { sessionId, id } });
  }

  exportAll() {
    const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) as string;
    return this.http.get(`${this.apiUrl}/saves/export`, { params: { sessionId }, responseType: 'text' });
  }

  importAll(json: string) {
    const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) as string;
    // Ensure correct Content-Type and body shape
    return this.http.post<any[]>(`${this.apiUrl}/saves/import`, json, {
      params: { sessionId },
      headers: { 'Content-Type': 'application/json' }
    });
  }

  touch(id: string): void {
    // Keep legacy local list in sync for UI immediacy; actual persistence via backend
    const next = this.getFromStorage().map(g => g.id === id ? { ...g, lastPlayed: Date.now() } : g);
    this.setToStorage(next);
    this.refresh();
  }

  refresh(): void {
    // Merge backend saves into local list for UI
    try {
      const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) as string;
      this.http.get<any[]>(`${this.apiUrl}/saves`, { params: { sessionId } })
        .pipe(catchError(() => of([] as any[])))
        .subscribe(list => {
        const merged = list && Array.isArray(list)
          ? list.map(s => ({ id: s.id, name: s.name, lastPlayed: s.lastPlayed as number }))
          : [];
        // Seed legacy ones too for continuity
        const legacy = this.getFromStorage();
        const map = new Map<string, SavedGame>();
        for (const g of [...legacy, ...merged]) { map.set(g.id, g); }
        const finalList = Array.from(map.values()).sort((a, b) => b.lastPlayed - a.lastPlayed);
        this.gamesState.set(finalList);
        });
    } catch {
      this.gamesState.set(this.getFromStorage().sort((a, b) => b.lastPlayed - a.lastPlayed));
    }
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


