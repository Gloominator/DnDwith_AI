import { Component, inject, computed } from '@angular/core';
import { CommonModule } from '@angular/common';
import { MultiplayerStateService } from '../../../services/multiplayer-state.service';
import { ChatWebSocketService } from '../../../services/chat-websocket.service';

/**
 * Ready button component for multiplayer turn coordination.
 * 
 * States:
 * 1. Not ready: "Ready" button (clickable)
 * 2. Ready: "Ready ✓" button (green, clickable to unready)
 * 3. All ready + host: "Start Turn" button (triggers processing)
 * 4. All ready + guest: "Waiting for host..." (disabled)
 * 5. Turn processing: "Processing..." spinner (disabled)
 */
@Component({
  selector: 'app-ready-button',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './ready-button.component.html',
  styleUrls: ['./ready-button.component.scss']
})
export class ReadyButtonComponent {
  private stateService = inject(MultiplayerStateService);
  private wsService = inject(ChatWebSocketService);

  // State signals
  readonly isHost = this.stateService.isHost;
  readonly myReadyStatus = this.stateService.myReadyStatus;
  readonly allReady = this.stateService.allReady;
  readonly turnProcessing = this.stateService.turnProcessing;
  readonly editorChainsProcessing = this.stateService.editorChainsProcessing;
  readonly canSetReady = this.stateService.canSetReady;
  readonly waitingForPlayers = this.stateService.waitingForPlayers;
  readonly connectedPlayers = this.stateService.connectedPlayers;
  readonly hostConnected = this.stateService.hostConnected;

  // Computed button state
  readonly buttonState = computed(() => {
    // If host is disconnected and we're not the host, show waiting
    if (!this.hostConnected() && !this.isHost()) {
      return 'host-disconnected';
    }
    if (this.turnProcessing()) {
      return 'processing';
    }
    if (this.editorChainsProcessing()) {
      return 'editor-processing';
    }
    if (this.allReady()) {
      return this.isHost() ? 'start-turn' : 'waiting-for-host';
    }
    return this.myReadyStatus() ? 'ready' : 'not-ready';
  });

  // Computed button text
  readonly buttonText = computed(() => {
    switch (this.buttonState()) {
      case 'host-disconnected':
        return 'Host offline';
      case 'processing':
        return 'Processing...';
      case 'editor-processing':
        return 'Updating characters...';
      case 'start-turn':
        return 'Start Turn';
      case 'waiting-for-host':
        return 'Waiting for host...';
      case 'ready':
        return 'Ready ✓';
      case 'not-ready':
      default:
        return 'Ready';
    }
  });

  // Computed waiting message
  readonly waitingMessage = computed(() => {
    const waiting = this.waitingForPlayers();
    if (waiting.length === 0) return null;
    if (waiting.length === 1) return `Waiting for ${waiting[0]}`;
    if (waiting.length === 2) return `Waiting for ${waiting[0]} and ${waiting[1]}`;
    return `Waiting for ${waiting.slice(0, -1).join(', ')}, and ${waiting[waiting.length - 1]}`;
  });

  // Check if button should be disabled
  readonly isDisabled = computed(() => {
    const state = this.buttonState();
    return state === 'processing' || state === 'editor-processing' || state === 'waiting-for-host' || state === 'host-disconnected';
  });

  /**
   * Handle button click.
   */
  onClick(): void {
    const state = this.buttonState();
    
    switch (state) {
      case 'not-ready':
        // Set ready
        this.wsService.setReady(true);
        break;
      case 'ready':
        // Un-ready
        this.wsService.setReady(false);
        break;
      case 'start-turn':
        // Host triggers turn (already ready, just need to confirm)
        // The turn will be triggered by the server when all are ready and host confirms
        // If already all ready, this click re-affirms host readiness
        if (!this.myReadyStatus()) {
          this.wsService.setReady(true);
        }
        break;
      default:
        // Do nothing for disabled states
        break;
    }
  }

  /**
   * Get CSS class for button state.
   */
  getButtonClass(): string {
    const state = this.buttonState();
    return `ready-button--${state}`;
  }
}
