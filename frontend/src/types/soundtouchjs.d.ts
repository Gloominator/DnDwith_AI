declare module 'soundtouchjs' {
  /**
   * Minimal typings for SoundTouchJS used in this project.
   * We only use Stretch for tempo (time-stretch) with pitch preservation.
   */
  export class Stretch {
    constructor(useAuto?: boolean);
    /** Tempo multiplier (>1.0 faster, <1.0 slower). */
    tempo: number;
    /** Enable quick seek algorithm for lower latency. */
    quickSeek: boolean;
    /**
     * Configure processing parameters.
     * @param sampleRate sample rate (Hz)
     * @param sequenceMs sequence length in ms
     * @param seekWindowMs seek window length in ms
     * @param overlapMs overlap length in ms
     */
    setParameters(
      sampleRate: number,
      sequenceMs: number,
      seekWindowMs: number,
      overlapMs: number
    ): void;
    /** Input buffer (interleaved stereo samples). */
    readonly inputBuffer: {
      putSamples(samples: Float32Array, position: number, numSamples: number): void;
    };
    /** Output buffer after processing. */
    readonly outputBuffer: {
      frameCount: number;
      /** Extract samples from buffer. Position defaults to 0 if omitted. */
      extract(target: Float32Array, numFrames: number, position?: number): number;
    };
    /** Run the processing step. */
    process(): void;
  }
}

