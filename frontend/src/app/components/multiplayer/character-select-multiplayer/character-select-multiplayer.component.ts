import { Component, inject, OnInit, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, ActivatedRoute } from '@angular/router';
import { ButtonDirective } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MultiplayerService, MultiplayerCharacter, MultiplayerGameDetails } from '../../../services/multiplayer.service';
import { RouteNames } from '../../../shared/const/route-names';

@Component({
  selector: 'app-character-select-multiplayer',
  standalone: true,
  imports: [CommonModule, FormsModule, ButtonDirective, InputTextModule],
  templateUrl: './character-select-multiplayer.component.html',
  styleUrl: './character-select-multiplayer.component.scss'
})
export class CharacterSelectMultiplayerComponent implements OnInit {
  private router = inject(Router);
  private route = inject(ActivatedRoute);
  private multiplayerService = inject(MultiplayerService);

  // Route params
  gameId: WritableSignal<number | null> = signal(null);
  
  // State
  loading: WritableSignal<boolean> = signal(false);
  error: WritableSignal<string | null> = signal(null);
  password: WritableSignal<string> = signal('');
  selectedCharacterId: WritableSignal<number | null> = signal(null);

  // Game details
  gameDetails: WritableSignal<MultiplayerGameDetails | null> = signal(null);

  // Characters list from service
  characters = this.multiplayerService.myCharacters;

  ngOnInit(): void {
    // Get gameId from route
    const gameIdParam = this.route.snapshot.paramMap.get('gameId');
    if (gameIdParam) {
      const id = parseInt(gameIdParam, 10);
      if (!isNaN(id)) {
        this.gameId.set(id);
        this.loadGameDetails(id);
      } else {
        this.error.set('Invalid game ID');
      }
    } else {
      this.error.set('No game ID provided');
    }

    // Load characters
    this.refreshCharacters();
  }

  loadGameDetails(gameId: number): void {
    this.loading.set(true);
    this.multiplayerService.getGameDetails(gameId).subscribe({
      next: (details) => {
        this.gameDetails.set(details);
        this.loading.set(false);
      },
      error: (err) => {
        this.error.set('Game not found or not available');
        this.loading.set(false);
        console.error('[CharacterSelect] Error loading game:', err);
      }
    });
  }

  refreshCharacters(): void {
    this.multiplayerService.listMyCharacters().subscribe();
  }

  selectCharacter(character: MultiplayerCharacter): void {
    this.selectedCharacterId.set(character.id);
  }

  isSelected(character: MultiplayerCharacter): boolean {
    return this.selectedCharacterId() === character.id;
  }

  joinGame(): void {
    const gameId = this.gameId();
    const characterId = this.selectedCharacterId();
    
    if (!gameId) {
      this.error.set('No game selected');
      return;
    }
    
    if (!characterId) {
      this.error.set('Please select a character');
      return;
    }

    this.loading.set(true);
    this.error.set(null);

    const passwordValue = this.gameDetails()?.hasPassword ? this.password() : undefined;

    this.multiplayerService.joinGame(gameId, characterId, passwordValue).subscribe({
      next: (result) => {
        this.loading.set(false);
        console.log('[CharacterSelect] Joined game:', result);
        
        // Navigate to guest Session 0 for character preparation
        const participantId = result.participantId;
        if (participantId) {
          // Route: /join/:gameId/:participantId/session-zero
          void this.router.navigate(['/join', gameId, participantId, 'session-zero']);
        } else {
          // Fallback: go directly to game (shouldn't happen)
          console.warn('[CharacterSelect] No participantId returned, going directly to game');
          void this.router.navigate([RouteNames.campaign, gameId], { queryParams: { gameId } });
        }
      },
      error: (err) => {
        const message = err?.error?.error || 'Failed to join game';
        this.error.set(message);
        this.loading.set(false);
        console.error('[CharacterSelect] Error joining game:', err);
      }
    });
  }

  createNewCharacter(): void {
    // TODO: Navigate to character creation flow with game context
    alert('Character creation coming soon!');
  }

  goBack(): void {
    void this.router.navigate([RouteNames.joinGame]);
  }

  // Template helpers
  getCharacterSummary(character: MultiplayerCharacter): string {
    const parts: string[] = [];
    if (character.race) parts.push(character.race);
    if (character.class) parts.push(character.class);
    if (character.level) parts.push(`Level ${character.level}`);
    return parts.join(' • ') || 'New Character';
  }

  getPlayerCountDisplay(): string {
    const details = this.gameDetails();
    if (!details) return '';
    return `${details.playerCount}/${details.maxPlayers} players`;
  }
}
