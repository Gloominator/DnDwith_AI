import { Injectable, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environment/environment';
import { Observable, tap } from 'rxjs';

export interface VoiceSampleInfo {
  name: string;
  description: string;
  hasSample: boolean;
}

@Injectable({ providedIn: 'root' })
export class VoiceSamplesService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;

  // Cache of voice sample info
  private voiceSamplesCache = signal<VoiceSampleInfo[]>([]);
  readonly voiceSamples = this.voiceSamplesCache.asReadonly();

  // Audio element for playback
  private audioElement: HTMLAudioElement | null = null;
  private currentlyPlayingVoice = signal<string | null>(null);
  private audioBlobUrls = new Map<string, string>(); // Cache blob URLs
  readonly playingVoice = this.currentlyPlayingVoice.asReadonly();

  /**
   * Fetch list of all voices with their sample status.
   */
  listVoiceSamples(): Observable<VoiceSampleInfo[]> {
    return this.http.get<VoiceSampleInfo[]>(`${this.apiUrl}/api/voice-samples`)
      .pipe(tap(samples => this.voiceSamplesCache.set(samples)));
  }

  /**
   * Upload a voice sample for a specific voice.
   */
  uploadVoiceSample(voiceName: string, file: File): Observable<{ success: boolean; voiceName: string; fileSize: number }> {
    const formData = new FormData();
    formData.append('file', file);
    // Clear cached blob URL when uploading new sample
    this.clearCachedBlobUrl(voiceName);
    return this.http.post<{ success: boolean; voiceName: string; fileSize: number }>(
      `${this.apiUrl}/api/voice-samples/${encodeURIComponent(voiceName)}`,
      formData
    );
  }

  /**
   * Delete a voice sample.
   */
  deleteVoiceSample(voiceName: string): Observable<{ success: boolean; voiceName: string }> {
    // Clear cached blob URL when deleting
    this.clearCachedBlobUrl(voiceName);
    return this.http.delete<{ success: boolean; voiceName: string }>(
      `${this.apiUrl}/api/voice-samples/${encodeURIComponent(voiceName)}`
    );
  }

  /**
   * Play a voice sample - fetches as blob to include auth headers.
   */
  playSample(voiceName: string): void {
    // Stop any currently playing sample
    this.stopPlayback();

    const cached = this.voiceSamplesCache().find(v => v.name === voiceName);
    if (!cached?.hasSample) {
      console.warn(`[VoiceSamples] No sample available for voice: ${voiceName}`);
      return;
    }

    this.currentlyPlayingVoice.set(voiceName);

    // Check if we have a cached blob URL
    const cachedUrl = this.audioBlobUrls.get(voiceName);
    if (cachedUrl) {
      this.playFromUrl(cachedUrl, voiceName);
      return;
    }

    // Fetch audio as blob (includes auth headers via HttpClient interceptor)
    this.http.get(`${this.apiUrl}/api/voice-samples/${encodeURIComponent(voiceName)}`, {
      responseType: 'blob'
    }).subscribe({
      next: (blob) => {
        const blobUrl = URL.createObjectURL(blob);
        this.audioBlobUrls.set(voiceName, blobUrl);
        this.playFromUrl(blobUrl, voiceName);
      },
      error: (err) => {
        console.error(`[VoiceSamples] Failed to fetch sample for voice: ${voiceName}`, err);
        this.currentlyPlayingVoice.set(null);
      }
    });
  }

  private playFromUrl(url: string, voiceName: string): void {
    this.audioElement = new Audio(url);
    
    this.audioElement.onended = () => {
      this.currentlyPlayingVoice.set(null);
    };

    this.audioElement.onerror = () => {
      console.error(`[VoiceSamples] Failed to play sample for voice: ${voiceName}`);
      this.currentlyPlayingVoice.set(null);
    };

    this.audioElement.play().catch(err => {
      console.error(`[VoiceSamples] Playback error:`, err);
      this.currentlyPlayingVoice.set(null);
    });
  }

  private clearCachedBlobUrl(voiceName: string): void {
    const url = this.audioBlobUrls.get(voiceName);
    if (url) {
      URL.revokeObjectURL(url);
      this.audioBlobUrls.delete(voiceName);
    }
  }

  /**
   * Stop current playback.
   */
  stopPlayback(): void {
    if (this.audioElement) {
      this.audioElement.pause();
      this.audioElement.currentTime = 0;
      this.audioElement = null;
    }
    this.currentlyPlayingVoice.set(null);
  }

  /**
   * Check if a specific voice is currently playing.
   */
  isPlaying(voiceName: string): boolean {
    return this.currentlyPlayingVoice() === voiceName;
  }

  /**
   * Check if a voice has a sample uploaded.
   */
  hasSample(voiceName: string): boolean {
    return this.voiceSamplesCache().find(v => v.name === voiceName)?.hasSample ?? false;
  }

  /**
   * Update local cache after upload/delete.
   */
  updateCacheForVoice(voiceName: string, hasSample: boolean): void {
    this.voiceSamplesCache.update(samples => 
      samples.map(s => s.name === voiceName ? { ...s, hasSample } : s)
    );
  }
}
