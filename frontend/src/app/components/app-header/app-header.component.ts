import { Component, signal, WritableSignal, inject } from '@angular/core';
import { ButtonModule } from 'primeng/button';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { StickyHeaderDirective } from '../../shared/directives/sticky-header.directive';
import { Drawer } from 'primeng/drawer';
import { Dialog } from 'primeng/dialog';
import { Menu } from 'primeng/menu';
import { MenuItem } from 'primeng/api';
import { Select } from 'primeng/select';
import { InputSwitch } from 'primeng/inputswitch';
import { Textarea } from 'primeng/textarea';
import { Slider } from 'primeng/slider';
import { TtsSettingsService as TtsSettingsServiceStatic } from '../../services/tts-settings.service';
import { ChatService } from '../../api/chat.service';
import { AuthService } from '../../services/auth.service';
import { Router } from '@angular/router';
import { RouteNames } from '../../shared/const/route-names';
import { SessionStorageService } from '../../services/session-storage.service';
import { sessionStorageKeys } from '../../shared/const/session-storage-keys';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { SavedGamesService } from '../../services/saved-games.service';
import { TtsSettingsService, TtsVoice } from '../../services/tts-settings.service';
import { ThemeSettingsService } from '../../services/theme-settings.service';
import { RollVisibilityService, RollVisibility, RollVisibilityOption } from '../../services/roll-visibility.service';
import { VoiceSamplesService } from '../../services/voice-samples.service';

const BACK_BUTTON_ROUTE_PREFIXES = [
  `/${RouteNames.campaign}`,
  `/${RouteNames.selectCharacter}`,
  `/${RouteNames.sessionZeroQuiz}`,
  `/${RouteNames.sessionZeroChat}`,
  '/session-zero', // covers /session-zero/play/:campaignId
  `/${RouteNames.newCharacter}`,
  `/${RouteNames.createScript}`
];

@Component({
  selector: 'app-header',
  standalone: true,
  imports: [CommonModule, FormsModule, ButtonModule, StickyHeaderDirective, Drawer, Menu, Dialog, Select, InputSwitch, Textarea, Slider],
  templateUrl: './app-header.component.html',
  styleUrls: ['./app-header.component.scss']
})
export class AppHeaderComponent {
  private chatService = inject(ChatService);
  private authService = inject(AuthService);
  private router = inject(Router);
  private sessionStorageService = inject(SessionStorageService);
  private playerState = inject(PlayerCardStateService);
  private savedGames = inject(SavedGamesService);
  ttsSettings = inject(TtsSettingsService);
  themeSettings = inject(ThemeSettingsService);
  rollVisibilityService = inject(RollVisibilityService);
  voiceSamples = inject(VoiceSamplesService);

  isSidebarVisible: boolean = false;
  activeSection: WritableSignal<string> = signal('HOME');
  usageOpen: boolean = false;
  persistentOpen: boolean = false;
  ttsSettingsOpen: boolean = false;
  settingsOpen: boolean = false;
  usage = signal<{ tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; narrative?: { tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; }, editor?: { tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; }, summary?: { tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; } } | null>(null);
  meta = signal<{ ttlSeconds: number; inputUsdPerMillion: number; outputUsdPerMillion: number; explicitCacheIngestUsdPerMillion: number; explicitCacheStorageUsdPerMillionPerHour: number; } | null>(null);
  persistent = signal<{ periodKey: string; totals: any; byAgent: Record<string, any>; rates: any; ttlSeconds: number; } | null>(null);

  userMenuItems: MenuItem[] = [
    {
      label: 'Settings',
      icon: 'pi pi-cog',
      command: () => this.openSettings()
    },
    {
      label: 'TTS Settings',
      icon: 'pi pi-volume-up',
      command: () => this.openTtsSettings()
    },
    {
      separator: true
    },
    {
      label: 'Logout',
      icon: 'pi pi-sign-out',
      command: () => this.logout()
    }
  ];

  // TTS voice options for dropdown (sorted alphabetically)
  ttsVoiceOptions: TtsVoice[] = [...this.ttsSettings.getVoices()].sort((a, b) => a.name.localeCompare(b.name));
  
  // Local bound values for the dialog (two-way binding)
  ttsEnabled = this.ttsSettings.isEnabled();
  ttsVoice = this.ttsSettings.getVoice();
  ttsPrompt = this.ttsSettings.getPrompt();
  ttsSpeed = this.ttsSettings.getSpeed();
  ttsAutoplay = this.ttsSettings.isAutoplay();
  
  // Speed slider constraints
  readonly minSpeed = TtsSettingsServiceStatic.MIN_SPEED;
  readonly maxSpeed = TtsSettingsServiceStatic.MAX_SPEED;
  readonly speedStep = 0.1;

  get currentUsername(): string {
    return this.authService.getCurrentUser()?.username || 'User';
  }

  toggleMenu(): void {
    this.isSidebarVisible = !this.isSidebarVisible;
  }

  selectSection(section: string, $event: MouseEvent): void {
    this.activeSection.set(section);
    $event.preventDefault();
  }

  toggleProfile(event: Event, menu: Menu) {
    menu.toggle(event);
  }

  logout(): void {
    this.authService.logout();
  }

  openTtsSettings(): void {
    // Load current settings into local variables
    this.ttsEnabled = this.ttsSettings.isEnabled();
    this.ttsVoice = this.ttsSettings.getVoice();
    this.ttsPrompt = this.ttsSettings.getPrompt();
    this.ttsSpeed = this.ttsSettings.getSpeed();
    this.ttsAutoplay = this.ttsSettings.isAutoplay();
    this.ttsSettingsOpen = true;
    // Load voice samples for play buttons
    if (this.voiceSamples.voiceSamples().length === 0) {
      this.voiceSamples.listVoiceSamples().subscribe();
    }
  }

  playVoiceSample(voiceName: string, event: Event): void {
    event.stopPropagation();
    event.preventDefault();
    if (this.voiceSamples.isPlaying(voiceName)) {
      this.voiceSamples.stopPlayback();
    } else {
      this.voiceSamples.playSample(voiceName);
    }
  }

  hasVoiceSample(voiceName: string): boolean {
    return this.voiceSamples.hasSample(voiceName);
  }

  isVoicePlaying(voiceName: string): boolean {
    return this.voiceSamples.isPlaying(voiceName);
  }

  saveTtsSettings(): void {
    this.ttsSettings.updateSettings({
      enabled: this.ttsEnabled,
      voice: this.ttsVoice,
      prompt: this.ttsPrompt,
      speed: this.ttsSpeed,
      autoplay: this.ttsAutoplay
    });
    this.ttsSettingsOpen = false;
  }

  resetTtsSettings(): void {
    this.ttsSettings.resetToDefaults();
    this.ttsEnabled = this.ttsSettings.isEnabled();
    this.ttsVoice = this.ttsSettings.getVoice();
    this.ttsPrompt = this.ttsSettings.getPrompt();
    this.ttsSpeed = this.ttsSettings.getSpeed();
    this.ttsAutoplay = this.ttsSettings.isAutoplay();
  }

  openSettings(): void {
    this.settingsOpen = true;
  }

  get isDarkMode(): boolean {
    return this.themeSettings.isDarkMode();
  }

  set isDarkMode(value: boolean) {
    this.themeSettings.setMode(value ? 'dark' : 'light');
  }

  // Roll visibility settings
  rollVisibilityOptions: RollVisibilityOption[] = this.rollVisibilityService.options;
  rollVisibilityExpanded = false;

  get rollVisibility(): RollVisibility {
    return this.rollVisibilityService.getVisibility();
  }

  set rollVisibility(value: RollVisibility) {
    this.rollVisibilityService.setVisibility(value);
  }

  get rollVisibilityLabel(): string {
    const opt = this.rollVisibilityOptions.find(o => o.value === this.rollVisibility);
    return opt?.label || 'Select';
  }

  toggleRollVisibilityExpanded(): void {
    this.rollVisibilityExpanded = !this.rollVisibilityExpanded;
  }

  toggleUsagePanel() {
    this.usageOpen = !this.usageOpen;
    if (this.usageOpen) {
      this.refreshUsage();
      this.chatService.getUsageMeta().subscribe(m => this.meta.set(m));
    }
  }

  openPersistentUsage() {
    this.persistentOpen = true;
    this.chatService.getPersistentUsage().subscribe(data => this.persistent.set(data));
  }

  refreshUsage() {
    this.chatService.getUsage().subscribe(u => this.usage.set(u as any));
  }

  resetUsage() {
    this.chatService.resetUsage().subscribe(() => this.refreshUsage());
  }

  // ===== Cost estimator (Gemini paid tier) =====
  private static readonly INPUT_RATE_PER_MILLION_FALLBACK = 0.30; // fallback
  private static readonly OUTPUT_RATE_PER_MILLION_FALLBACK = 2.50; // fallback
  private static readonly EXPLICIT_CACHE_RATE_PER_MILLION_FALLBACK = 0.075; // fallback
  private static readonly EXPLICIT_CACHE_STORAGE_RATE_PER_MILLION_PER_HOUR_FALLBACK = 1.00; // fallback

  private cost(tokens: number, ratePerMillion: number): number {
    if (!tokens || tokens <= 0) return 0;
    return (tokens / 1_000_000) * ratePerMillion;
  }

  inputCost(): number {
    const u = this.usage();
    const m = this.meta();
    const rate = m?.inputUsdPerMillion ?? AppHeaderComponent.INPUT_RATE_PER_MILLION_FALLBACK;
    return this.cost(u?.tokensSentWithoutCache ?? 0, rate);
  }

  outputCost(): number {
    const u = this.usage();
    const m = this.meta();
    const rate = m?.outputUsdPerMillion ?? AppHeaderComponent.OUTPUT_RATE_PER_MILLION_FALLBACK;
    return this.cost(u?.modelOutputTokens ?? 0, rate);
  }

  explicitCacheCost(): number {
    const u = this.usage();
    const m = this.meta();
    const rate = m?.explicitCacheIngestUsdPerMillion ?? AppHeaderComponent.EXPLICIT_CACHE_RATE_PER_MILLION_FALLBACK;
    return this.cost(u?.tokensCachedExplicit ?? 0, rate);
  }

  explicitCacheStorageCost(): number {
    const u = this.usage();
    const m = this.meta();
    const perHour = m?.explicitCacheStorageUsdPerMillionPerHour ?? AppHeaderComponent.EXPLICIT_CACHE_STORAGE_RATE_PER_MILLION_PER_HOUR_FALLBACK;
    const ttlSeconds = m?.ttlSeconds ?? 3 * 60 * 60;
    const hours = ttlSeconds / 3600;
    return this.cost((u?.tokensCachedExplicit ?? 0), perHour * hours);
  }

  totalCost(): number {
    return this.inputCost() + this.outputCost() + this.explicitCacheCost() + this.explicitCacheStorageCost();
  }

  showBackToMainMenu(): boolean {
    try {
      const current = this.router.url || '';
      return BACK_BUTTON_ROUTE_PREFIXES.some(prefix => this.urlMatchesPrefix(current, prefix));
    } catch {
      return false;
    }
  }

  private urlMatchesPrefix(url: string, prefix: string): boolean {
    if (!url || !prefix) return false;
    const normalized = prefix.endsWith('/') ? prefix.slice(0, -1) : prefix;
    if (url === normalized) return true;
    return url.startsWith(`${normalized}/`) || url.startsWith(`${normalized}?`);
  }

  goBackToMainMenu(): void {
    this.clearClientGameState();
    try {
      void this.router.navigate([RouteNames.startJourney]);
    } catch {}
  }

  private clearClientGameState(): void {
    try { this.playerState.resetLocalSnapshots(); } catch {}
    const sessionKeys = [
      sessionStorageKeys.MESSAGES_HISTORY,
      sessionStorageKeys.SESSION0_HISTORY,
      sessionStorageKeys.SESSION0_QUIZ_BLOCK
    ];
    sessionKeys.forEach(key => {
      try { this.sessionStorageService.removeItem(key); } catch {}
    });
    try { this.savedGames.setActiveSaveId(null); } catch {}
    try {
      if (typeof localStorage !== 'undefined') {
        sessionKeys.forEach(key => localStorage.removeItem(key as any));
      }
    } catch {}
  }
}
