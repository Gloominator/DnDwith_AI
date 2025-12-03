import { Injectable, WritableSignal, computed, signal } from '@angular/core';
import { PlayerCard } from '../shared/interfaces/player-card.interface';
import { PlayerCardStateService } from './player-card-state.service';

export type PendingKey = 'hp' | 'exp' | 'currency' | 'quantity';

export interface PendingNumberChange { old: number; next: number; logLine?: string; }
export interface PendingHpChange {
  old: { current: number; maximum: number; tempHP?: number };
  next: { current: number; maximum: number; tempHP?: number };
  logLine?: string;
}
export interface PendingQuantityChange {
  itemId: string;
  name: string;
  oldQty: number;
  newQty: number;
}

export interface PendingChangesState {
  hp?: PendingHpChange;
  exp?: PendingNumberChange;
  currency?: PendingNumberChange;
  quantity?: PendingQuantityChange[];
}

@Injectable({ providedIn: 'root' })
export class PendingStatsService {
  private readonly pendingState: WritableSignal<PendingChangesState> = signal({});
  public readonly pending$ = this.pendingState.asReadonly();
  public readonly hasPending$ = computed(() => {
    const p = this.pendingState();
    return !!(p.hp || p.exp || p.currency || (p.quantity && p.quantity.length > 0));
  });

  constructor(private playerState: PlayerCardStateService) {}

  propose(partial: PendingChangesState): void {
    const current = this.pendingState();
    this.pendingState.set({ ...current, ...partial });
  }

  reject(key: PendingKey): void {
    const next = { ...this.pendingState() } as PendingChangesState;
    delete (next as any)[key];
    this.pendingState.set(next);
  }

  rejectAll(): void {
    this.pendingState.set({});
  }

  accept(key: PendingKey): void {
    const pending = this.pendingState();
    const entry = (pending as any)[key];
    if (!entry) return;

    const currentCard = this.playerState.playerCard$();
    if (!currentCard) {
      // Clear even if we cannot commit to avoid stale state
      this.reject(key);
      return;
    }

    let updated: PlayerCard = { ...currentCard } as PlayerCard;

    if (key === 'hp') {
      const next = (entry as PendingHpChange).next;
      const logLine = (entry as PendingHpChange).logLine;
      const nextTemp = Number((next as any)?.tempHP ?? (updated as any)?.tempHP ?? 0);
      updated = { ...updated, hp: { current: next.current, maximum: next.maximum }, tempHP: nextTemp } as PlayerCard;
      if (logLine) {
        const existing = (updated.hpLog || '').split('\n').filter(Boolean);
        const nextLines = [logLine, ...existing].slice(0, 5);
        updated = { ...updated, hpLog: nextLines.join('\n') };
      }
    } else if (key === 'exp') {
      const next = (entry as PendingNumberChange).next;
      const logLine = (entry as PendingNumberChange).logLine;
      updated = { ...updated, exp: next } as PlayerCard;
      if (logLine) {
        const existing = (updated.expLog || '').split('\n').filter(Boolean);
        const nextLines = [logLine, ...existing].slice(0, 5);
        updated = { ...updated, expLog: nextLines.join('\n') } as PlayerCard;
      }
    } else if (key === 'currency') {
      const next = (entry as PendingNumberChange).next;
      const logLine = (entry as PendingNumberChange).logLine;
      updated = { ...updated, currency: next } as PlayerCard;
      if (logLine) {
        const existing = (updated.currencyLog || '').split('\n').filter(Boolean);
        const nextLines = [logLine, ...existing].slice(0, 5);
        updated = { ...updated, currencyLog: nextLines.join('\n') } as PlayerCard;
      }
    } else if (key === 'quantity') {
      const changes = entry as PendingQuantityChange[];
      if (changes && changes.length > 0) {
        const loot = Array.isArray((updated as any).loot) ? [...(updated as any).loot] : [];
        const logLines: string[] = [];
        for (const chg of changes) {
          const idx = loot.findIndex((it: any) => {
            const id = (it?.item_id_suggestion || it?.id_suggestion || '').toString().toLowerCase();
            return id === chg.itemId.toLowerCase();
          });
          if (idx >= 0) {
            loot[idx] = { ...loot[idx], quantity: chg.newQty };
            logLines.push(`${chg.oldQty}->${chg.newQty}; ${chg.name}`);
          }
        }
        updated = { ...updated, loot } as any;
        // Update consumablesLog
        if (logLines.length > 0) {
          const existing = ((updated as any).consumablesLog || '').split('\n').filter(Boolean);
          const nextLines = [...logLines, ...existing].slice(0, 10);
          (updated as any).consumablesLog = nextLines.join('\n');
        }
      }
    }

    this.playerState.updatePlayerCard(updated);

    this.reject(key);
  }

  acceptAll(): void {
    const p = this.pendingState();
    if (p.hp) this.accept('hp');
    if (p.exp) this.accept('exp');
    if (p.currency) this.accept('currency');
    if (p.quantity && p.quantity.length > 0) this.accept('quantity');
  }
} 