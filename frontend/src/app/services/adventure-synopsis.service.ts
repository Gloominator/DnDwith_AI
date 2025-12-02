import { Injectable, signal, WritableSignal } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class AdventureSynopsisService {
  private readonly STORAGE_KEY = 'ADVENTURE_SYNOPSIS';
  private readonly MAX_LEN = 20000; // shared cap with preferences enforced at UI level

  private readonly synopsisState: WritableSignal<string> = signal<string>('');
  private isDirty: boolean = false;

  constructor() {
    const stored = (typeof localStorage !== 'undefined') ? (localStorage.getItem(this.STORAGE_KEY) || '') : '';
    const clamped = this.clamp(stored || '');
    this.synopsisState.set(clamped);
    this.persist();
    // Do not mark dirty on init; send only when user changes it
    this.isDirty = false;
  }

  synopsis$() {
    return this.synopsisState;
  }

  getSynopsis(): string {
    return this.synopsisState();
  }

  setSynopsis(next: string): void {
    const clamped = this.clamp(next || '');
    if (clamped !== this.synopsisState()) {
      this.synopsisState.set(clamped);
      this.persist();
      this.isDirty = true;
    }
  }

  consumeDirtyPayload(): { synopsisUpdated: boolean; synopsis: string } | null {
    if (!this.isDirty) return null;
    this.isDirty = false;
    return { synopsisUpdated: true, synopsis: this.synopsisState() };
  }

  private clamp(text: string): string {
    if (!text) return '';
    return text.length > this.MAX_LEN ? text.slice(0, this.MAX_LEN) : text;
  }

  private persist(): void {
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem(this.STORAGE_KEY, this.synopsisState());
      }
    } catch {}
  }
}


