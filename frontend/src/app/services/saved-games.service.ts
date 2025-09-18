import { Injectable, signal, WritableSignal } from '@angular/core';

export interface SavedGame {
  id: string;
  name: string;
  lastPlayed: number;
}

@Injectable({ providedIn: 'root' })
export class SavedGamesService {
  private readonly STORAGE_KEY = 'SAVED_GAMES';
  private readonly gamesState: WritableSignal<SavedGame[]> = signal<SavedGame[]>([]);

  constructor() {
    this.seedIfEmpty();
    this.refreshFromStorage();
  }

  list$() {
    return this.gamesState.asReadonly();
  }

  list(): SavedGame[] {
    return this.gamesState();
  }

  createStubSave(name: string): SavedGame {
    const game: SavedGame = {
      id: cryptoRandomId(),
      name,
      lastPlayed: Date.now()
    };
    const next = [...this.getFromStorage(), game];
    this.setToStorage(next);
    this.refreshFromStorage();
    return game;
  }

  touch(id: string): void {
    const list = this.getFromStorage();
    const next = list.map(g => g.id === id ? { ...g, lastPlayed: Date.now() } : g);
    this.setToStorage(next);
    this.refreshFromStorage();
  }

  private refreshFromStorage(): void {
    this.gamesState.set(this.getFromStorage().sort((a, b) => b.lastPlayed - a.lastPlayed));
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


