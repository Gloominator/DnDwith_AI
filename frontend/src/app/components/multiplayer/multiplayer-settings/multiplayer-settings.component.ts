import { Component, inject, Input, OnInit, signal, WritableSignal, Output, EventEmitter } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ButtonDirective } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { InputSwitchModule } from 'primeng/inputswitch';
import { MultiplayerService, MultiplayerPlayer } from '../../../services/multiplayer.service';

/**
 * Component for managing multiplayer settings on the host side.
 * Allows opening/closing the game for multiplayer, setting a name and password,
 * and viewing/kicking connected players.
 */
@Component({
  selector: 'app-multiplayer-settings',
  standalone: true,
  imports: [CommonModule, FormsModule, ButtonDirective, InputTextModule, InputSwitchModule],
  templateUrl: './multiplayer-settings.component.html',
  styleUrl: './multiplayer-settings.component.scss'
})
export class MultiplayerSettingsComponent implements OnInit {
  private multiplayerService = inject(MultiplayerService);

  @Input() campaignId!: number;
  @Input() campaignName: string = '';
  @Input() isMultiplayer: boolean = false;
  
  @Output() multiplayerStatusChanged = new EventEmitter<boolean>();

  // State
  loading: WritableSignal<boolean> = signal(false);
  error: WritableSignal<string | null> = signal(null);
  success: WritableSignal<string | null> = signal(null);

  // Form state
  multiplayerEnabled: WritableSignal<boolean> = signal(false);
  multiplayerName: WritableSignal<string> = signal('');
  password: WritableSignal<string> = signal('');

  // Players list
  players: WritableSignal<MultiplayerPlayer[]> = signal([]);

  ngOnInit(): void {
    this.multiplayerEnabled.set(this.isMultiplayer);
    this.multiplayerName.set(this.campaignName || '');
    
    if (this.isMultiplayer) {
      this.loadPlayers();
    }
  }

  loadPlayers(): void {
    if (!this.campaignId) return;
    
    this.multiplayerService.getGameState(this.campaignId).subscribe({
      next: (state) => {
        this.players.set(state.players);
      },
      error: (err) => {
        console.error('[MultiplayerSettings] Error loading players:', err);
      }
    });
  }

  toggleMultiplayer(): void {
    if (this.multiplayerEnabled()) {
      this.openForMultiplayer();
    } else {
      this.closeMultiplayer();
    }
  }

  openForMultiplayer(): void {
    if (!this.campaignId) {
      this.error.set('No campaign selected');
      return;
    }

    if (!this.multiplayerName().trim()) {
      this.error.set('Please enter a game name');
      this.multiplayerEnabled.set(false);
      return;
    }

    this.loading.set(true);
    this.error.set(null);
    this.success.set(null);

    const passwordValue = this.password().trim() || undefined;

    this.multiplayerService.openForMultiplayer(
      this.campaignId,
      this.multiplayerName().trim(),
      passwordValue
    ).subscribe({
      next: (result) => {
        this.loading.set(false);
        this.success.set(`Game opened! Share code: ${result.gameCode}`);
        this.multiplayerStatusChanged.emit(true);
        console.log('[MultiplayerSettings] Opened for multiplayer:', result);
      },
      error: (err) => {
        const message = err?.error?.error || 'Failed to open for multiplayer';
        this.error.set(message);
        this.loading.set(false);
        this.multiplayerEnabled.set(false);
        console.error('[MultiplayerSettings] Error opening:', err);
      }
    });
  }

  closeMultiplayer(): void {
    if (!this.campaignId) return;

    const confirmed = confirm('Close multiplayer? All guests will be removed from the game.');
    if (!confirmed) {
      this.multiplayerEnabled.set(true);
      return;
    }

    this.loading.set(true);
    this.error.set(null);
    this.success.set(null);

    this.multiplayerService.closeMultiplayer(this.campaignId).subscribe({
      next: () => {
        this.loading.set(false);
        this.success.set('Multiplayer closed');
        this.players.set([]);
        this.multiplayerStatusChanged.emit(false);
        console.log('[MultiplayerSettings] Closed multiplayer');
      },
      error: (err) => {
        const message = err?.error?.error || 'Failed to close multiplayer';
        this.error.set(message);
        this.loading.set(false);
        this.multiplayerEnabled.set(true);
        console.error('[MultiplayerSettings] Error closing:', err);
      }
    });
  }

  kickPlayer(player: MultiplayerPlayer): void {
    if (!this.campaignId) return;
    if (player.isHost) return;

    const confirmed = confirm(`Kick ${player.playerName}?`);
    if (!confirmed) return;

    this.loading.set(true);
    this.error.set(null);

    this.multiplayerService.kickPlayer(this.campaignId, player.userId).subscribe({
      next: () => {
        this.loading.set(false);
        this.success.set(`Kicked ${player.playerName}`);
        this.loadPlayers();
      },
      error: (err) => {
        const message = err?.error?.error || 'Failed to kick player';
        this.error.set(message);
        this.loading.set(false);
        console.error('[MultiplayerSettings] Error kicking player:', err);
      }
    });
  }

  refreshPlayers(): void {
    this.loadPlayers();
  }

  // Helpers
  getStatusClass(player: MultiplayerPlayer): string {
    switch (player.status) {
      case 'CONNECTED': return 'status-connected';
      case 'DISCONNECTED': return 'status-disconnected';
      case 'LEFT': return 'status-left';
      default: return '';
    }
  }

  getGameCode(): string {
    return this.campaignId?.toString() || '';
  }

  copyGameCode(): void {
    const code = this.getGameCode();
    if (!code) return;
    
    navigator.clipboard.writeText(code).then(() => {
      this.success.set('Game code copied!');
      setTimeout(() => {
        if (this.success() === 'Game code copied!') {
          this.success.set(null);
        }
      }, 2000);
    }).catch(() => {
      this.error.set('Failed to copy');
    });
  }
}
