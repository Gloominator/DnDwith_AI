import { Component, inject, Signal, signal, WritableSignal, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ButtonDirective } from 'primeng/button';
import { Router } from '@angular/router';
import { RouteNames } from '../../shared/const/route-names';
import { SavedGamesService, SavedGame } from '../../services/saved-games.service';
import { AdventureSynopsisService } from '../../services/adventure-synopsis.service';
import { HttpClient } from '@angular/common/http';
import { SessionStorageService } from '../../services/session-storage.service';
import { sessionStorageKeys } from '../../shared/const/session-storage-keys';
import { PlayerPreferencesService } from '../../services/player-preferences.service';
import { PlayerCardStateService } from '../../services/player-card-state.service';

type NewCampaignContext = {
  sessionId: string;
  adventureSlug: string;
  createdAt: number;
};

@Component({
  selector: 'start-journey',
  imports: [
    CommonModule,
    ButtonDirective
  ],
  templateUrl: './start-journey.component.html',
  standalone: true,
})
export class StartJourneyComponent implements OnInit {
  private readonly router: Router = inject(Router);
  private readonly savedGames = inject(SavedGamesService);
  private readonly synopsis = inject(AdventureSynopsisService);
  private readonly http = inject(HttpClient);
  private readonly session = inject(SessionStorageService);
  private readonly prefs = inject(PlayerPreferencesService);
  private readonly playerState = inject(PlayerCardStateService);
  private readonly defaultCharacterName = 'nameless wanderer';

  // UI state: 'saves' (Saved games) | 'new' (Choose premade)
  private readonly viewState: WritableSignal<'saves' | 'new'> = signal<'saves' | 'new'>('saves');
  loading: WritableSignal<boolean> = signal(false);

  // Saved games stream
  savedGamesList: Signal<SavedGame[]> = this.savedGames.list$();

  // Premade list (single for now)
  premades: { slug: string; title?: string; blurb: string }[] = [
    { slug: 'Wizard of Oz', title: 'Wizard of Oz', blurb: 'Follow the Yellow Brick Road into a wondrous land and uncover its mysteries.' }
  ];

  // View helpers
  showingSaves(): boolean { return this.viewState() === 'saves'; }
  showingNew(): boolean { return this.viewState() === 'new'; }

  // Saved list display helpers
  private premadeBySlug(slug?: string | null): { slug: string; title?: string; blurb: string } | null {
    if (!slug) return null;
    const s = this.premades.find(p => (p.slug || '').toLowerCase() === String(slug).toLowerCase());
    return s || null;
  }

  adventureTitle(g: SavedGame): string {
    const pm = this.premadeBySlug((g as any).adventureSlug);
    // Prefer explicit title from premade; fallback to slug; then legacy name
    return (pm?.title || (g as any).adventureSlug || g.name || 'Adventure').toString();
  }

  adventureBlurb(g: SavedGame): string {
    const pm = this.premadeBySlug((g as any).adventureSlug);
    return pm?.blurb || '';
  }

  displayTitle(g: SavedGame): string {
    const title = this.adventureTitle(g);
    const phase = this.getPhase(g);
    if (phase === 'create' || phase === 'quiz') {
      return `${title} - Unfinished Character Creation`;
    }
    const hero = this.heroName(g);
    if (phase === 'session0') {
      return `${title} - ${hero} (session 0)`;
    }
    if (phase === 'play') {
      return `${title} - ${hero}`;
    }
    return `${title} - ${hero} (phase unknown)`;
  }

  gameStateLabel(g: SavedGame): string {
    const phase = this.getPhase(g);
    if (phase === 'create' || phase === 'quiz') {
      return 'Unfinished character creation';
    }
    const hero = this.heroName(g);
    if (phase === 'session0') {
      return `${hero} in session 0 phase`;
    }
    if (phase === 'play') {
      return `${hero} in campaign phase`;
    }
    return `${hero} in phase unknown`;
  }

  private heroName(g: SavedGame): string {
    const named = typeof (g as any)?.characterName === 'string' ? ((g as any).characterName as string).trim() : '';
    if (named) {
      return named;
    }
    const legacy = this.extractNameFromCampaignTitle(g?.name);
    if (legacy) {
      return legacy;
    }
    return this.defaultCharacterName;
  }

  private extractNameFromCampaignTitle(name?: string | null): string | null {
    if (!name || typeof name !== 'string') {
      return null;
    }
    const separators = ['—', '–', '-'];
    for (const sep of separators) {
      if (!name.includes(sep)) {
        continue;
      }
      const parts = name.split(sep).map(part => part.trim()).filter(Boolean);
      if (parts.length >= 2) {
        return parts[1];
      }
    }
    return null;
  }

  private getPhase(g: SavedGame): string | null {
    const phase = (g as any)?.phase;
    if (phase === 'create' || phase === 'quiz' || phase === 'session0' || phase === 'play') {
      return phase;
    }
    return null;
  }

  ngOnInit(): void {
    // Ensure a session id exists on the start screen to avoid backend calls with sessionId=null
    try {
      let sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
      if (!sessionId) {
        sessionId = Date.now().toString(36);
        this.session.saveItemToSessionStorage(sessionStorageKeys.SESSION_ID, sessionId);
      }
    } catch {}

    // Refresh list when landing on this screen
    try { this.savedGames.refresh(); } catch {}
  }
  goToNew(): void { this.viewState.set('new'); }
  goBack(): void { this.viewState.set('saves'); }

  continueGame(game: SavedGame): void {
    try { this.savedGames.touch(game.id); } catch {}
    try { this.savedGames.syncFromRoute(game.id, game.sessionId); } catch {}
    void this.router.navigate([RouteNames.campaign, game.id]);
  }

  deleteGame(game: SavedGame): void {
    const sure = confirm(`Delete save "${game.name}"? This cannot be undone.`);
    if (!sure) return;
    this.savedGames.delete(game.id).subscribe({
      next: () => {
        const active = this.savedGames.activeSaveId();
        if (active === game.id) {
          this.savedGames.setActiveSaveId(null);
          this.playerState.clearSummaryForNewSession();
        }
        this.savedGames.refresh();
      },
      error: () => this.savedGames.refresh()
    });
  }

  startPremade(slug: string): void {
    if (this.loading()) return;
    this.loading.set(true);
    // Begin New Game hygiene: clear any active save and prior run state, and create a new session id
    try {
      // Clear active save so no restore happens on chat screen
      this.savedGames.setActiveSaveId(null);
      this.playerState.clearSummaryForNewSession();
      // Clear player card state for new campaign (resets hydration state)
      this.playerState.clearForNewCampaign();
      // Clear histories and session 0 quiz block
      sessionStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_QUIZ_BLOCK as any);
      // Clear hero and summary snapshots
      sessionStorage.removeItem(sessionStorageKeys.HERO as any);
      sessionStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
      sessionStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      // Also clear localStorage mirrors if present
      if (typeof localStorage !== 'undefined') {
        localStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.HERO as any);
        localStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
        localStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      }
      // Generate a fresh session id
      const newSessionId = Date.now().toString(36);
      this.session.saveItemToSessionStorage(sessionStorageKeys.SESSION_ID, newSessionId);
      this.session.saveItemToSessionStorage(sessionStorageKeys.ADVENTURE_SLUG, slug);
      this.saveNewCampaignContext({ sessionId: newSessionId, adventureSlug: slug, createdAt: Date.now() });
    } catch {}
    // Load markdown from assets and set as synopsis, then navigate
    const path = encodeURI(`assets/adventures/${slug}/synopsis.md`);
    this.http.get(path, { responseType: 'text' }).subscribe({
      next: (text: string) => {
        // Preserve spoiler guard: we only preload text
        this.synopsis.setSynopsis((text || '').trim());
        this.loading.set(false);
        // Proceed to character selection step
        void this.router.navigate([RouteNames.selectCharacter], { queryParams: { adventure: slug } });
      },
      error: () => {
        // Even if loading fails, proceed with empty synopsis
        this.synopsis.setSynopsis('');
        this.loading.set(false);
        void this.router.navigate([RouteNames.selectCharacter], { queryParams: { adventure: slug } });
      }
    });
  }

  exportSaves(): void {
    this.savedGames.exportAll().subscribe(text => {
      const blob = new Blob([text || '[]'], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = 'saves.json';
      a.click();
      URL.revokeObjectURL(url);
    });
  }

  onImport(ev: Event): void {
    const input = ev.target as HTMLInputElement;
    const file = input?.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      let text = String(reader.result || '');
      // Normalize JSON: ensure array and coerce legacy fields
      try {
        const parsed = JSON.parse(text);
        if (!Array.isArray(parsed)) { throw new Error('File must contain an array of saves'); }
        // Coerce legacy adventureSummary: if string, try to parse to object
        for (const s of parsed) {
          if (s && typeof s.adventureSummary === 'string') {
            try { s.adventureSummary = JSON.parse(s.adventureSummary); } catch {}
          }
        }
        // Re-serialize to guarantee correct escaping
        text = JSON.stringify(parsed);
      } catch (e) {
        console.error('[Import] Invalid JSON file:', e);
        return;
      }
      this.savedGames.importAll(text).subscribe(() => this.savedGames.refresh());
    };
    reader.readAsText(file);
    input.value = '';
  }

  exportGame(g: SavedGame): void {
    if (!g?.id) return;
    this.savedGames.read(g.id).subscribe(save => this.downloadSaveAsJson(save));
  }

  private downloadSaveAsJson(save: any): void {
    try {
      const blob = new Blob([JSON.stringify([save], null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      const name = (save?.name || 'adventure') + '.json';
      a.download = name.replace(/\s+/g, '_');
      a.click();
      URL.revokeObjectURL(url);
    } catch {}
  }

  private saveNewCampaignContext(ctx: NewCampaignContext): void {
    try {
      console.log('[NewCampaignContext] start-journey storing context', ctx);
      this.session.saveItemToSessionStorage(sessionStorageKeys.NEW_CAMPAIGN_CONTEXT, JSON.stringify(ctx));
    } catch {}
  }
}
