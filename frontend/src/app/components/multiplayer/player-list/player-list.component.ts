import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { MultiplayerStateService } from '../../../services/multiplayer-state.service';

/**
 * Component to display all players in a multiplayer game with their ready status.
 */
@Component({
  selector: 'app-player-list',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './player-list.component.html',
  styleUrls: ['./player-list.component.scss']
})
export class PlayerListComponent {
  private stateService = inject(MultiplayerStateService);

  // Expose signals for template
  readonly players = this.stateService.players;
  readonly connectedPlayers = this.stateService.connectedPlayers;
  readonly myUserId = this.stateService.myUserId;

  /**
   * Get CSS class for player status indicator.
   */
  getStatusClass(status: string): string {
    switch (status) {
      case 'CONNECTED': return 'status-connected';
      case 'DISCONNECTED': return 'status-disconnected';
      case 'LEFT': return 'status-left';
      default: return '';
    }
  }

  /**
   * Track by function for ngFor.
   */
  trackByPlayerId(index: number, player: any): number {
    return player.odPlayerId;
  }
}
