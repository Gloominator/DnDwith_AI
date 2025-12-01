import { Injectable, signal } from '@angular/core';

export type ThemeMode = 'light' | 'dark';

@Injectable({ providedIn: 'root' })
export class ThemeSettingsService {
  private readonly STORAGE_KEY = 'THEME_SETTINGS';
  private readonly DARK_MODE_CLASS = 'dark-mode';

  private modeState = signal<ThemeMode>('light');

  constructor() {
    this.loadFromStorage();
    this.applyTheme();
  }

  getMode(): ThemeMode {
    return this.modeState();
  }

  isDarkMode(): boolean {
    return this.modeState() === 'dark';
  }

  setMode(mode: ThemeMode): void {
    this.modeState.set(mode);
    this.applyTheme();
    this.saveToStorage();
  }

  toggleMode(): void {
    const newMode = this.modeState() === 'dark' ? 'light' : 'dark';
    this.setMode(newMode);
  }

  private applyTheme(): void {
    if (typeof document === 'undefined') return;

    const html = document.documentElement;
    if (this.modeState() === 'dark') {
      html.classList.add(this.DARK_MODE_CLASS);
    } else {
      html.classList.remove(this.DARK_MODE_CLASS);
    }
  }

  private loadFromStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;

      const stored = localStorage.getItem(this.STORAGE_KEY);
      if (stored === 'dark' || stored === 'light') {
        this.modeState.set(stored);
      } else {
        // Check system preference on first load
        if (typeof window !== 'undefined' && window.matchMedia) {
          const prefersDark = window.matchMedia('(prefers-color-scheme: dark)').matches;
          this.modeState.set(prefersDark ? 'dark' : 'light');
        }
      }
    } catch (e) {
      console.warn('[ThemeSettings] Failed to load from storage:', e);
    }
  }

  private saveToStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;
      localStorage.setItem(this.STORAGE_KEY, this.modeState());
    } catch (e) {
      console.warn('[ThemeSettings] Failed to save to storage:', e);
    }
  }
}

