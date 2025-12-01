import { Injectable, signal, inject } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

export type RollVisibility = 'show-all' | 'hide-until-sent' | 'full-blind';

export interface RollVisibilityOption {
  value: RollVisibility;
  label: string;
  description: string;
}

@Injectable({ providedIn: 'root' })
export class RollVisibilityService {
  private readonly STORAGE_KEY = 'ROLL_VISIBILITY';
  private readonly DEFAULT: RollVisibility = 'hide-until-sent';
  
  // Markers for full-blind mode
  static readonly BLIND_MARKER_START = '[IDONTSEETHIS]';
  static readonly BLIND_MARKER_END = '[/IDONTSEETHIS]';

  private session = inject(SessionStorageService);
  private visibilityState = signal<RollVisibility>(this.DEFAULT);

  readonly options: RollVisibilityOption[] = [
    { 
      value: 'show-all', 
      label: 'Show All', 
      description: 'See roll details before and after sending' 
    },
    { 
      value: 'hide-until-sent', 
      label: 'Hide Until Sent', 
      description: 'Roll details hidden until you commit' 
    },
    { 
      value: 'full-blind', 
      label: 'Full Blind Mode', 
      description: 'Roll details always hidden' 
    }
  ];

  constructor() {
    this.loadFromStorage();
  }

  getVisibility(): RollVisibility {
    return this.visibilityState();
  }

  setVisibility(mode: RollVisibility): void {
    this.visibilityState.set(mode);
    this.saveToStorage();
  }

  /**
   * Whether the pending roll chevron should be expandable (clickable)
   * Only true for 'show-all' state
   */
  isExpandable(): boolean {
    return this.visibilityState() === 'show-all';
  }

  /**
   * Whether sent rolls should be hidden in chat
   * Only true for 'full-blind' state
   */
  shouldHideSentRolls(): boolean {
    return this.visibilityState() === 'full-blind';
  }

  /**
   * Wrap roll text in blind markers for storage
   */
  wrapInBlindMarkers(text: string): string {
    return `${RollVisibilityService.BLIND_MARKER_START}${text}${RollVisibilityService.BLIND_MARKER_END}`;
  }

  /**
   * Check if text contains blind markers
   */
  hasBlindMarkers(text: string): boolean {
    return text.includes(RollVisibilityService.BLIND_MARKER_START) && 
           text.includes(RollVisibilityService.BLIND_MARKER_END);
  }

  /**
   * Extract content from blind markers
   */
  extractFromBlindMarkers(text: string): string {
    const startMarker = RollVisibilityService.BLIND_MARKER_START;
    const endMarker = RollVisibilityService.BLIND_MARKER_END;
    const startIdx = text.indexOf(startMarker);
    const endIdx = text.indexOf(endMarker);
    
    if (startIdx === -1 || endIdx === -1 || endIdx <= startIdx) {
      return text;
    }
    
    return text.substring(startIdx + startMarker.length, endIdx);
  }

  /**
   * Remove blind markers from text (for when switching to show-all mode)
   */
  unwrapBlindMarkers(text: string): string {
    const startMarker = RollVisibilityService.BLIND_MARKER_START;
    const endMarker = RollVisibilityService.BLIND_MARKER_END;
    return text.replace(startMarker, '').replace(endMarker, '');
  }

  private getStorageKey(): string {
    try {
      const sid = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
      return sid ? `${this.STORAGE_KEY}::${sid}` : this.STORAGE_KEY;
    } catch {
      return this.STORAGE_KEY;
    }
  }

  private loadFromStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;
      
      const stored = localStorage.getItem(this.getStorageKey());
      if (stored === 'show-all' || stored === 'hide-until-sent' || stored === 'full-blind') {
        this.visibilityState.set(stored);
      } else {
        this.visibilityState.set(this.DEFAULT);
      }
    } catch (e) {
      console.warn('[RollVisibility] Failed to load from storage:', e);
    }
  }

  private saveToStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;
      localStorage.setItem(this.getStorageKey(), this.visibilityState());
    } catch (e) {
      console.warn('[RollVisibility] Failed to save to storage:', e);
    }
  }
}

