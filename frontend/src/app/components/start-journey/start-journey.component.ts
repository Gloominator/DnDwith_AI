import { Component, inject, Signal, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ButtonDirective } from 'primeng/button';
import { Router } from '@angular/router';
import { RouteNames } from '../../shared/const/route-names';
import { SavedGamesService, SavedGame } from '../../services/saved-games.service';
import { AdventureSynopsisService } from '../../services/adventure-synopsis.service';
import { HttpClient } from '@angular/common/http';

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

  // UI state: 'saves' (Saved games) | 'new' (Choose premade)
  private readonly viewState: WritableSignal<'saves' | 'new'> = signal<'saves' | 'new'>('saves');
  loading: WritableSignal<boolean> = signal(false);

  // Saved games stream
  savedGamesList: Signal<SavedGame[]> = this.savedGames.list$();

  // Premade list (single for now)
  premades: { slug: string; title?: string; blurb: string }[] = [
    { slug: 'Wizard of Oz', title: undefined, blurb: 'Follow the Yellow Brick Road into a wondrous land and uncover its mysteries.' }
  ];

  // View helpers
  showingSaves(): boolean { return this.viewState() === 'saves'; }
  showingNew(): boolean { return this.viewState() === 'new'; }
  goToNew(): void { this.viewState.set('new'); }
  goBack(): void { this.viewState.set('saves'); }

  continueGame(game: SavedGame): void {
    try { this.savedGames.touch(game.id); } catch {}
    void this.router.navigate([RouteNames.campaign]);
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
}
