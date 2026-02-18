import { Injectable, inject, signal, computed, OnDestroy } from '@angular/core';
import { Subscription } from 'rxjs';
import { 
  ChatWebSocketService, 
  MultiplayerPlayer, 
  QueuedMessage,
  PlayerReadyEvent,
  GameStateSyncEvent,
  TurnCompleteEvent
} from './chat-websocket.service';

/**
 * Service for tracking multiplayer game state reactively.
 * Subscribes to WebSocket events and maintains current state.
 */
@Injectable({
  providedIn: 'root'
})
export class MultiplayerStateService implements OnDestroy {
  private wsService = inject(ChatWebSocketService);
  private subscriptions: Subscription[] = [];

  // Core state signals
  private _gameId = signal<number | null>(null);
  private _isMultiplayer = signal(false);
  private _isHost = signal(false);
  private _myUserId = signal<number | null>(null);
  private _players = signal<MultiplayerPlayer[]>([]);
  private _queuedMessages = signal<QueuedMessage[]>([]);
  private _hostConnected = signal(true);
  private _turnProcessing = signal(false);
  private _lastTurnResponse = signal<string | null>(null);
  private _editorChainsProcessing = signal(false); // True when editor chains are running after turn

  // Public readonly signals
  readonly gameId = this._gameId.asReadonly();
  readonly isMultiplayer = this._isMultiplayer.asReadonly();
  readonly isHost = this._isHost.asReadonly();
  readonly myUserId = this._myUserId.asReadonly();
  readonly players = this._players.asReadonly();
  readonly queuedMessages = this._queuedMessages.asReadonly();
  readonly hostConnected = this._hostConnected.asReadonly();
  readonly turnProcessing = this._turnProcessing.asReadonly();
  readonly lastTurnResponse = this._lastTurnResponse.asReadonly();
  readonly editorChainsProcessing = this._editorChainsProcessing.asReadonly();

  // Computed signals
  readonly allReady = computed(() => {
    const players = this._players();
    if (players.length === 0) return false;
    const connected = players.filter(p => p.status === 'CONNECTED');
    return connected.length > 0 && connected.every(p => p.isReady);
  });

  readonly myReadyStatus = computed(() => {
    const userId = this._myUserId();
    if (!userId) return false;
    const me = this._players().find(p => p.userId === userId);
    return me?.isReady ?? false;
  });

  readonly waitingForPlayers = computed(() => {
    const players = this._players();
    return players
      .filter(p => p.status === 'CONNECTED' && !p.isReady)
      .map(p => p.playerName);
  });

  readonly connectedPlayers = computed(() => {
    return this._players().filter(p => p.status === 'CONNECTED');
  });

  readonly myQueuedMessages = computed(() => {
    const userId = this._myUserId();
    if (!userId) return [];
    return this._queuedMessages().filter(m => m.userId === userId);
  });

  readonly playerCount = computed(() => {
    return this._players().filter(p => p.status !== 'LEFT').length;
  });

  /**
   * Whether players can set their ready status.
   * Disabled during turn processing or while editor chains are running.
   */
  readonly canSetReady = computed(() => {
    return !this._turnProcessing() && !this._editorChainsProcessing();
  });

  constructor() {
    this.setupSubscriptions();
  }

  ngOnDestroy(): void {
    this.subscriptions.forEach(s => s.unsubscribe());
    this.subscriptions = [];
  }

  /**
   * Initialize multiplayer state for a game.
   * Call this when entering a multiplayer game.
   */
  initializeGame(gameId: number, userId: number, isHost: boolean): void {
    console.log('[MultiplayerState] Initializing game', gameId, 'userId', userId, 'isHost', isHost);
    this._gameId.set(gameId);
    this._isMultiplayer.set(true);
    this._myUserId.set(userId);
    this._isHost.set(isHost);
    this._players.set([]);
    this._queuedMessages.set([]);
    this._hostConnected.set(true);
    this._turnProcessing.set(false);
    this._lastTurnResponse.set(null);
  }

  /**
   * Clear multiplayer state.
   * Call this when leaving a multiplayer game.
   */
  clearGame(): void {
    console.log('[MultiplayerState] Clearing game state');
    this._gameId.set(null);
    this._isMultiplayer.set(false);
    this._isHost.set(false);
    this._myUserId.set(null);
    this._players.set([]);
    this._queuedMessages.set([]);
    this._hostConnected.set(true);
    this._turnProcessing.set(false);
    this._lastTurnResponse.set(null);
    this._editorChainsProcessing.set(false);
  }

  /**
   * Set my user ID (for identifying own messages/status).
   */
  setMyUserId(userId: number): void {
    this._myUserId.set(userId);
  }

  /**
   * Check if a message belongs to the current user.
   */
  isMyMessage(message: QueuedMessage): boolean {
    return message.userId === this._myUserId();
  }

  // ==================== PRIVATE SETUP ====================

  private setupSubscriptions(): void {
    // Game state sync (on connect)
    this.subscriptions.push(
      this.wsService.gameStateSync$.subscribe(event => this.handleGameStateSync(event))
    );

    // Player ready status changes
    this.subscriptions.push(
      this.wsService.playerReady$.subscribe(event => this.handlePlayerReady(event))
    );

    // Message queue events
    this.subscriptions.push(
      this.wsService.messageQueued$.subscribe(msg => this.handleMessageQueued(msg))
    );
    this.subscriptions.push(
      this.wsService.messageEdited$.subscribe(msg => this.handleMessageEdited(msg))
    );
    this.subscriptions.push(
      this.wsService.messageDeleted$.subscribe(event => this.handleMessageDeleted(event.messageId))
    );

    // Turn processing events
    this.subscriptions.push(
      this.wsService.turnProcessing$.subscribe(() => this.handleTurnProcessing())
    );
    this.subscriptions.push(
      this.wsService.turnComplete$.subscribe(event => this.handleTurnComplete(event))
    );

    // Player join/leave events
    this.subscriptions.push(
      this.wsService.playerJoined$.subscribe(event => this.handlePlayerJoined(event))
    );
    this.subscriptions.push(
      this.wsService.playerLeft$.subscribe(event => this.handlePlayerLeft(event))
    );

    // Editor chains complete
    this.subscriptions.push(
      this.wsService.allEditorChainsComplete$.subscribe(event => this.handleAllEditorChainsComplete(event))
    );

    // Disconnect/reconnect events
    this.subscriptions.push(
      this.wsService.hostDisconnected$.subscribe(event => this.handleHostDisconnected(event))
    );
    this.subscriptions.push(
      this.wsService.hostReconnected$.subscribe(event => this.handleHostReconnected(event))
    );
    this.subscriptions.push(
      this.wsService.playerDisconnected$.subscribe(event => this.handlePlayerDisconnected(event))
    );
    this.subscriptions.push(
      this.wsService.playerReconnected$.subscribe(event => this.handlePlayerReconnected(event))
    );
  }

  private handleGameStateSync(event: GameStateSyncEvent): void {
    console.log('[MultiplayerState] Game state sync:', event);
    this._gameId.set(event.gameId);
    this._isMultiplayer.set(true);
    this._players.set(event.players);
    this._queuedMessages.set(event.queuedMessages);
    this._hostConnected.set(event.hostConnected);
    
    // Determine if we are host
    const userId = this._myUserId();
    if (userId) {
      const me = event.players.find(p => p.userId === userId);
      if (me) {
        this._isHost.set(me.isHost);
      }
    }
  }

  private handlePlayerReady(event: PlayerReadyEvent): void {
    console.log('[MultiplayerState] Player ready:', event);
    this._players.update(players => 
      players.map(p => 
        p.odPlayerId === event.odPlayerId 
          ? { ...p, isReady: event.isReady }
          : p
      )
    );
  }

  private handleMessageQueued(message: QueuedMessage): void {
    console.log('[MultiplayerState] Message queued:', message);
    this._queuedMessages.update(messages => [...messages, message]);
  }

  private handleMessageEdited(message: QueuedMessage): void {
    console.log('[MultiplayerState] Message edited:', message);
    this._queuedMessages.update(messages =>
      messages.map(m => m.id === message.id ? message : m)
    );
  }

  private handleMessageDeleted(messageId: string): void {
    console.log('[MultiplayerState] Message deleted:', messageId);
    this._queuedMessages.update(messages =>
      messages.filter(m => m.id !== messageId)
    );
  }

  private handleTurnProcessing(): void {
    console.log('[MultiplayerState] Turn processing started');
    this._turnProcessing.set(true);
  }

  private handleTurnComplete(event: TurnCompleteEvent): void {
    console.log('[MultiplayerState] Turn complete:', event);
    this._turnProcessing.set(false);
    this._lastTurnResponse.set(event.response.message);
    this._editorChainsProcessing.set(true); // Editor chains may now be processing
    
    // Clear queued messages and reset ready statuses
    this._queuedMessages.set([]);
    this._players.update(players =>
      players.map(p => ({ ...p, isReady: false }))
    );
  }

  private handleAllEditorChainsComplete(event: { gameId: number }): void {
    console.log('[MultiplayerState] All editor chains complete:', event);
    this._editorChainsProcessing.set(false);
  }

  private handlePlayerJoined(event: { odPlayerId: number; playerName: string; characterName?: string }): void {
    console.log('[MultiplayerState] Player joined:', event);
    // Add new player (they'll be synced with full state later, this is just for immediate UI update)
    const newPlayer: MultiplayerPlayer = {
      odPlayerId: event.odPlayerId,
      userId: 0, // Will be updated on next sync
      playerName: event.playerName,
      characterName: event.characterName,
      isHost: false,
      isReady: false,
      status: 'CONNECTED'
    };
    this._players.update(players => {
      // Don't add if already exists
      if (players.some(p => p.odPlayerId === event.odPlayerId)) {
        return players;
      }
      return [...players, newPlayer];
    });
  }

  private handlePlayerLeft(event: { odPlayerId: number; playerName: string }): void {
    console.log('[MultiplayerState] Player left:', event);
    this._players.update(players =>
      players.map(p => 
        p.odPlayerId === event.odPlayerId 
          ? { ...p, status: 'LEFT' as const }
          : p
      )
    );
  }

  private handleHostDisconnected(event: { gameId: number; odPlayerId: number; playerName: string }): void {
    console.log('[MultiplayerState] Host disconnected:', event);
    this._hostConnected.set(false);
    this._players.update(players =>
      players.map(p => 
        p.odPlayerId === event.odPlayerId 
          ? { ...p, status: 'DISCONNECTED' as const, isReady: false }
          : p
      )
    );
  }

  private handleHostReconnected(event: { gameId: number; odPlayerId: number; playerName: string }): void {
    console.log('[MultiplayerState] Host reconnected:', event);
    this._hostConnected.set(true);
    this._players.update(players =>
      players.map(p => 
        p.odPlayerId === event.odPlayerId 
          ? { ...p, status: 'CONNECTED' as const }
          : p
      )
    );
  }

  private handlePlayerDisconnected(event: { gameId: number; odPlayerId: number; playerName: string }): void {
    console.log('[MultiplayerState] Player disconnected:', event);
    this._players.update(players =>
      players.map(p => 
        p.odPlayerId === event.odPlayerId 
          ? { ...p, status: 'DISCONNECTED' as const, isReady: false }
          : p
      )
    );
  }

  private handlePlayerReconnected(event: { gameId: number; odPlayerId: number; playerName: string }): void {
    console.log('[MultiplayerState] Player reconnected:', event);
    this._players.update(players =>
      players.map(p => 
        p.odPlayerId === event.odPlayerId 
          ? { ...p, status: 'CONNECTED' as const }
          : p
      )
    );
  }
}
