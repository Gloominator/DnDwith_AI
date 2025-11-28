import { Injectable, signal } from '@angular/core';

export interface RecordingState {
  isRecording: boolean;
  durationMs: number;
  error: string | null;
}

@Injectable({
  providedIn: 'root'
})
export class AudioRecordingService {
  private mediaRecorder: MediaRecorder | null = null;
  private audioChunks: Blob[] = [];
  private stream: MediaStream | null = null;
  private recordingStartTime = 0;
  private durationInterval: ReturnType<typeof setInterval> | null = null;

  // Public signals for component binding
  readonly isRecording = signal(false);
  readonly durationMs = signal(0);
  readonly error = signal<string | null>(null);

  // Configuration
  readonly MIN_DURATION_MS = 1000; // 1 second minimum
  readonly MAX_DURATION_MS = 40000; // 40 seconds maximum

  /**
   * Request microphone permission
   * @returns true if permission granted
   */
  async requestPermission(): Promise<boolean> {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      // Stop the stream immediately - we just wanted to check permission
      stream.getTracks().forEach(track => track.stop());
      this.error.set(null);
      return true;
    } catch (err) {
      console.error('[AudioRecording] Permission denied:', err);
      this.error.set('Microphone permission denied. Please allow microphone access.');
      return false;
    }
  }

  /**
   * Start recording audio
   * Will auto-stop at MAX_DURATION_MS
   */
  async startRecording(): Promise<boolean> {
    if (this.isRecording()) {
      console.warn('[AudioRecording] Already recording');
      return false;
    }

    try {
      this.error.set(null);
      this.audioChunks = [];

      // Get audio stream
      this.stream = await navigator.mediaDevices.getUserMedia({ 
        audio: {
          echoCancellation: true,
          noiseSuppression: true,
          sampleRate: 44100
        }
      });

      // Determine supported MIME type
      const mimeType = this.getSupportedMimeType();
      console.log('[AudioRecording] Using MIME type:', mimeType);

      // Create MediaRecorder
      this.mediaRecorder = new MediaRecorder(this.stream, { mimeType });
      
      this.mediaRecorder.ondataavailable = (event) => {
        if (event.data.size > 0) {
          this.audioChunks.push(event.data);
        }
      };

      this.mediaRecorder.onerror = (event) => {
        console.error('[AudioRecording] MediaRecorder error:', event);
        this.error.set('Recording error occurred');
        this.cleanup();
      };

      // Start recording
      this.mediaRecorder.start(100); // Collect data every 100ms
      this.recordingStartTime = Date.now();
      this.isRecording.set(true);
      this.durationMs.set(0);

      // Start duration tracking
      this.durationInterval = setInterval(() => {
        const elapsed = Date.now() - this.recordingStartTime;
        this.durationMs.set(elapsed);

        // Auto-stop at max duration
        if (elapsed >= this.MAX_DURATION_MS) {
          console.log('[AudioRecording] Max duration reached, auto-stopping');
          this.stopRecording();
        }
      }, 100);

      console.log('[AudioRecording] Recording started');
      return true;

    } catch (err) {
      console.error('[AudioRecording] Failed to start recording:', err);
      this.error.set('Failed to start recording. Please check microphone access.');
      this.cleanup();
      return false;
    }
  }

  /**
   * Stop recording and return the audio blob
   * @returns Audio blob, or null if recording was too short or failed
   */
  async stopRecording(): Promise<{ blob: Blob; mimeType: string } | null> {
    if (!this.isRecording() || !this.mediaRecorder) {
      console.warn('[AudioRecording] Not recording');
      return null;
    }

    const duration = Date.now() - this.recordingStartTime;
    console.log('[AudioRecording] Stopping recording, duration:', duration, 'ms');

    // Check minimum duration
    if (duration < this.MIN_DURATION_MS) {
      console.log('[AudioRecording] Recording too short, discarding');
      this.cancelRecording();
      return null;
    }

    return new Promise((resolve) => {
      if (!this.mediaRecorder) {
        resolve(null);
        return;
      }

      const mimeType = this.mediaRecorder.mimeType;

      this.mediaRecorder.onstop = () => {
        const blob = new Blob(this.audioChunks, { type: mimeType });
        console.log('[AudioRecording] Recording complete, blob size:', blob.size, 'bytes');
        this.cleanup();
        resolve({ blob, mimeType });
      };

      this.mediaRecorder.stop();
    });
  }

  /**
   * Cancel recording without saving
   */
  cancelRecording(): void {
    console.log('[AudioRecording] Cancelling recording');
    if (this.mediaRecorder && this.mediaRecorder.state !== 'inactive') {
      this.mediaRecorder.stop();
    }
    this.cleanup();
  }

  private cleanup(): void {
    if (this.durationInterval) {
      clearInterval(this.durationInterval);
      this.durationInterval = null;
    }

    if (this.stream) {
      this.stream.getTracks().forEach(track => track.stop());
      this.stream = null;
    }

    this.mediaRecorder = null;
    this.audioChunks = [];
    this.isRecording.set(false);
    this.durationMs.set(0);
  }

  /**
   * Get a supported MIME type for audio recording
   */
  private getSupportedMimeType(): string {
    const types = [
      'audio/webm;codecs=opus',
      'audio/webm',
      'audio/mp4',
      'audio/ogg;codecs=opus',
      'audio/wav'
    ];

    for (const type of types) {
      if (MediaRecorder.isTypeSupported(type)) {
        return type;
      }
    }

    // Fallback - let browser choose
    return '';
  }

  /**
   * Convert blob to base64 string
   */
  async blobToBase64(blob: Blob): Promise<string> {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onloadend = () => {
        const base64 = reader.result as string;
        // Remove data URL prefix (e.g., "data:audio/webm;base64,")
        const base64Data = base64.split(',')[1];
        resolve(base64Data);
      };
      reader.onerror = reject;
      reader.readAsDataURL(blob);
    });
  }
}

