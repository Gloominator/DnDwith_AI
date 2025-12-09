/**
 * AudioStreamPlayer - Real-time PCM audio playback using Web Audio API
 * 
 * Handles streaming PCM audio chunks from Gemini Live API:
 * - 24kHz sample rate
 * - 16-bit signed integers (little-endian)
 * - Mono channel
 * 
 * Uses Web Audio API to queue and play chunks with minimal latency.
 * 
 * When playbackRate != 1.0, uses pitch-preserving time-stretch via SoundTouchJS
 * to avoid chipmunk effect.
 */

import { PitchPreservingProcessor } from './pitch-preserving-processor';

export interface AudioChunk {
  index: number;
  data: string; // Base64-encoded PCM
  bytes: number;
}

export interface AudioStreamConfig {
  sampleRate?: number;      // Default: 24000 Hz
  bufferThreshold?: number; // Chunks to buffer before starting (default: 2)
  playbackRate?: number;    // Playback speed (default: 1.0, range: 0.5-2.0)
  onPlaybackStart?: () => void;
  onPlaybackEnd?: () => void;
  onError?: (error: Error) => void;
}

export class AudioStreamPlayer {
  private audioContext: AudioContext | null = null;
  private gainNode: GainNode | null = null;
  private chunkQueue: AudioChunk[] = [];
  private scheduledEndTime = 0;
  private isPlaying = false;
  private isStopped = false;
  private chunksReceived = 0;
  private chunksPlayed = 0;
  
  // Store all received chunks for caching/replay
  private allReceivedChunks: AudioChunk[] = [];
  
  // Pitch-preserving time-stretch processor
  private pitchProcessor: PitchPreservingProcessor | null = null;
  
  // Configuration
  private readonly sampleRate: number;
  private readonly bufferThreshold: number;
  private playbackRate: number;
  private readonly onPlaybackStart?: () => void;
  private readonly onPlaybackEnd?: () => void;
  private readonly onError?: (error: Error) => void;
  
  // Audio format constants (Gemini Live API output)
  private static readonly BITS_PER_SAMPLE = 16;
  private static readonly CHANNELS = 1;
  
  constructor(config: AudioStreamConfig = {}) {
    this.sampleRate = config.sampleRate ?? 24000;
    // Buffer 3 chunks before starting (about 120ms at 24kHz) for smoother start
    this.bufferThreshold = config.bufferThreshold ?? 3;
    this.playbackRate = config.playbackRate ?? 1.0;
    this.onPlaybackStart = config.onPlaybackStart;
    this.onPlaybackEnd = config.onPlaybackEnd;
    this.onError = config.onError;
    
    // Initialize pitch-preserving processor if speed != 1.0
    this.initPitchProcessor();
  }
  
  /**
   * Initialize or update the pitch-preserving processor based on playback rate.
   */
  private initPitchProcessor(): void {
    if (Math.abs(this.playbackRate - 1.0) > 0.01) {
      // Speed adjustment needed - create processor
      this.pitchProcessor = new PitchPreservingProcessor({
        sampleRate: this.sampleRate,
        channels: AudioStreamPlayer.CHANNELS,
        tempo: this.playbackRate
      });
      console.log('[AudioStreamPlayer] Pitch-preserving processor enabled, tempo:', this.playbackRate);
    } else {
      // No speed adjustment - bypass processor
      this.pitchProcessor = null;
    }
  }
  
  /**
   * Initialize the audio context (must be called from user gesture).
   */
  async initialize(): Promise<void> {
    if (this.audioContext) {
      return;
    }
    
    try {
      // Create audio context with target sample rate
      this.audioContext = new AudioContext({ sampleRate: this.sampleRate });
      
      // Create gain node for volume control
      this.gainNode = this.audioContext.createGain();
      this.gainNode.connect(this.audioContext.destination);
      
      // Resume context if suspended (browser autoplay policy)
      if (this.audioContext.state === 'suspended') {
        await this.audioContext.resume();
      }
      
      console.log('[AudioStreamPlayer] Initialized, sample rate:', this.audioContext.sampleRate);
    } catch (error) {
      console.error('[AudioStreamPlayer] Failed to initialize:', error);
      this.onError?.(error as Error);
      throw error;
    }
  }
  
  /**
   * Add an audio chunk to the queue.
   */
  addChunk(chunk: AudioChunk): void {
    if (this.isStopped) {
      console.log('[AudioStreamPlayer] addChunk ignored (stopped)');
      return;
    }
    
    // Store for caching/replay
    this.allReceivedChunks.push(chunk);
    
    this.chunkQueue.push(chunk);
    this.chunksReceived++;
    
    // Only log first few chunks to reduce spam
    if (chunk.index < 3) {
      console.log('[AudioStreamPlayer] Chunk', chunk.index, 'queued. Queue len:', this.chunkQueue.length + 1);
    }
    
    // Start playback once we have enough chunks buffered
    if (!this.isPlaying && this.chunkQueue.length >= this.bufferThreshold) {
      console.log('[AudioStreamPlayer] Starting playback - buffer ready (queue len:', this.chunkQueue.length, ')');
      this.startPlayback();
    } else if (this.isPlaying) {
      // Process queue if already playing
      this.processQueue();
    }
  }
  
  /**
   * Signal that all chunks have been received.
   */
  finalize(): void {
    console.log('[AudioStreamPlayer] Finalizing, chunks received:', this.chunksReceived);
    
    // Flush any remaining samples from pitch processor
    if (this.pitchProcessor && this.audioContext) {
      const flushedSamples = this.pitchProcessor.flush();
      if (flushedSamples.length > 0) {
        const audioBuffer = this.audioContext.createBuffer(
          AudioStreamPlayer.CHANNELS,
          flushedSamples.length,
          this.sampleRate
        );
        audioBuffer.getChannelData(0).set(flushedSamples);
        
        // Schedule the flushed buffer
        if (this.gainNode) {
          this.scheduleBuffer(audioBuffer);
        }
        console.log('[AudioStreamPlayer] finalize flushed samples:', flushedSamples.length);
      }
    }
    
    // Process any remaining chunks
    if (this.chunkQueue.length > 0) {
      if (!this.isPlaying) {
        this.startPlayback();
      } else {
        this.processQueue();
      }
    }
  }
  
  /**
   * Stop playback but keep cached chunks for replay.
   */
  stop(): void {
    console.log('[AudioStreamPlayer] Stopping (keeping cache)');
    this.isStopped = true;
    this.isPlaying = false;
    this.chunkQueue = [];
    
    if (this.audioContext) {
      this.audioContext.close().catch(console.error);
      this.audioContext = null;
    }
    
    // Reset pitch processor for next playback
    if (this.pitchProcessor) {
      this.pitchProcessor.reset();
    }
    
    this.gainNode = null;
    this.scheduledEndTime = 0;
    // Don't reset chunksReceived - keep for cache info
    this.chunksPlayed = 0;
  }
  
  /**
   * Full cleanup including cache.
   */
  destroy(): void {
    console.log('[AudioStreamPlayer] Destroying (clearing cache)');
    this.stop();
    this.allReceivedChunks = [];
    this.chunksReceived = 0;
    this.pitchProcessor = null;
  }
  
  /**
   * Set playback volume (0-1).
   */
  setVolume(volume: number): void {
    if (this.gainNode) {
      this.gainNode.gain.value = Math.max(0, Math.min(1, volume));
    }
  }
  
  /**
   * Set playback speed (0.5-1.5).
   * Uses pitch-preserving time-stretch to avoid chipmunk effect.
   * Note: Only affects newly scheduled buffers, not already playing ones.
   */
  setPlaybackRate(rate: number): void {
    this.playbackRate = Math.max(0.5, Math.min(1.5, rate));
    this.initPitchProcessor();
  }
  
  /**
   * Get all received chunks (for caching).
   */
  getAllChunks(): AudioChunk[] {
    return [...this.allReceivedChunks];
  }
  
  /**
   * Check if has cached chunks.
   */
  hasCachedChunks(): boolean {
    return this.allReceivedChunks.length > 0;
  }
  
  /**
   * Replay from cached chunks.
   * Resets playback state and plays all cached chunks.
   */
  async replayFromCache(): Promise<void> {
    if (this.allReceivedChunks.length === 0) {
      console.log('[AudioStreamPlayer] No cached chunks to replay');
      return;
    }
    
    console.log('[AudioStreamPlayer] Replaying from cache:', this.allReceivedChunks.length, 'chunks');
    
    // Reset playback state but keep cached chunks
    this.isStopped = false;
    this.isPlaying = false;
    this.chunkQueue = [];
    this.scheduledEndTime = 0;
    this.chunksPlayed = 0;
    
    // Reset pitch processor for fresh replay
    if (this.pitchProcessor) {
      this.pitchProcessor.reset();
    }
    
    // Re-initialize audio context if needed
    if (!this.audioContext || this.audioContext.state === 'closed') {
      await this.initialize();
    }
    
    // Add all cached chunks to queue
    for (const chunk of this.allReceivedChunks) {
      this.chunkQueue.push(chunk);
    }
    
    // Start playback
    this.startPlayback();
  }
  
  /**
   * Check if currently playing.
   */
  get playing(): boolean {
    return this.isPlaying;
  }
  
  /**
   * Get number of chunks received.
   */
  get received(): number {
    return this.chunksReceived;
  }
  
  /**
   * Get number of chunks played.
   */
  get played(): number {
    return this.chunksPlayed;
  }
  
  /**
   * Start playback from buffered chunks.
   */
  private startPlayback(): void {
    if (!this.audioContext || !this.gainNode || this.isPlaying) {
      return;
    }
    
    console.log('[AudioStreamPlayer] Starting playback, chunks buffered:', this.chunkQueue.length);
    
    this.isPlaying = true;
    
    // Add a small pre-roll delay (100ms) to ensure the audio context is fully ready
    // This prevents the first few samples from being cut off
    const PRE_ROLL_DELAY = 0.1; // 100ms
    this.scheduledEndTime = this.audioContext.currentTime + PRE_ROLL_DELAY;
    
    this.onPlaybackStart?.();
    
    console.log('[AudioStreamPlayer] startPlayback scheduledEndTime set to', this.scheduledEndTime.toFixed(4));
    this.processQueue();
  }
  
  /**
   * Process queued chunks and schedule them for playback.
   */
  private processQueue(): void {
    if (!this.audioContext || !this.gainNode || this.isStopped) {
      return;
    }
    
    while (this.chunkQueue.length > 0) {
      const chunk = this.chunkQueue.shift()!;
      
      try {
        const audioBuffer = this.decodeChunk(chunk);
        console.log('[AudioStreamPlayer] processQueue chunk', chunk.index, 'decoded samples:', audioBuffer.length, 'duration:', audioBuffer.duration.toFixed(4));
        this.scheduleBuffer(audioBuffer);
        this.chunksPlayed++;
      } catch (error) {
        console.error('[AudioStreamPlayer] Failed to process chunk:', chunk.index, error);
        this.onError?.(error as Error);
      }
    }
  }
  
  /**
   * Decode a base64 PCM chunk to AudioBuffer.
   * Applies pitch-preserving time-stretch if playbackRate != 1.0.
   */
  private decodeChunk(chunk: AudioChunk): AudioBuffer {
    if (!this.audioContext) {
      throw new Error('AudioContext not initialized');
    }
    
    // Decode base64 to bytes
    const binaryString = atob(chunk.data);
    const bytes = new Uint8Array(binaryString.length);
    for (let i = 0; i < binaryString.length; i++) {
      bytes[i] = binaryString.charCodeAt(i);
    }
    
    // Convert 16-bit PCM to Float32
    // Gemini outputs signed 16-bit little-endian PCM
    const samples = bytes.length / 2;
    let float32Data = new Float32Array(samples);
    const dataView = new DataView(bytes.buffer);
    
    for (let i = 0; i < samples; i++) {
      // Read signed 16-bit little-endian
      const int16 = dataView.getInt16(i * 2, true);
      // Convert to float (-1.0 to 1.0)
      float32Data[i] = int16 / 32768.0;
    }
    
    // Apply pitch-preserving time-stretch if processor is active
    if (this.pitchProcessor) {
      float32Data = this.pitchProcessor.process(float32Data);
      
      // If no output yet (processor buffering), return empty buffer
      if (float32Data.length === 0) {
        console.log('[AudioStreamPlayer] Pitch processor buffered, no output yet (chunk', chunk.index, ')');
        const emptyBuffer = this.audioContext.createBuffer(
          AudioStreamPlayer.CHANNELS,
          1, // Minimum 1 sample
          this.sampleRate
        );
        return emptyBuffer;
      }
    }
    
    // Create AudioBuffer with processed samples
    const audioBuffer = this.audioContext.createBuffer(
      AudioStreamPlayer.CHANNELS,
      float32Data.length,
      this.sampleRate
    );
    
    audioBuffer.getChannelData(0).set(float32Data);
    
    if (chunk.index < 3 || float32Data.length === 0) {
      console.log('[AudioStreamPlayer] decodeChunk out samples:', float32Data.length, 'chunk:', chunk.index);
    }
    
    return audioBuffer;
  }
  
  /**
   * Schedule an AudioBuffer for playback.
   * Note: We do NOT apply playbackRate here because we use pitch-preserving
   * time-stretch in decodeChunk instead (to avoid chipmunk effect).
   */
  private scheduleBuffer(buffer: AudioBuffer): void {
    if (!this.audioContext || !this.gainNode) {
      return;
    }
    
    // Skip empty/minimal buffers (can happen when processor is buffering)
    if (buffer.length <= 1) {
      console.log('[AudioStreamPlayer] scheduleBuffer skipped empty buffer');
      return;
    }
    
    const source = this.audioContext.createBufferSource();
    source.buffer = buffer;
    
    // No playbackRate adjustment - we use pitch-preserving time-stretch instead
    // source.playbackRate.value = this.playbackRate;
    
    source.connect(this.gainNode);
    
    // Calculate when to start this buffer
    const currentTime = this.audioContext.currentTime;
    const startTime = Math.max(currentTime, this.scheduledEndTime);
    
    // Schedule the buffer
    source.start(startTime);
    
    // Update scheduled end time (no playbackRate adjustment needed - already time-stretched)
    this.scheduledEndTime = startTime + buffer.duration;
    
    // Track when playback ends (for the last buffer)
    source.onended = () => {
      // Check if this was the last scheduled buffer and queue is empty
      if (this.audioContext && 
          this.chunkQueue.length === 0 && 
          this.audioContext.currentTime >= this.scheduledEndTime - 0.01) {
        this.handlePlaybackComplete();
      }
    };
  }
  
  /**
   * Handle playback completion.
   */
  private handlePlaybackComplete(): void {
    if (!this.isPlaying) {
      return;
    }
    
    console.log('[AudioStreamPlayer] Playback complete, chunks played:', this.chunksPlayed);
    this.isPlaying = false;
    this.onPlaybackEnd?.();
  }
}

