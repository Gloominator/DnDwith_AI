import { Component, inject, Signal, signal, WritableSignal } from '@angular/core';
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
export class StartJourneyComponent {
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
      const text = String(reader.result || '');
      this.savedGames.importAll(text).subscribe(() => this.savedGames.refresh());
    };
    reader.readAsText(file);
    input.value = '';
  }
}
