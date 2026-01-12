import { Injectable, signal, computed } from '@angular/core';

export interface TtsVoice {
  name: string;
  description: string;
}

export interface TtsSettings {
  enabled: boolean;
  voice: string;
  prompt: string;
  speed: number;
  autoplay: boolean;
}

@Injectable({ providedIn: 'root' })
export class TtsSettingsService {
  private readonly STORAGE_KEY = 'TTS_SETTINGS';
  
  // Default values
  static readonly DEFAULT_VOICE = 'Algenib';
  static readonly DEFAULT_PROMPT = 'Speak as a dungeon master narrating an adventure';
  static readonly DEFAULT_ENABLED = true;
  static readonly DEFAULT_SPEED = 1.0;
  static readonly DEFAULT_AUTOPLAY = false;
  static readonly MIN_SPEED = 0.5;
  static readonly MAX_SPEED = 1.5; // Capped at 1.5x for better quality/stability

  // Available voices - matches backend TextToSpeechService.getAvailableVoices()
  static readonly AVAILABLE_VOICES: TtsVoice[] = [
    { name: 'Aoede', description: 'Warm, engaging - great for storytelling' },
    { name: 'Charon', description: 'Deep, authoritative - dramatic narration' },
    { name: 'Fenrir', description: 'Bold, dramatic - epic moments' },
    { name: 'Kore', description: 'Clear, neutral - versatile default' },
    { name: 'Leda', description: 'Soft, gentle - calm descriptions' },
    { name: 'Orus', description: 'Rich, resonant - commanding presence' },
    { name: 'Puck', description: 'Playful, light - whimsical scenes' },
    { name: 'Zephyr', description: 'Airy, mysterious - ethereal tone' },
    { name: 'Callirrhoe', description: 'Flowing, melodic - poetic narration' },
    { name: 'Autonoe', description: 'Bright, clear - lively conversations' },
    { name: 'Enceladus', description: 'Powerful, deep - imposing characters' },
    { name: 'Iapetus', description: 'Grave, serious - dark themes' },
    { name: 'Umbriel', description: 'Shadowy, hushed - suspenseful moments' },
    { name: 'Algenib', description: 'Gravelly, lower pitch - deep narration' },
    { name: 'Algieba', description: 'Warm, friendly - welcoming tone' },
    { name: 'Despina', description: 'Quick, energetic - action sequences' },
    { name: 'Erinome', description: 'Mysterious, alluring - intrigue' },
    { name: 'Gacrux', description: 'Steady, reliable - exposition' },
    { name: 'Hydra', description: 'Serpentine, sinister - villains' },
    { name: 'Laomedeia', description: 'Noble, dignified - royalty' },
    { name: 'Pulcherrima', description: 'Beautiful, elegant - refined speech' },
    { name: 'Achird', description: 'Crisp, precise - formal announcements' },
    { name: 'Zubenelgenubi', description: 'Exotic, unique - otherworldly beings' },
    { name: 'Vindemiatrix', description: 'Aged, wise - elder characters' },
    { name: 'Sadachbia', description: 'Hopeful, uplifting - triumphant moments' },
    { name: 'Sadaltager', description: 'Melancholic, wistful - emotional scenes' },
    { name: 'Sulafat', description: 'Fiery, passionate - intense dialogue' },
    { name: 'Schedar', description: 'Regal, commanding - authority figures' },
    { name: 'Alnilam', description: 'Celestial, grand - cosmic themes' },
    { name: 'Rasalas', description: 'Gruff, rugged - battle-hardened warriors' },
    { name: 'Achernar', description: 'Swift, urgent - time-sensitive narration' }
  ];

  // State signals
  private readonly enabledState = signal(TtsSettingsService.DEFAULT_ENABLED);
  private readonly voiceState = signal(TtsSettingsService.DEFAULT_VOICE);
  private readonly promptState = signal(TtsSettingsService.DEFAULT_PROMPT);
  private readonly speedState = signal(TtsSettingsService.DEFAULT_SPEED);
  private readonly autoplayState = signal(TtsSettingsService.DEFAULT_AUTOPLAY);

  // Public readonly signals
  readonly enabled = this.enabledState.asReadonly();
  readonly voice = this.voiceState.asReadonly();
  readonly prompt = this.promptState.asReadonly();
  readonly speed = this.speedState.asReadonly();
  readonly autoplay = this.autoplayState.asReadonly();

  // Computed settings object
  readonly settings = computed<TtsSettings>(() => ({
    enabled: this.enabledState(),
    voice: this.voiceState(),
    prompt: this.promptState(),
    speed: this.speedState(),
    autoplay: this.autoplayState()
  }));

  constructor() {
    this.loadFromStorage();
  }

  getVoices(): TtsVoice[] {
    return TtsSettingsService.AVAILABLE_VOICES;
  }

  isEnabled(): boolean {
    return this.enabledState();
  }

  getVoice(): string {
    return this.voiceState();
  }

  getPrompt(): string {
    return this.promptState();
  }

  getSpeed(): number {
    return this.speedState();
  }

  isAutoplay(): boolean {
    return this.autoplayState();
  }

  setEnabled(enabled: boolean): void {
    this.enabledState.set(enabled);
    this.saveToStorage();
  }

  setVoice(voice: string): void {
    // Validate voice name
    const valid = TtsSettingsService.AVAILABLE_VOICES.some(v => v.name === voice);
    if (valid) {
      this.voiceState.set(voice);
      this.saveToStorage();
    }
  }

  setPrompt(prompt: string): void {
    // Clamp prompt length
    const clamped = prompt?.slice(0, 500) || '';
    this.promptState.set(clamped);
    this.saveToStorage();
  }

  setSpeed(speed: number): void {
    // Clamp speed to valid range
    const clamped = Math.max(TtsSettingsService.MIN_SPEED, Math.min(TtsSettingsService.MAX_SPEED, speed));
    this.speedState.set(clamped);
    this.saveToStorage();
  }

  setAutoplay(autoplay: boolean): void {
    this.autoplayState.set(autoplay);
    this.saveToStorage();
  }

  updateSettings(settings: Partial<TtsSettings>): void {
    if (settings.enabled !== undefined) {
      this.enabledState.set(settings.enabled);
    }
    if (settings.voice !== undefined) {
      const valid = TtsSettingsService.AVAILABLE_VOICES.some(v => v.name === settings.voice);
      if (valid) {
        this.voiceState.set(settings.voice);
      }
    }
    if (settings.prompt !== undefined) {
      this.promptState.set(settings.prompt?.slice(0, 500) || '');
    }
    if (settings.speed !== undefined) {
      const clamped = Math.max(TtsSettingsService.MIN_SPEED, Math.min(TtsSettingsService.MAX_SPEED, settings.speed));
      this.speedState.set(clamped);
    }
    if (settings.autoplay !== undefined) {
      this.autoplayState.set(settings.autoplay);
    }
    this.saveToStorage();
  }

  resetToDefaults(): void {
    this.enabledState.set(TtsSettingsService.DEFAULT_ENABLED);
    this.voiceState.set(TtsSettingsService.DEFAULT_VOICE);
    this.promptState.set(TtsSettingsService.DEFAULT_PROMPT);
    this.speedState.set(TtsSettingsService.DEFAULT_SPEED);
    this.autoplayState.set(TtsSettingsService.DEFAULT_AUTOPLAY);
    this.saveToStorage();
  }

  private loadFromStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;
      
      const stored = localStorage.getItem(this.STORAGE_KEY);
      if (!stored) return;

      const settings: TtsSettings = JSON.parse(stored);
      
      if (typeof settings.enabled === 'boolean') {
        this.enabledState.set(settings.enabled);
      }
      if (settings.voice && TtsSettingsService.AVAILABLE_VOICES.some(v => v.name === settings.voice)) {
        this.voiceState.set(settings.voice);
      }
      if (typeof settings.prompt === 'string') {
        this.promptState.set(settings.prompt.slice(0, 500));
      }
      if (typeof settings.speed === 'number') {
        const clamped = Math.max(TtsSettingsService.MIN_SPEED, Math.min(TtsSettingsService.MAX_SPEED, settings.speed));
        this.speedState.set(clamped);
      }
      if (typeof settings.autoplay === 'boolean') {
        this.autoplayState.set(settings.autoplay);
      }
    } catch (e) {
      console.warn('[TtsSettings] Failed to load settings from storage:', e);
    }
  }

  private saveToStorage(): void {
    try {
      if (typeof localStorage === 'undefined') return;
      
      const settings: TtsSettings = {
        enabled: this.enabledState(),
        voice: this.voiceState(),
        prompt: this.promptState(),
        speed: this.speedState(),
        autoplay: this.autoplayState()
      };
      localStorage.setItem(this.STORAGE_KEY, JSON.stringify(settings));
    } catch (e) {
      console.warn('[TtsSettings] Failed to save settings to storage:', e);
    }
  }
}

