import { Component, inject, OnInit, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Router } from '@angular/router';
import { ButtonDirective } from 'primeng/button';
import { MultiplayerService, MultiplayerCharacter } from '../../../services/multiplayer.service';
import { RouteNames } from '../../../shared/const/route-names';

@Component({
  selector: 'app-my-characters',
  standalone: true,
  imports: [CommonModule, ButtonDirective],
  templateUrl: './my-characters.component.html',
  styleUrl: './my-characters.component.scss'
})
export class MyCharactersComponent implements OnInit {
  private router = inject(Router);
  private multiplayerService = inject(MultiplayerService);

  // State
  loading: WritableSignal<boolean> = signal(false);
  error: WritableSignal<string | null> = signal(null);

  // Characters list from service
  characters = this.multiplayerService.myCharacters;

  ngOnInit(): void {
    this.refreshCharacters();
  }

  refreshCharacters(): void {
    this.loading.set(true);
    this.error.set(null);
    
    this.multiplayerService.listMyCharacters().subscribe({
      next: () => this.loading.set(false),
      error: (err) => {
        this.error.set('Failed to load characters');
        this.loading.set(false);
        console.error('[MyCharacters] Error loading characters:', err);
      }
    });
  }

  deleteCharacter(character: MultiplayerCharacter): void {
    const confirmed = confirm(`Delete "${character.name}"? This cannot be undone.`);
    if (!confirmed) return;

    this.loading.set(true);
    this.multiplayerService.deleteCharacter(character.id).subscribe({
      next: () => {
        this.loading.set(false);
        console.log('[MyCharacters] Character deleted:', character.id);
      },
      error: (err) => {
        this.error.set('Failed to delete character');
        this.loading.set(false);
        console.error('[MyCharacters] Error deleting character:', err);
      }
    });
  }

  viewCharacter(character: MultiplayerCharacter): void {
    // TODO: Implement character detail view
    console.log('[MyCharacters] View character:', character);
  }

  createNewCharacter(): void {
    // TODO: Navigate to character creation flow
    // For now, just show a message
    alert('Character creation coming soon! For now, copy a character from an existing campaign.');
  }

  goBack(): void {
    void this.router.navigate([RouteNames.startJourney]);
  }

  goToJoinGame(): void {
    void this.router.navigate([RouteNames.joinGame]);
  }

  // Template helpers
  formatLastPlayed(date?: string): string {
    if (!date) return 'Never played';
    try {
      const d = new Date(date);
      return `Last played: ${d.toLocaleDateString()}`;
    } catch {
      return 'Never played';
    }
  }

  getCharacterSummary(character: MultiplayerCharacter): string {
    const parts: string[] = [];
    if (character.race) parts.push(character.race);
    if (character.class) parts.push(character.class);
    if (character.level) parts.push(`Level ${character.level}`);
    return parts.join(' • ') || 'New Character';
  }
}
