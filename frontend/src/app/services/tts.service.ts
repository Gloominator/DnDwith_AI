import { Injectable, inject, signal } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, Subject, throwError } from 'rxjs';
import { catchError, timeout } from 'rxjs/operators';
import { environment } from '../../environment/environment';
import { TtsSettingsService } from './tts-settings.service';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

export interface TtsSynthesizeRequest {
  text: string;
  voice?: string;
  prompt?: string;
  sessionId?: string;  // For tariff cost tracking
}

export type TtsStatus = 'idle' | 'synthesizing' | 'playing' | 'error';

export interface TtsStatusEvent {
  status: TtsStatus;
  messageId?: string | null;
  message?: string;
}

@Injectable({ providedIn: 'root' })
export class TtsService {
  private http = inject(HttpClient);
  private ttsSettings = inject(TtsSettingsService);
  private sessionStorage = inject(SessionStorageService);
  private apiUrl = environment.apiUrl;

  // Timeout for TTS requests (90 seconds - longer texts may take time)
  private readonly TTS_TIMEOUT_MS = 90 * 1000;
  
  // Max text length (must match backend)
  static readonly MAX_TEXT_LENGTH = 5000;

  // Currently playing audio element
  private currentAudio: HTMLAudioElement | null = null;
  private currentMessageId: string | null = null;
  
  // Cache for last generated audio (only keep ONE to save memory)
  private cachedAudio: { messageId: string; blob: Blob; url: string } | null = null;

  // Signals for UI state
  readonly isPlaying = signal(false);
  readonly isSynthesizing = signal(false);
  readonly playingMessageId = signal<string | null>(null);
  readonly error = signal<string | null>(null);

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
   * Stop current playback (but keep cache for replay).
   */
  stop(): void {
    this.stopPlayback();
    this.emitStatus('idle', null);
  }

  /**
   * Check if currently playing a specific message.
   */
  isPlayingMessage(messageId: string): boolean {
    return this.playingMessageId() === messageId && (this.isPlaying() || this.isSynthesizing());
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
    if (this.currentAudio) {
      this.currentAudio.pause();
      this.currentAudio = null;
    }
    this.isPlaying.set(false);
    this.isSynthesizing.set(false);
    this.playingMessageId.set(null);
    this.currentMessageId = null;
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
