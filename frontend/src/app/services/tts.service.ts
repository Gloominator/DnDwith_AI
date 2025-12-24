import { Injectable, inject, signal, NgZone } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, Subject, throwError } from 'rxjs';
import { catchError, timeout } from 'rxjs/operators';
import { environment } from '../../environment/environment';
import { TtsSettingsService } from './tts-settings.service';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { AudioStreamPlayer, AudioChunk } from './audio-stream-player';
import { AuthService } from './auth.service';

export interface TtsSynthesizeRequest {
  text: string;
  voice?: string;
  prompt?: string;
  sessionId?: string;  // For tariff cost tracking
}

export interface TtsStreamRequest {
  text: string;
  voice?: string;
  prompt?: string;
  sessionId?: string;
}

export type TtsStatus = 'idle' | 'synthesizing' | 'streaming' | 'playing' | 'error';

export interface TtsStatusEvent {
  status: TtsStatus;
  messageId?: string | null;
  message?: string;
}

// SSE event types from backend
interface SseStatusEvent {
  status: string;
  sessionId: string;
}

interface SseAudioEvent {
  sessionId: string;
  index: number;
  data: string;
  bytes: number;
}

interface SseCompleteEvent {
  sessionId: string;
  totalChunks: number;
  totalBytes: number;
  cancelled: boolean;
  durationMs: number;
}

interface SseErrorEvent {
  error: string;
  sessionId: string;
}

@Injectable({ providedIn: 'root' })
export class TtsService {
  private http = inject(HttpClient);
  private ttsSettings = inject(TtsSettingsService);
  private sessionStorage = inject(SessionStorageService);
  private authService = inject(AuthService);
  private ngZone = inject(NgZone);
  private apiUrl = environment.apiUrl;
  
  // AbortController for cancelling fetch requests
  private currentAbortController: AbortController | null = null;

  constructor() {
    // Clean up streaming when tab is closed/refreshed
    if (typeof window !== 'undefined') {
      window.addEventListener('beforeunload', () => {
        this.cleanupOnUnload();
      });
      
      // Also handle visibility change (tab switch)
      document.addEventListener('visibilitychange', () => {
        // Don't stop on visibility change - user might switch tabs while listening
        // Only log for debugging
        if (document.hidden && this.currentStreamSessionId) {
          console.log('[TTS] Tab hidden while streaming, session:', this.currentStreamSessionId);
        }
      });
      
      // Expose service for debugging (accessible via window.ttsDebug in console)
      (window as any).ttsDebug = {
        getState: () => ({
          isPlaying: this.isPlaying(),
          isStreaming: this.isStreaming(),
          isSynthesizing: this.isSynthesizing(),
          playingMessageId: this.playingMessageId(),
          currentStreamSessionId: this.currentStreamSessionId
        }),
        stop: () => this.stop()
      };
    }
  }
  
  /**
   * Cleanup streaming when page unloads.
   */
  private cleanupOnUnload(): void {
    if (this.currentStreamSessionId) {
      // Abort the fetch request immediately
      this.currentAbortController?.abort();
      
      // Try to notify backend (may not complete due to unload)
      const sessionId = this.currentStreamSessionId;
      const token = this.authService.getAccessToken();
      
      // Use sendBeacon for reliable delivery during unload
      const data = JSON.stringify({ sessionId });
      const headers = token ? { type: 'application/json', Authorization: `Bearer ${token}` } : { type: 'application/json' };
      
      try {
        // sendBeacon doesn't support custom headers, so we use fetch with keepalive
        fetch(`${this.apiUrl}/tts/stream/cancel`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            ...(token ? { 'Authorization': `Bearer ${token}` } : {})
          },
          body: data,
          keepalive: true // Allows request to outlive the page
        }).catch(() => {}); // Ignore errors during unload
      } catch (e) {
        // Ignore
      }
      
      // Clean up local state
      this.streamingPlayer?.destroy();
      this.streamingPlayer = null;
      this.currentStreamSessionId = null;
    }
  }

  // Timeout for TTS requests (90 seconds - longer texts may take time)
  private readonly TTS_TIMEOUT_MS = 90 * 1000;
  
  // Max text length (must match backend)
  static readonly MAX_TEXT_LENGTH = 5000;

  // Currently playing audio element (for non-streaming)
  private currentAudio: HTMLAudioElement | null = null;
  private currentMessageId: string | null = null;
  
  // Streaming TTS state
  private streamingPlayer: AudioStreamPlayer | null = null;
  private currentEventSource: EventSource | null = null;
  private currentStreamSessionId: string | null = null;
  private streamCompleteReceived = false;  // Track if 'complete' event was received
  
  // Cache for last generated audio (only keep ONE to save memory)
  private cachedAudio: { messageId: string; blob: Blob; url: string } | null = null;
  
  // Cache for streamed audio (keep player with chunks for replay)
  private cachedStreamingPlayer: { messageId: string; player: AudioStreamPlayer } | null = null;

  // Signals for UI state
  readonly isPlaying = signal(false);
  readonly isSynthesizing = signal(false);
  readonly isStreaming = signal(false);
  readonly playingMessageId = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly streamProgress = signal<{ chunks: number; bytes: number } | null>(null);

  // Status event emitter for toast notifications
  private readonly statusSubject = new Subject<TtsStatusEvent>();
  readonly status$ = this.statusSubject.asObservable();

  // Event emitters
  private readonly playbackEndedSubject = new Subject<void>();
  readonly playbackEnded$ = this.playbackEndedSubject.asObservable();

  /**
   * Synthesize and play speech for a message.
   * If the same message was just played, replays from cache.
   * Uses settings from TtsSettingsService.
   */
  speakMessage(text: string, messageId?: string): void {
    const effectiveMessageId = messageId || '';
    
    // If already playing this message, stop it
    if (this.isPlayingMessage(effectiveMessageId)) {
      this.stop();
      return;
    }

    // Stop any current playback first
    this.stopPlayback();

    if (!text || text.trim().length === 0) {
      this.emitStatus('error', effectiveMessageId, 'No text to speak');
      return;
    }

    // Check text length
    if (text.length > TtsService.MAX_TEXT_LENGTH) {
      this.emitStatus('error', effectiveMessageId, `Text too long (max ${TtsService.MAX_TEXT_LENGTH} characters)`);
      return;
    }

    // Check if we have this audio cached - replay without re-fetching
    if (this.cachedAudio && this.cachedAudio.messageId === effectiveMessageId) {
      console.log('[TTS] Replaying cached audio for message:', effectiveMessageId);
      this.currentMessageId = effectiveMessageId;
      this.playingMessageId.set(effectiveMessageId);
      this.playFromUrl(this.cachedAudio.url);
      return;
    }

    // Clear old cache before fetching new audio
    this.clearCache();
    
    this.error.set(null);
    this.isSynthesizing.set(true);
    this.currentMessageId = effectiveMessageId;
    this.playingMessageId.set(effectiveMessageId);
    this.emitStatus('synthesizing', effectiveMessageId, 'Generating speech...');

    const request: TtsSynthesizeRequest = {
      text: text.trim(),
      voice: this.ttsSettings.getVoice(),
      prompt: this.ttsSettings.getPrompt(),
      sessionId: this.sessionStorage.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || undefined
    };

    this.synthesize(request).subscribe({
      next: (audioBlob) => {
        this.isSynthesizing.set(false);
        
        // Cache this audio
        const url = URL.createObjectURL(audioBlob);
        this.cachedAudio = { messageId: effectiveMessageId, blob: audioBlob, url };
        
        this.playFromUrl(url);
      },
      error: (err) => {
        this.isSynthesizing.set(false);
        this.playingMessageId.set(null);
        this.currentMessageId = null;
        console.error('[TTS] Synthesis failed:', err);
        this.error.set(err.message || 'Speech synthesis failed');
        this.emitStatus('error', effectiveMessageId, err.message || 'Speech synthesis failed');
      }
    });
  }

  /**
   * Stream and play speech using Gemini Live API.
   * Audio starts playing as chunks arrive instead of waiting for full synthesis.
   */
  async speakMessageStreaming(text: string, messageId?: string): Promise<void> {
    const effectiveMessageId = messageId || crypto.randomUUID();
    
    console.log('[TTS] Starting streaming for message:', effectiveMessageId);
    
    // If already playing this message, stop it
    if (this.isPlayingMessage(effectiveMessageId)) {
      console.log('[TTS DEBUG] Already playing this message, stopping');
      this.stop();
      return;
    }

    // Stop any current playback first
    this.stopPlayback();

    if (!text || text.trim().length === 0) {
      this.emitStatus('error', effectiveMessageId, 'No text to speak');
      return;
    }

    // Check text length
    if (text.length > TtsService.MAX_TEXT_LENGTH) {
      this.emitStatus('error', effectiveMessageId, `Text too long (max ${TtsService.MAX_TEXT_LENGTH} characters)`);
      return;
    }

    // Check if we have this audio cached - replay without re-fetching
    if (this.cachedStreamingPlayer && this.cachedStreamingPlayer.messageId === effectiveMessageId) {
      console.log('[TTS] Replaying cached streaming audio for message:', effectiveMessageId);
      await this.replayFromStreamingCache(effectiveMessageId);
      return;
    }

    // Clear old streaming cache before fetching new audio
    this.clearStreamingCache();
    // Also clear non-streaming cache
    this.clearCache();
    
    this.error.set(null);
    this.isStreaming.set(true);
    this.currentMessageId = effectiveMessageId;
    this.currentStreamSessionId = effectiveMessageId;
    this.playingMessageId.set(effectiveMessageId);
    console.log('[TTS] Signals set: isStreaming=true, playingMessageId=', effectiveMessageId);
    this.streamProgress.set({ chunks: 0, bytes: 0 });
    this.emitStatus('streaming', effectiveMessageId, 'Connecting...');

    // Get playback rate from settings
    const playbackRate = this.ttsSettings.getSpeed();

    // Create audio stream player
    // Note: Callbacks run outside Angular zone, so we wrap signal updates with ngZone.run()
    this.streamingPlayer = new AudioStreamPlayer({
      sampleRate: 24000,
      bufferThreshold: 3, // Match the default in AudioStreamPlayer
      playbackRate: playbackRate,
      onPlaybackStart: () => {
        this.ngZone.run(() => {
          this.isPlaying.set(true);
          console.log('[TTS] Playback started, isPlaying=true');
          this.emitStatus('playing', effectiveMessageId, 'Playing audio...');
        });
      },
      onPlaybackEnd: () => {
        console.log('[TTS] Playback ended');
        this.ngZone.run(() => {
          this.handleStreamingComplete(effectiveMessageId);
        });
      },
      onError: (error) => {
        console.error('[TTS] Playback error:', error);
        this.ngZone.run(() => {
          this.handleStreamingError(effectiveMessageId, error.message);
        });
      }
    });

    try {
      // Initialize audio context (requires user gesture)
      await this.streamingPlayer.initialize();
    } catch (error) {
      console.error('[TTS] Failed to initialize audio:', error);
      this.handleStreamingError(effectiveMessageId, 'Failed to initialize audio');
      return;
    }

    // Build request
    const request: TtsStreamRequest = {
      text: text.trim(),
      voice: this.ttsSettings.getVoice(),
      prompt: this.ttsSettings.getPrompt(),
      sessionId: effectiveMessageId
    };

    // Start SSE connection
    this.startStreamingConnection(request, effectiveMessageId);
  }
  
  /**
   * Replay audio from cached streaming player.
   */
  private async replayFromStreamingCache(messageId: string): Promise<void> {
    if (!this.cachedStreamingPlayer || this.cachedStreamingPlayer.messageId !== messageId) {
      return;
    }
    
    const player = this.cachedStreamingPlayer.player;
    
    this.error.set(null);
    this.currentMessageId = messageId;
    this.currentStreamSessionId = messageId;
    this.playingMessageId.set(messageId);
    this.isPlaying.set(true);
    this.emitStatus('playing', messageId, 'Playing from cache...');
    
    // Update playback rate from current settings
    player.setPlaybackRate(this.ttsSettings.getSpeed());
    
    try {
      await player.replayFromCache();
    } catch (error) {
      console.error('[TTS] Failed to replay from cache:', error);
      this.handleStreamingError(messageId, 'Failed to replay audio');
    }
  }
  
  /**
   * Clear the streaming audio cache.
   */
  private clearStreamingCache(): void {
    if (this.cachedStreamingPlayer) {
      this.cachedStreamingPlayer.player.destroy();
      this.cachedStreamingPlayer = null;
    }
  }

  /**
   * Start SSE connection for streaming TTS.
   */
  private startStreamingConnection(request: TtsStreamRequest, messageId: string): void {
    const url = `${this.apiUrl}/tts/stream`;
    
    console.log('[TTS] Connecting to:', url);
    
    // Reset completion flag
    this.streamCompleteReceived = false;
    
    // Get auth token for the request
    const token = this.authService.getAccessToken();
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      'Accept': 'text/event-stream'
    };
    
    if (token) {
      headers['Authorization'] = `Bearer ${token}`;
    }
    
    // Create abort controller for this request
    this.currentAbortController = new AbortController();
    
    // Use fetch with POST for SSE (EventSource only supports GET)
    fetch(url, {
      method: 'POST',
      headers,
      body: JSON.stringify(request),
      signal: this.currentAbortController.signal
    }).then(async response => {
      console.log('[TTS] Connected, status:', response.status);
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}: ${response.statusText}`);
      }
      
      const reader = response.body?.getReader();
      if (!reader) {
        throw new Error('No response body');
      }
      
      const decoder = new TextDecoder();
      let buffer = '';
      let chunkCount = 0;
      
      while (true) {
        const { done, value } = await reader.read();
        
        if (done) {
          console.log('[TTS] Stream complete');
          break;
        }
        
        if (this.currentStreamSessionId !== messageId) {
          console.log('[TTS] Stream cancelled');
          reader.cancel();
          break;
        }
        
        chunkCount++;
        buffer += decoder.decode(value, { stream: true });
        
        // Parse SSE events from buffer
        const events = this.parseSSEBuffer(buffer);
        buffer = events.remaining;
        
        
        for (const event of events.parsed) {
          this.handleSSEEvent(event, messageId);
        }
      }
      
      // Clean up abort controller
      this.currentAbortController = null;
      
      // Finalize audio playback
      this.streamingPlayer?.finalize();
      
    }).catch(error => {
      // Clean up abort controller
      this.currentAbortController = null;
      
      // Ignore abort errors (user cancelled)
      if (error.name === 'AbortError') {
        console.log('[TTS] Aborted');
        return;
      }
      
      // Ignore network errors if stream already completed successfully
      // This can happen when server closes connection after sending all data
      // (e.g., ERR_INCOMPLETE_CHUNKED_ENCODING from Spring async dispatch issues)
      if (this.streamCompleteReceived) {
        // Still finalize the player if we have chunks
        this.streamingPlayer?.finalize();
        return;
      }
      
      console.error('[TTS] Connection error:', error);
      this.ngZone.run(() => {
        this.handleStreamingError(messageId, error.message);
      });
    });
  }

  /**
   * Parse SSE events from buffer.
   * SSE format: event:type\ndata:json\n\n
   * Data can be very long (base64 audio) and split across reads.
   */
  private parseSSEBuffer(buffer: string): { parsed: Array<{ type: string; data: string }>; remaining: string } {
    const events: Array<{ type: string; data: string }> = [];
    
    // SSE events are separated by double newlines
    const parts = buffer.split('\n\n');
    
    // Process all parts except the last (which might be incomplete)
    for (let i = 0; i < parts.length - 1; i++) {
      const part = parts[i];
      if (!part.trim()) continue;
      
      const event = this.parseSSEEvent(part);
      if (event) {
        events.push(event);
      }
    }
    
    // Last part - check if it's complete
    const lastPart = parts[parts.length - 1];
    if (lastPart.trim()) {
      // Try to parse it - if JSON is valid, it's complete
      const event = this.parseSSEEvent(lastPart);
      if (event) {
        // Verify JSON is valid
        try {
          JSON.parse(event.data);
          events.push(event);
          return { parsed: events, remaining: '' };
        } catch {
          // JSON incomplete, keep as remaining
          return { parsed: events, remaining: lastPart };
        }
      } else {
        // Incomplete event structure
        return { parsed: events, remaining: lastPart };
      }
    }
    
    return { parsed: events, remaining: '' };
  }
  
  /**
   * Parse a single SSE event from text.
   */
  private parseSSEEvent(text: string): { type: string; data: string } | null {
    let eventType = '';
    let eventData = '';
    
    const lines = text.split('\n');
    for (const line of lines) {
      if (line.startsWith('event:')) {
        eventType = line.slice(6).trim();
      } else if (line.startsWith('data:')) {
        eventData = line.slice(5).trim();
      }
    }
    
    if (eventType && eventData) {
      return { type: eventType, data: eventData };
    }
    return null;
  }

  /**
   * Handle an SSE event from the stream.
   */
  private handleSSEEvent(event: { type: string; data: string }, messageId: string): void {
    try {
      const data = JSON.parse(event.data);
      
      switch (event.type) {
        case 'status':
          const statusEvent = data as SseStatusEvent;
          console.log('[TTS] Status:', statusEvent.status);
          this.emitStatus('streaming', messageId, statusEvent.status);
          break;
          
        case 'audio':
          const audioEvent = data as SseAudioEvent;
          // Only log first 3 chunks to reduce spam
          if (audioEvent.index < 3) {
            console.log('[TTS DEBUG] Audio chunk received:', audioEvent.index, 'bytes:', audioEvent.bytes);
          }
          const chunk: AudioChunk = {
            index: audioEvent.index,
            data: audioEvent.data,
            bytes: audioEvent.bytes
          };
          
          this.streamingPlayer?.addChunk(chunk);
          
          // Update progress (run in zone for change detection)
          this.ngZone.run(() => {
            const currentProgress = this.streamProgress() || { chunks: 0, bytes: 0 };
            this.streamProgress.set({
              chunks: currentProgress.chunks + 1,
              bytes: currentProgress.bytes + audioEvent.bytes
            });
          });
          break;
          
        case 'complete':
          const completeEvent = data as SseCompleteEvent;
          console.log('[TTS] Backend complete, chunks:', completeEvent.totalChunks);
          // Mark stream as successfully completed to ignore subsequent network errors
          this.streamCompleteReceived = true;
          this.ngZone.run(() => {
            this.isStreaming.set(false);
          });
          break;
          
        case 'error':
          const errorEvent = data as SseErrorEvent;
          console.error('[TTS] Backend error:', errorEvent.error);
          this.handleStreamingError(messageId, errorEvent.error);
          break;
      }
    } catch (error) {
      console.error('[TTS] Failed to parse event:', error);
    }
  }

  /**
   * Handle streaming completion.
   */
  private handleStreamingComplete(messageId: string): void {
    // Cache the player for replay (if it has chunks)
    if (this.streamingPlayer && this.streamingPlayer.hasCachedChunks()) {
      // Clear old cache first
      this.clearStreamingCache();
      // Cache the current player
      this.cachedStreamingPlayer = { 
        messageId: messageId, 
        player: this.streamingPlayer 
      };
      console.log('[TTS] Cached streaming player for message:', messageId);
    }
    
    this.isPlaying.set(false);
    this.isStreaming.set(false);
    this.playingMessageId.set(null);
    this.currentMessageId = null;
    this.currentStreamSessionId = null;
    this.streamingPlayer = null; // Reference moved to cache
    this.emitStatus('idle', null, 'Playback complete');
    this.playbackEndedSubject.next();
  }

  /**
   * Handle streaming error.
   */
  private handleStreamingError(messageId: string, errorMessage: string): void {
    this.isPlaying.set(false);
    this.isStreaming.set(false);
    this.playingMessageId.set(null);
    this.currentMessageId = null;
    this.currentStreamSessionId = null;
    this.error.set(errorMessage);
    this.emitStatus('error', messageId, errorMessage);
    
    // Clean up player (destroy, don't cache on error)
    this.streamingPlayer?.destroy();
    this.streamingPlayer = null;
  }

  /**
   * Cancel active streaming session.
   * Does NOT cache partial audio - only fully loaded audio is cached.
   */
  async cancelStreaming(): Promise<void> {
    if (!this.currentStreamSessionId) {
      return;
    }
    
    const sessionId = this.currentStreamSessionId;
    console.log('[TTS] Cancelling streaming session:', sessionId);
    
    // Abort the fetch request
    this.currentAbortController?.abort();
    this.currentAbortController = null;
    
    // Don't cache partial audio - destroy the player
    // Only fully loaded audio (natural completion) gets cached
    this.streamingPlayer?.destroy();
    this.streamingPlayer = null;
    this.currentStreamSessionId = null;
    
    // Clear any existing cache for this message since we're cancelling
    if (this.cachedStreamingPlayer?.messageId === sessionId) {
      this.clearStreamingCache();
    }
    
    // Notify backend to stop streaming
    try {
      const token = this.authService.getAccessToken();
      const headers: Record<string, string> = { 'Content-Type': 'application/json' };
      if (token) {
        headers['Authorization'] = `Bearer ${token}`;
      }
      
      await fetch(`${this.apiUrl}/tts/stream/cancel`, {
        method: 'POST',
        headers,
        body: JSON.stringify({ sessionId })
      });
    } catch (error) {
      console.warn('[TTS] Failed to cancel on backend:', error);
    }
    
    // Reset UI state (but don't cache)
    this.isPlaying.set(false);
    this.isStreaming.set(false);
    this.playingMessageId.set(null);
    this.currentMessageId = null;
    this.streamProgress.set(null);
    this.emitStatus('idle', null, 'Playback cancelled');
    this.playbackEndedSubject.next();
  }

  /**
   * Stop current playback (but keep cache for replay).
   */
  stop(): void {
    // Stop streaming if active
    if (this.currentStreamSessionId) {
      this.cancelStreaming();
      return;
    }
    
    this.stopPlayback();
    this.emitStatus('idle', null);
  }

  /**
   * Check if currently playing a specific message.
   */
  isPlayingMessage(messageId: string): boolean {
    return this.playingMessageId() === messageId && (this.isPlaying() || this.isSynthesizing() || this.isStreaming());
  }

  /**
   * Call the TTS API to synthesize speech.
   * Returns audio blob.
   */
  private synthesize(request: TtsSynthesizeRequest): Observable<Blob> {
    return this.http.post(`${this.apiUrl}/tts/synthesize`, request, {
      responseType: 'blob'
    }).pipe(
      timeout(this.TTS_TIMEOUT_MS),
      catchError((error) => this.handleError(error))
    );
  }

  /**
   * Play audio from URL (either new or cached).
   */
  private playFromUrl(url: string): void {
    try {
      this.currentAudio = new Audio(url);
      
      // Apply playback speed from settings
      this.currentAudio.playbackRate = this.ttsSettings.getSpeed();
      
      this.currentAudio.oncanplaythrough = () => {
        // Audio is loaded and ready to play
        this.emitStatus('playing', this.currentMessageId, 'Playing audio...');
      };
      
      this.currentAudio.onplay = () => {
        this.isPlaying.set(true);
      };

      this.currentAudio.onended = () => {
        this.isPlaying.set(false);
        this.playingMessageId.set(null);
        this.currentMessageId = null;
        this.currentAudio = null;
        // Don't clear cache - allow replay
        this.emitStatus('idle', null, 'Playback complete');
        this.playbackEndedSubject.next();
      };

      this.currentAudio.onerror = (e) => {
        console.error('[TTS] Audio playback error:', e);
        this.error.set('Audio playback failed');
        this.emitStatus('error', this.currentMessageId, 'Audio playback failed');
        this.stopPlayback();
        this.clearCache();
      };

      this.currentAudio.play().catch(err => {
        console.error('[TTS] Failed to start playback:', err);
        this.error.set('Failed to play audio');
        this.emitStatus('error', this.currentMessageId, 'Failed to play audio');
        this.stopPlayback();
      });
    } catch (err) {
      console.error('[TTS] Failed to create audio:', err);
      this.error.set('Failed to create audio player');
      this.emitStatus('error', this.currentMessageId, 'Failed to create audio player');
      this.stopPlayback();
    }
  }

  /**
   * Stop playback without clearing cache.
   */
  private stopPlayback(): void {
    // Stop non-streaming audio
    if (this.currentAudio) {
      this.currentAudio.pause();
      this.currentAudio = null;
    }
    
    // Stop streaming audio
    if (this.streamingPlayer) {
      this.streamingPlayer.stop();
      this.streamingPlayer = null;
    }
    
    this.isPlaying.set(false);
    this.isSynthesizing.set(false);
    this.isStreaming.set(false);
    this.playingMessageId.set(null);
    this.currentMessageId = null;
    this.currentStreamSessionId = null;
    this.streamProgress.set(null);
  }

  /**
   * Clear the cached audio and revoke its blob URL.
   */
  private clearCache(): void {
    if (this.cachedAudio) {
      URL.revokeObjectURL(this.cachedAudio.url);
      this.cachedAudio = null;
    }
  }

  private emitStatus(status: TtsStatus, messageId?: string | null, message?: string): void {
    this.statusSubject.next({ status, messageId, message });
  }

  private handleError(error: HttpErrorResponse | Error): Observable<never> {
    let message = 'Speech synthesis failed';

    if (error instanceof HttpErrorResponse) {
      if (error.status === 0) {
        message = 'Network error - please check your connection';
      } else if (error.status === 400) {
        // Try to extract error message from response
        if (error.error instanceof Blob) {
          // Can't easily read blob error, use generic message
          message = 'Invalid request - text may be too long';
        } else {
          message = error.error?.error || 'Invalid request';
        }
      } else if (error.status === 500) {
        message = 'Server error - please try again later';
      } else {
        message = `Error: ${error.status} - ${error.statusText}`;
      }
    } else if (error.name === 'TimeoutError') {
      message = 'Request timed out - please try again';
    }

    return throwError(() => new Error(message));
  }
}
