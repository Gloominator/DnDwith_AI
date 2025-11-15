import { Injectable, inject } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

export type CampaignPhase = 'create' | 'quiz' | 'session0' | 'play';

@Injectable({ providedIn: 'root' })
export class PhaseTrackerService {
  private session = inject(SessionStorageService);
  private readonly lsKey = sessionStorageKeys.CURRENT_PHASE;

  getPhase(): CampaignPhase | null {
    const sessionValue = this.session.getItemFromSessionStorage(this.lsKey);
    if (this.isValidPhase(sessionValue)) {
      return sessionValue;
    }
    const localValue = this.readLocalStorage();
    if (this.isValidPhase(localValue)) {
      return localValue;
    }
    return null;
  }

  setPhase(phase: CampaignPhase): void {
    if (!phase) {
      return;
    }
    try {
      this.session.saveItemToSessionStorage(this.lsKey, phase);
    } catch {}
    try {
      localStorage.setItem(this.lsKey, phase);
    } catch {}
  }

  clearPhase(): void {
    try {
      this.session.removeItem(this.lsKey);
    } catch {}
    try {
      localStorage.removeItem(this.lsKey);
    } catch {}
  }

  private readLocalStorage(): string | null {
    try {
      return localStorage.getItem(this.lsKey);
    } catch {
      return null;
    }
  }

  private isValidPhase(value: string | null): value is CampaignPhase {
    return value === 'create' || value === 'quiz' || value === 'session0' || value === 'play';
  }
}

