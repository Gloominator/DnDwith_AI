import { Component, inject, OnInit, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ButtonDirective } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MultiplayerService, MultiplayerGame } from '../../../services/multiplayer.service';
import { RouteNames } from '../../../shared/const/route-names';

@Component({
  selector: 'app-join-game',
  standalone: true,
  imports: [CommonModule, FormsModule, ButtonDirective, InputTextModule],
  templateUrl: './join-game.component.html',
  styleUrl: './join-game.component.scss'
})
export class JoinGameComponent implements OnInit {
  private router = inject(Router);
  private multiplayerService = inject(MultiplayerService);

  // State
  searchTerm: WritableSignal<string> = signal('');
  gameIdInput: WritableSignal<string> = signal('');
  loading: WritableSignal<boolean> = signal(false);
  error: WritableSignal<string | null> = signal(null);

  // Games list from service
  games = this.multiplayerService.joinableGames;

  ngOnInit(): void {
    this.refreshGames();
  }

  refreshGames(): void {
    this.loading.set(true);
    this.error.set(null);
    
    this.multiplayerService.listJoinableGames(this.searchTerm() || undefined).subscribe({
      next: () => this.loading.set(false),
      error: (err) => {
        this.error.set('Failed to load games');
        this.loading.set(false);
        console.error('[JoinGame] Error loading games:', err);
      }
    });
  }

  onSearch(): void {
    this.refreshGames();
  }

  joinByGameId(): void {
    const gameId = this.gameIdInput().trim();
    if (!gameId) {
      this.error.set('Please enter a game ID');
      return;
    }

    const numericId = parseInt(gameId, 10);
    if (isNaN(numericId)) {
      this.error.set('Invalid game ID');
      return;
    }

    this.navigateToJoin(numericId);
  }

  selectGame(game: MultiplayerGame): void {
    this.navigateToJoin(game.gameId);
  }

  private navigateToJoin(gameId: number): void {
    void this.router.navigate([RouteNames.joinGameWithId, gameId]);
  }

  goBack(): void {
    void this.router.navigate([RouteNames.startJourney]);
  }

  goToMyCharacters(): void {
    void this.router.navigate([RouteNames.myCharacters]);
  }

  // Template helpers
  getPlayerCountDisplay(game: MultiplayerGame): string {
    return `${game.playerCount}/${game.maxPlayers}`;
  }

  isGameFull(game: MultiplayerGame): boolean {
    return game.playerCount >= game.maxPlayers;
  }
}
