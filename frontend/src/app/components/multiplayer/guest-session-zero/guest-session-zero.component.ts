import { Component, OnInit, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Router, ActivatedRoute } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../../environment/environment';
import { ButtonModule } from 'primeng/button';
import { ProgressSpinnerModule } from 'primeng/progressspinner';

/**
 * Guest Session 0 component for multiplayer.
 * This is a placeholder/foundation for the full guest Session 0 flow.
 * 
 * Route: /join/:gameId/:participantId/session-zero
 * 
 * The full implementation would:
 * 1. Fetch host context (synopsis, preferences, summary)
 * 2. Display the player's character
 * 3. Run Session 0 chat with multiplayer prompt
 * 4. Allow character adjustments
 * 5. "Join Game" button to enter the active game
 */
@Component({
  selector: 'app-guest-session-zero',
  standalone: true,
  imports: [CommonModule, ButtonModule, ProgressSpinnerModule],
  templateUrl: './guest-session-zero.component.html',
  styleUrls: ['./guest-session-zero.component.scss']
})
export class GuestSessionZeroComponent implements OnInit {
  private router = inject(Router);
  private route = inject(ActivatedRoute);
  private http = inject(HttpClient);

  gameId = signal<number | null>(null);
  participantId = signal<number | null>(null);
  
  // Host context
  hostContext = signal<{
    gameName: string;
    hostName: string;
    synopsis: string;
    preferences: string;
    adventureSummary: string;
    adventureSlug: string;
  } | null>(null);
  
  isLoading = signal(true);
  error = signal<string | null>(null);

  ngOnInit(): void {
    // Extract route parameters
    const params = this.route.snapshot.params;
    const gameId = params['gameId'] ? parseInt(params['gameId'], 10) : null;
    const participantId = params['participantId'] ? parseInt(params['participantId'], 10) : null;

    if (!gameId || !participantId) {
      this.error.set('Invalid route parameters');
      this.isLoading.set(false);
      return;
    }

    this.gameId.set(gameId);
    this.participantId.set(participantId);

    // Fetch host context
    this.fetchHostContext(gameId);
  }

  private fetchHostContext(gameId: number): void {
    const url = `${environment.apiUrl}/multiplayer/game/${gameId}/context`;
    
    this.http.get<any>(url).subscribe({
      next: (context) => {
        this.hostContext.set({
          gameName: context.gameName || 'Unknown Game',
          hostName: context.hostName || 'Unknown Host',
          synopsis: context.synopsis || '',
          preferences: context.preferences || '',
          adventureSummary: context.adventureSummary || '',
          adventureSlug: context.adventureSlug || ''
        });
        this.isLoading.set(false);
      },
      error: (err) => {
        console.error('[GuestSession0] Failed to fetch host context:', err);
        this.error.set('Failed to load game context. Please try again.');
        this.isLoading.set(false);
      }
    });
  }

  /**
   * Join the game (skip full Session 0 chat for now - placeholder).
   * In the full implementation, this would only be available after
   * the Session 0 chat is completed.
   */
  joinGame(): void {
    const gameId = this.gameId();
    if (!gameId) {
      this.error.set('No game ID');
      return;
    }

    // Navigate to the game
    this.router.navigate(['/campaign', gameId], {
      queryParams: { gameId: gameId }
    });
  }

  /**
   * Go back to character selection.
   */
  goBack(): void {
    const gameId = this.gameId();
    if (gameId) {
      this.router.navigate(['/join', gameId]);
    } else {
      this.router.navigate(['/join-game']);
    }
  }
}
