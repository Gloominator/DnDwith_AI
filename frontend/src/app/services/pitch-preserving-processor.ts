/**
 * PitchPreservingProcessor - Time-stretch audio without changing pitch
 * 
 * Uses WSOLA (Waveform Similarity Overlap-Add) algorithm for
 * pitch-preserving time-stretching, optimized for speech.
 * 
 * Designed for real-time streaming: processes small chunks as they arrive.
 */

export interface ProcessorConfig {
  sampleRate?: number;       // Input sample rate (default: 24000)
  channels?: number;         // Number of channels (default: 1 mono)
  tempo?: number;            // Playback tempo (1.0 = normal, 2.0 = 2x faster)
}

/**
 * Simple WSOLA-based time stretcher for real-time audio processing.
 * Preserves pitch while changing tempo.
 */
export class PitchPreservingProcessor {
  private sampleRate: number;
  private channels: number;
  private tempo: number;
  
  // WSOLA parameters (optimized for speech at 24kHz)
  private readonly sequenceMs = 30;      // Sequence length in ms
  private readonly seekWindowMs = 15;    // Search window for best overlap
  private readonly overlapMs = 8;        // Overlap length in ms
  
  // Derived sizes in samples
  private sequenceLength: number;
  private seekWindowLength: number;
  private overlapLength: number;
  
  // Internal buffers
  private inputBuffer: Float32Array;
  private inputBufferFill: number = 0;
  private outputBuffer: Float32Array;
  private outputBufferFill: number = 0;
  private overlapBuffer: Float32Array;
  private hasOverlap: boolean = false;
  
  // Processing state
  private inputOffset: number = 0;
  
  constructor(config: ProcessorConfig = {}) {
    this.sampleRate = config.sampleRate ?? 24000;
    this.channels = config.channels ?? 1;
    this.tempo = config.tempo ?? 1.0;
    
    // Calculate sizes in samples
    this.sequenceLength = Math.floor(this.sampleRate * this.sequenceMs / 1000);
    this.seekWindowLength = Math.floor(this.sampleRate * this.seekWindowMs / 1000);
    this.overlapLength = Math.floor(this.sampleRate * this.overlapMs / 1000);
    
    // Initialize buffers
    // Input buffer needs to hold at least 2 sequences + seek window
    const inputBufferSize = (this.sequenceLength * 3 + this.seekWindowLength) * this.channels;
    this.inputBuffer = new Float32Array(inputBufferSize);
    
    // Output buffer for accumulated output
    const outputBufferSize = this.sequenceLength * 4 * this.channels;
    this.outputBuffer = new Float32Array(outputBufferSize);
    
    // Overlap buffer for crossfade between sequences
    this.overlapBuffer = new Float32Array(this.overlapLength * this.channels);
    
    console.log('[PitchProcessor] Initialized WSOLA: tempo=', this.tempo, 
                'seqLen=', this.sequenceLength, 'overlap=', this.overlapLength);
  }
  
  /**
   * Set the playback tempo.
   */
  setTempo(tempo: number): void {
    this.tempo = Math.max(0.5, Math.min(2.0, tempo));
  }
  
  /**
   * Get current tempo setting.
   */
  getTempo(): number {
    return this.tempo;
  }
  
  /**
   * Process a chunk of Float32 audio samples.
   */
  process(inputSamples: Float32Array): Float32Array {
    if (inputSamples.length === 0 || Math.abs(this.tempo - 1.0) < 0.01) {
      // No tempo change needed, pass through
      return inputSamples;
    }
    
    // Add input samples to buffer
    this.addToInputBuffer(inputSamples);
    
    // Process using WSOLA
    this.outputBufferFill = 0;
    this.processWsola();
    
    // Return output
    if (this.outputBufferFill === 0) {
      return new Float32Array(0);
    }
    
    const result = new Float32Array(this.outputBufferFill);
    result.set(this.outputBuffer.subarray(0, this.outputBufferFill));
    return result;
  }
  
  /**
   * Add samples to input buffer, managing overflow.
   */
  private addToInputBuffer(samples: Float32Array): void {
    // Shift existing data if needed to make room
    const spaceNeeded = samples.length;
    const spaceAvailable = this.inputBuffer.length - this.inputBufferFill;
    
    if (spaceNeeded > spaceAvailable) {
      // Shift data: keep only from inputOffset onwards
      const keepFrom = Math.min(this.inputOffset, this.inputBufferFill);
      if (keepFrom > 0) {
        const remaining = this.inputBufferFill - keepFrom;
        this.inputBuffer.copyWithin(0, keepFrom, this.inputBufferFill);
        this.inputBufferFill = remaining;
        this.inputOffset -= keepFrom;
        if (this.inputOffset < 0) this.inputOffset = 0;
      }
    }
    
    // Add new samples
    const copyAmount = Math.min(samples.length, this.inputBuffer.length - this.inputBufferFill);
    this.inputBuffer.set(samples.subarray(0, copyAmount), this.inputBufferFill);
    this.inputBufferFill += copyAmount;
  }
  
  /**
   * Add samples to output buffer.
   */
  private addToOutputBuffer(samples: Float32Array, offset: number, length: number): void {
    const spaceAvailable = this.outputBuffer.length - this.outputBufferFill;
    const copyAmount = Math.min(length, spaceAvailable);
    
    for (let i = 0; i < copyAmount; i++) {
      this.outputBuffer[this.outputBufferFill + i] = samples[offset + i];
    }
    this.outputBufferFill += copyAmount;
  }
  
  /**
   * WSOLA processing: extract sequences from input and overlap-add to output.
   */
  private processWsola(): void {
    const nominalSkip = Math.floor(this.sequenceLength * this.tempo);
    
    // Process while we have enough input data
    while (this.inputOffset + this.sequenceLength + this.seekWindowLength <= this.inputBufferFill) {
      // Find best offset in seek window (simplified correlation-based search)
      let bestOffset = 0;
      
      if (this.hasOverlap) {
        // Find the offset that best matches the overlap from previous sequence
        bestOffset = this.findBestOffset();
      }
      
      const readPos = this.inputOffset + bestOffset;
      
      // Apply overlap-add with previous sequence
      if (this.hasOverlap) {
        this.applyOverlapAdd(readPos);
      }
      
      // Output the middle part of the sequence (non-overlapped portion)
      const middleStart = readPos + this.overlapLength;
      const middleLength = this.sequenceLength - 2 * this.overlapLength;
      
      if (middleLength > 0) {
        this.addToOutputBuffer(this.inputBuffer, middleStart, middleLength);
      }
      
      // Save the end of this sequence for overlap with next
      const overlapStart = readPos + this.sequenceLength - this.overlapLength;
      for (let i = 0; i < this.overlapLength; i++) {
        this.overlapBuffer[i] = this.inputBuffer[overlapStart + i];
      }
      this.hasOverlap = true;
      
      // Advance input position by nominal skip (tempo-adjusted)
      this.inputOffset += nominalSkip;
    }
  }
  
  /**
   * Find the best offset in the seek window by cross-correlation with overlap buffer.
   */
  private findBestOffset(): number {
    let bestOffset = 0;
    let bestCorr = -Infinity;
    
    // Search through seek window
    for (let offset = 0; offset < this.seekWindowLength; offset++) {
      let corr = 0;
      const pos = this.inputOffset + offset;
      
      // Compute correlation with overlap buffer
      for (let i = 0; i < this.overlapLength; i += 4) { // Skip samples for speed
        if (pos + i < this.inputBufferFill) {
          corr += this.overlapBuffer[i] * this.inputBuffer[pos + i];
        }
      }
      
      if (corr > bestCorr) {
        bestCorr = corr;
        bestOffset = offset;
      }
    }
    
    return bestOffset;
  }
  
  /**
   * Apply overlap-add crossfade between previous and current sequences.
   */
  private applyOverlapAdd(readPos: number): void {
    for (let i = 0; i < this.overlapLength; i++) {
      // Linear crossfade
      const fadeOut = 1.0 - i / this.overlapLength;
      const fadeIn = i / this.overlapLength;
      
      if (readPos + i < this.inputBufferFill) {
        const blended = this.overlapBuffer[i] * fadeOut + this.inputBuffer[readPos + i] * fadeIn;
        this.addToOutputBuffer(new Float32Array([blended]), 0, 1);
      }
    }
  }
  
  /**
   * Flush any remaining samples from internal buffers.
   */
  flush(): Float32Array {
    // Output any remaining overlap buffer
    if (this.hasOverlap) {
      const result = new Float32Array(this.overlapLength);
      result.set(this.overlapBuffer.subarray(0, this.overlapLength));
      this.hasOverlap = false;
      return result;
    }
    return new Float32Array(0);
  }
  
  /**
   * Reset the processor state for a new audio stream.
   */
  reset(): void {
    this.inputBufferFill = 0;
    this.outputBufferFill = 0;
    this.inputOffset = 0;
    this.hasOverlap = false;
    this.inputBuffer.fill(0);
    this.outputBuffer.fill(0);
    this.overlapBuffer.fill(0);
  }
  
  /**
   * Check if tempo adjustment is effectively doing anything.
   */
  isActive(): boolean {
    return Math.abs(this.tempo - 1.0) > 0.01;
  }
}
