import { Injectable, inject, OnDestroy } from '@angular/core';
import { Subject, BehaviorSubject, timer, Subscription } from 'rxjs';
import { environment } from '../../environment/environment';
import { AuthService } from './auth.service';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { AssistantPayload } from '../api/chat.service';

export interface WebSocketMessage {
  type: string;
  jobId?: string;
  sessionId?: string;
  gameId?: string | number;
  stage?: string;
  error?: string;
  message?: string;
  canRetry?: boolean;
  data?: AssistantPayload;
  // Multiplayer fields
  odPlayerId?: number;
  userId?: number;
  playerName?: string;
  characterName?: string;
  isReady?: boolean;
  ready?: boolean;
  messageId?: string;
  text?: string;
  players?: MultiplayerPlayer[];
  queuedMessages?: QueuedMessage[];
  hostConnected?: boolean;
  response?: { message: string };
  processedMessages?: QueuedMessage[];
}

export interface StageFailedEvent {
  jobId: string;
  stage: 'editor' | 'creator';
  error: string;
  canRetry: boolean;
}

// Multiplayer types
export interface MultiplayerPlayer {
  odPlayerId: number;
  userId: number;
  playerName: string;
  characterName?: string;
  isHost: boolean;
  isReady: boolean;
  status: 'CONNECTED' | 'DISCONNECTED' | 'LEFT';
}

export interface QueuedMessage {
  id: string;
  odPlayerId: number;
  userId: number;
  playerName: string;
  characterName?: string;
  text: string;
  diceRoll?: DiceRoll;
  timestamp: string;
}

export interface DiceRoll {
  type: string;
  result: number;
  description?: string;
}

export interface PlayerReadyEvent {
  odPlayerId: number;
  playerName: string;
  isReady: boolean;
}

export interface GameStateSyncEvent {
  gameId: number;
  players: MultiplayerPlayer[];
  queuedMessages: QueuedMessage[];
  hostConnected: boolean;
}

export interface TurnCompleteEvent {
  gameId: number;
  response: { message: string };
  processedMessages: QueuedMessage[];
}

/**
 * WebSocket service for real-time chat job updates and multiplayer events.
 * Handles connection, reconnection, and message routing.
 */
@Injectable({
  providedIn: 'root'
})
export class ChatWebSocketService implements OnDestroy {
  private authService = inject(AuthService);
  private sessionService = inject(SessionStorageService);

  private socket: WebSocket | null = null;
  private reconnectAttempts = 0;
  private readonly maxReconnectAttempts = 5;
  private readonly baseReconnectDelay = 1000; // 1 second, will increase exponentially
  private reconnectSub: Subscription | null = null;
  private pingInterval: Subscription | null = null;

  // Connection state
  private _connected = new BehaviorSubject<boolean>(false);
  public connected$ = this._connected.asObservable();

  // Reconnection state for UI feedback
  private _reconnecting = new BehaviorSubject<boolean>(false);
  public reconnecting$ = this._reconnecting.asObservable();

  private _reconnectAttempt = new BehaviorSubject<{ attempt: number; maxAttempts: number } | null>(null);
  public reconnectAttempt$ = this._reconnectAttempt.asObservable();

  // Single-player message subjects
  private _editorResult = new Subject<{ jobId: string; data: AssistantPayload }>();
  public editorResult$ = this._editorResult.asObservable();

  private _creatorResult = new Subject<{ jobId: string; data: AssistantPayload }>();
  public creatorResult$ = this._creatorResult.asObservable();

  private _stageFailed = new Subject<StageFailedEvent>();
  public stageFailed$ = this._stageFailed.asObservable();

  private _jobCancelled = new Subject<string>(); // jobId
  public jobCancelled$ = this._jobCancelled.asObservable();

  private _error = new Subject<string>();
  public error$ = this._error.asObservable();

  // Multiplayer message subjects
  private _playerReady = new Subject<PlayerReadyEvent>();
  public playerReady$ = this._playerReady.asObservable();

  private _allReady = new Subject<{ gameId: number }>();
  public allReady$ = this._allReady.asObservable();

  private _messageQueued = new Subject<QueuedMessage>();
  public messageQueued$ = this._messageQueued.asObservable();

  private _messageEdited = new Subject<QueuedMessage>();
  public messageEdited$ = this._messageEdited.asObservable();

  private _messageDeleted = new Subject<{ messageId: string }>();
  public messageDeleted$ = this._messageDeleted.asObservable();

  private _turnProcessing = new Subject<{ gameId: number }>();
  public turnProcessing$ = this._turnProcessing.asObservable();

  private _turnComplete = new Subject<TurnCompleteEvent>();
  public turnComplete$ = this._turnComplete.asObservable();

  private _gameStateSync = new Subject<GameStateSyncEvent>();
  public gameStateSync$ = this._gameStateSync.asObservable();

  private _playerJoined = new Subject<{ odPlayerId: number; playerName: string; characterName?: string }>();
  public playerJoined$ = this._playerJoined.asObservable();

  private _playerLeft = new Subject<{ odPlayerId: number; playerName: string }>();
  public playerLeft$ = this._playerLeft.asObservable();

  private _allEditorChainsComplete = new Subject<{ gameId: number }>();
  public allEditorChainsComplete$ = this._allEditorChainsComplete.asObservable();

  // Disconnect/reconnect events
  private _hostDisconnected = new Subject<{ gameId: number; odPlayerId: number; playerName: string }>();
  public hostDisconnected$ = this._hostDisconnected.asObservable();

  private _hostReconnected = new Subject<{ gameId: number; odPlayerId: number; playerName: string }>();
  public hostReconnected$ = this._hostReconnected.asObservable();

  private _playerDisconnected = new Subject<{ gameId: number; odPlayerId: number; playerName: string }>();
  public playerDisconnected$ = this._playerDisconnected.asObservable();

  private _playerReconnected = new Subject<{ gameId: number; odPlayerId: number; playerName: string }>();
  public playerReconnected$ = this._playerReconnected.asObservable();

  // Track current session and game for reconnection
  private currentSessionId: string | null = null;
  private currentGameId: number | null = null;

  ngOnDestroy(): void {
    this.disconnect();
  }

  /**
   * Connect to WebSocket for the current session.
   * @param gameId Optional game ID for multiplayer mode
   */
  connect(gameId?: number): void {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    const token = this.authService.getAccessToken();

    if (!sessionId || !token) {
      console.warn('[WS] Cannot connect: missing sessionId or token');
      return;
    }

    // Already connected to this session and game
    if (this.socket && this.socket.readyState === WebSocket.OPEN && 
        this.currentSessionId === sessionId && this.currentGameId === (gameId ?? null)) {
      console.debug('[WS] Already connected to session', sessionId, 'game', gameId);
      return;
    }

    // Close existing connection if different session/game
    if (this.socket) {
      this.closeSocket();
    }

    this.currentSessionId = sessionId;
    this.currentGameId = gameId ?? null;
    this.reconnectAttempts = 0;
    this.doConnect(sessionId, token, gameId);
  }

  /**
   * Disconnect from WebSocket.
   * Call this when leaving the chat view.
   */
  disconnect(): void {
    this.cancelReconnect();
    this.stopPingInterval();
    this.closeSocket();
    this.currentSessionId = null;
    this.currentGameId = null;
    this._connected.next(false);
  }

  /**
   * Send a retry request for a failed stage.
   */
  retryStage(jobId: string, stage: 'creator'): void {
    this.send({ type: 'retryStage', jobId, stage });
  }

  /**
   * Send a cancel request for a job.
   */
  cancelJob(jobId: string): void {
    this.send({ type: 'cancel', jobId });
  }

  /**
   * Check if connected.
   */
  isConnected(): boolean {
    return this.socket !== null && this.socket.readyState === WebSocket.OPEN;
  }

  /**
   * Get current game ID (if connected to multiplayer).
   */
  getCurrentGameId(): number | null {
    return this.currentGameId;
  }

  // ==================== MULTIPLAYER METHODS ====================

  /**
   * Queue a message for the current turn.
   */
  queueMessage(text: string, diceRoll?: DiceRoll): void {
    this.send({ type: 'queueMessage', text, diceRoll });
  }

  /**
   * Edit a queued message.
   */
  editMessage(messageId: string, text: string): void {
    this.send({ type: 'editMessage', messageId, text });
  }

  /**
   * Delete a queued message.
   */
  deleteMessage(messageId: string): void {
    this.send({ type: 'deleteMessage', messageId });
  }

  /**
   * Set ready status.
   */
  setReady(ready: boolean): void {
    this.send({ type: 'setReady', ready });
  }

  // --- Private methods ---

  private doConnect(sessionId: string, token: string, gameId?: number): void {
    try {
      // Derive WebSocket URL from API URL
      const apiUrl = environment.apiUrl;
      const wsProtocol = apiUrl.startsWith('https') ? 'wss' : 'ws';
      const wsHost = apiUrl.replace(/^https?:\/\//, '');
      let wsUrl = `${wsProtocol}://${wsHost}/ws/chat?sessionId=${encodeURIComponent(sessionId)}&token=${encodeURIComponent(token)}`;
      
      // Add gameId for multiplayer connections
      if (gameId) {
        wsUrl += `&gameId=${gameId}`;
      }

      console.log('[WS] Connecting to', wsUrl.replace(/token=[^&]+/, 'token=***'));

      this.socket = new WebSocket(wsUrl);

      this.socket.onopen = () => {
        console.log('[WS] Connected', gameId ? `to game ${gameId}` : '');
        this.reconnectAttempts = 0;
        this._connected.next(true);
        this._reconnecting.next(false);
        this._reconnectAttempt.next(null);
        this.startPingInterval();
      };

      this.socket.onmessage = (event) => {
        try {
          const msg: WebSocketMessage = JSON.parse(event.data);
          this.handleMessage(msg);
        } catch (e) {
          console.warn('[WS] Failed to parse message:', event.data);
        }
      };

      this.socket.onclose = (event) => {
        console.log('[WS] Disconnected:', event.code, event.reason);
        this._connected.next(false);
        this.stopPingInterval();

        // Attempt reconnect if not intentional close
        if (this.currentSessionId && event.code !== 1000 && event.code !== 1001) {
          this.scheduleReconnect();
        }
      };

      this.socket.onerror = (error) => {
        console.error('[WS] Error:', error);
        this._error.next('WebSocket connection error');
      };
    } catch (e) {
      console.error('[WS] Failed to create WebSocket:', e);
      this.scheduleReconnect();
    }
  }

  private handleMessage(msg: WebSocketMessage): void {
    console.debug('[WS] Received:', msg.type, msg.jobId || msg.gameId || '');

    switch (msg.type) {
      // --- Connection messages ---
      case 'connected':
        console.log('[WS] Server confirmed connection for session:', msg.sessionId, 'game:', msg.gameId);
        break;

      case 'pong':
        // Heartbeat response, no action needed
        break;

      case 'error':
        console.warn('[WS] Server error:', msg.message);
        this._error.next(msg.message || 'Server error');
        break;

      // --- Single-player agent messages ---
      case 'editorResult':
        if (msg.jobId && msg.data) {
          this._editorResult.next({ jobId: msg.jobId, data: msg.data });
        }
        break;

      case 'creatorResult':
        if (msg.jobId && msg.data) {
          this._creatorResult.next({ jobId: msg.jobId, data: msg.data });
        }
        break;

      case 'stageFailed':
        if (msg.jobId && msg.stage) {
          this._stageFailed.next({
            jobId: msg.jobId,
            stage: msg.stage as 'editor' | 'creator',
            error: msg.error || 'Unknown error',
            canRetry: msg.canRetry ?? false
          });
        }
        break;

      case 'jobCancelled':
        if (msg.jobId) {
          this._jobCancelled.next(msg.jobId);
        }
        break;

      // --- Multiplayer messages ---
      case 'playerReady':
        if (msg.odPlayerId !== undefined && msg.playerName) {
          this._playerReady.next({
            odPlayerId: msg.odPlayerId,
            playerName: msg.playerName,
            isReady: msg.isReady ?? false
          });
        }
        break;

      case 'allReady':
        if (msg.gameId) {
          this._allReady.next({ gameId: Number(msg.gameId) });
        }
        break;

      case 'messageQueued':
        if ((msg as any).message) {
          this._messageQueued.next((msg as any).message as QueuedMessage);
        }
        break;

      case 'messageEdited':
        if ((msg as any).message) {
          this._messageEdited.next((msg as any).message as QueuedMessage);
        }
        break;

      case 'messageDeleted':
        if (msg.messageId) {
          this._messageDeleted.next({ messageId: msg.messageId });
        }
        break;

      case 'turnProcessing':
        if (msg.gameId) {
          this._turnProcessing.next({ gameId: Number(msg.gameId) });
        }
        break;

      case 'turnComplete':
        if (msg.gameId && msg.response) {
          this._turnComplete.next({
            gameId: Number(msg.gameId),
            response: msg.response,
            processedMessages: msg.processedMessages || []
          });
        }
        break;

      case 'gameStateSync':
        if (msg.gameId) {
          this._gameStateSync.next({
            gameId: Number(msg.gameId),
            players: msg.players || [],
            queuedMessages: msg.queuedMessages || [],
            hostConnected: msg.hostConnected ?? true
          });
        }
        break;

      case 'playerJoined':
        if (msg.odPlayerId !== undefined && msg.playerName) {
          this._playerJoined.next({
            odPlayerId: msg.odPlayerId,
            playerName: msg.playerName,
            characterName: msg.characterName
          });
        }
        break;

      case 'playerLeft':
        if (msg.odPlayerId !== undefined && msg.playerName) {
          this._playerLeft.next({
            odPlayerId: msg.odPlayerId,
            playerName: msg.playerName
          });
        }
        break;

      case 'allEditorChainsComplete':
        if (msg.gameId) {
          this._allEditorChainsComplete.next({ gameId: Number(msg.gameId) });
        }
        break;

      // --- Disconnect/reconnect events ---
      case 'hostDisconnected':
        if (msg.gameId !== undefined && msg.odPlayerId !== undefined && msg.playerName) {
          this._hostDisconnected.next({
            gameId: Number(msg.gameId),
            odPlayerId: msg.odPlayerId,
            playerName: msg.playerName
          });
        }
        break;

      case 'hostReconnected':
        if (msg.gameId !== undefined && msg.odPlayerId !== undefined && msg.playerName) {
          this._hostReconnected.next({
            gameId: Number(msg.gameId),
            odPlayerId: msg.odPlayerId,
            playerName: msg.playerName
          });
        }
        break;

      case 'playerDisconnected':
        if (msg.gameId !== undefined && msg.odPlayerId !== undefined && msg.playerName) {
          this._playerDisconnected.next({
            gameId: Number(msg.gameId),
            odPlayerId: msg.odPlayerId,
            playerName: msg.playerName
          });
        }
        break;

      case 'playerReconnected':
        if (msg.gameId !== undefined && msg.odPlayerId !== undefined && msg.playerName) {
          this._playerReconnected.next({
            gameId: Number(msg.gameId),
            odPlayerId: msg.odPlayerId,
            playerName: msg.playerName
          });
        }
        break;

      default:
        console.debug('[WS] Unknown message type:', msg.type);
    }
  }

  private send(msg: object): void {
    if (!this.socket || this.socket.readyState !== WebSocket.OPEN) {
      console.warn('[WS] Cannot send, not connected');
      return;
    }
    try {
      this.socket.send(JSON.stringify(msg));
    } catch (e) {
      console.error('[WS] Failed to send message:', e);
    }
  }

  private closeSocket(): void {
    if (this.socket) {
      try {
        this.socket.onclose = null; // Prevent reconnect on intentional close
        this.socket.close(1000, 'Client disconnect');
      } catch (e) {
        // Ignore
      }
      this.socket = null;
    }
  }

  private scheduleReconnect(): void {
    if (this.reconnectAttempts >= this.maxReconnectAttempts) {
      console.warn('[WS] Max reconnect attempts reached, giving up');
      this._error.next('Connection lost. Please refresh the page to reconnect.');
      this._reconnecting.next(false);
      this._reconnectAttempt.next(null);
      return;
    }

    this.cancelReconnect();
    this._reconnecting.next(true);

    const delay = this.baseReconnectDelay * Math.pow(2, this.reconnectAttempts);
    this.reconnectAttempts++;

    this._reconnectAttempt.next({ 
      attempt: this.reconnectAttempts, 
      maxAttempts: this.maxReconnectAttempts 
    });

    console.log(`[WS] Scheduling reconnect in ${delay}ms (attempt ${this.reconnectAttempts}/${this.maxReconnectAttempts})`);

    this.reconnectSub = timer(delay).subscribe(() => {
      const sessionId = this.currentSessionId;
      const token = this.authService.getAccessToken();
      if (sessionId && token) {
        this.doConnect(sessionId, token, this.currentGameId ?? undefined);
      } else {
        this._reconnecting.next(false);
        this._reconnectAttempt.next(null);
        this._error.next('Session expired. Please log in again.');
      }
    });
  }

  private cancelReconnect(): void {
    if (this.reconnectSub) {
      this.reconnectSub.unsubscribe();
      this.reconnectSub = null;
    }
  }

  private startPingInterval(): void {
    this.stopPingInterval();
    // Send ping every 30 seconds to keep connection alive
    this.pingInterval = timer(30000, 30000).subscribe(() => {
      this.send({ type: 'ping' });
    });
  }

  private stopPingInterval(): void {
    if (this.pingInterval) {
      this.pingInterval.unsubscribe();
      this.pingInterval = null;
    }
  }
}

