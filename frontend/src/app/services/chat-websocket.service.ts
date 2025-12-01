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
  stage?: string;
  error?: string;
  message?: string;
  canRetry?: boolean;
  data?: AssistantPayload;
}

export interface StageFailedEvent {
  jobId: string;
  stage: 'editor' | 'creator';
  error: string;
  canRetry: boolean;
}

/**
 * WebSocket service for real-time chat job updates.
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

  // Message subjects for components to subscribe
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

  // Track current session for reconnection
  private currentSessionId: string | null = null;

  ngOnDestroy(): void {
    this.disconnect();
  }

  /**
   * Connect to WebSocket for the current session.
   * Call this when entering the chat view.
   */
  connect(): void {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    const token = this.authService.getAccessToken();

    if (!sessionId || !token) {
      console.warn('[WS] Cannot connect: missing sessionId or token');
      return;
    }

    // Already connected to this session
    if (this.socket && this.socket.readyState === WebSocket.OPEN && this.currentSessionId === sessionId) {
      console.debug('[WS] Already connected to session', sessionId);
      return;
    }

    // Close existing connection if different session
    if (this.socket) {
      this.closeSocket();
    }

    this.currentSessionId = sessionId;
    this.reconnectAttempts = 0;
    this.doConnect(sessionId, token);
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

  // --- Private methods ---

  private doConnect(sessionId: string, token: string): void {
    try {
      // Derive WebSocket URL from API URL
      const apiUrl = environment.apiUrl;
      const wsProtocol = apiUrl.startsWith('https') ? 'wss' : 'ws';
      const wsHost = apiUrl.replace(/^https?:\/\//, '');
      const wsUrl = `${wsProtocol}://${wsHost}/ws/chat?sessionId=${encodeURIComponent(sessionId)}&token=${encodeURIComponent(token)}`;

      console.log('[WS] Connecting to', wsUrl.replace(/token=[^&]+/, 'token=***'));

      this.socket = new WebSocket(wsUrl);

      this.socket.onopen = () => {
        console.log('[WS] Connected');
        this.reconnectAttempts = 0;
        this._connected.next(true);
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
    console.debug('[WS] Received:', msg.type, msg.jobId || '');

    switch (msg.type) {
      case 'connected':
        console.log('[WS] Server confirmed connection for session:', msg.sessionId);
        break;

      case 'pong':
        // Heartbeat response, no action needed
        break;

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

      case 'error':
        console.warn('[WS] Server error:', msg.message);
        this._error.next(msg.message || 'Server error');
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
      this._error.next('Unable to reconnect to server');
      return;
    }

    this.cancelReconnect();

    const delay = this.baseReconnectDelay * Math.pow(2, this.reconnectAttempts);
    this.reconnectAttempts++;

    console.log(`[WS] Scheduling reconnect in ${delay}ms (attempt ${this.reconnectAttempts}/${this.maxReconnectAttempts})`);

    this.reconnectSub = timer(delay).subscribe(() => {
      const sessionId = this.currentSessionId;
      const token = this.authService.getAccessToken();
      if (sessionId && token) {
        this.doConnect(sessionId, token);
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

