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

  ngOnInit(): void {
    // Ensure a session id exists on the start screen to avoid backend calls with sessionId=null
    try {
      let sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
      if (!sessionId) {
        sessionId = Date.now().toString(36);
        this.session.saveItemToSessionStorage(sessionStorageKeys.SESSION_ID, sessionId);
      }
    } catch {}
  }
  goToNew(): void { this.viewState.set('new'); }
  goBack(): void { this.viewState.set('saves'); }

  continueGame(game: SavedGame): void {
    try { this.savedGames.touch(game.id); } catch {}
    try { this.session.saveItemToSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID, game.id); } catch {}
    void this.router.navigate([RouteNames.campaign]);
  }

  deleteGame(game: SavedGame): void {
    const sure = confirm(`Delete save "${game.name}"? This cannot be undone.`);
    if (!sure) return;
    this.savedGames.delete(game.id).subscribe({
      next: () => this.savedGames.refresh(),
      error: () => this.savedGames.refresh()
    });
  }

  startPremade(slug: string): void {
    if (this.loading()) return;
    this.loading.set(true);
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
}
