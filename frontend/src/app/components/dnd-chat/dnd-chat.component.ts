import {
  AfterViewInit,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  NgZone,
  OnInit, Signal,
  signal,
  ViewChild,
  WritableSignal,
  ChangeDetectorRef,
  computed,
  effect,
  ViewEncapsulation
} from '@angular/core';
import { FormsModule, ReactiveFormsModule } from '@angular/forms';
import { CommonModule } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { delay, finalize, map, switchMap, take, tap, catchError } from 'rxjs/operators';
import { AssistantPayload, ChatMessage, ChatProgressResponse, ChatService, ChatTurnResponse } from '../../api/chat.service';
import { HttpErrorResponse } from '@angular/common/http';
import { SessionStorageService } from '../../services/session-storage.service';
import { sessionStorageKeys } from '../../shared/const/session-storage-keys';
import { PlayerCardComponent } from '../player-card/player-card.component';
import { ButtonDirective, ButtonIcon, ButtonLabel } from 'primeng/button';
// Frontend prompt constants removed: backend is authoritative for system prompts
import { Observable, of, interval, Subscription, timer } from 'rxjs';
import { PlayerCard } from '../../shared/interfaces/player-card.interface';
import { Tooltip } from 'primeng/tooltip';
import { LoadingIndicatorComponent } from '../../shared/components/loading-indicator.component';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { AdventureSummary } from '../../shared/interfaces/sammery';
import { PendingStatsService, PendingChangesState } from '../../services/pending-stats.service';
import { PlayerPreferencesService } from '../../services/player-preferences.service';
import { CatalogService } from '../../services/catalog.service';
import { AdventureSynopsisService } from '../../services/adventure-synopsis.service';
import { PlayerNotesService } from '../../services/player-notes.service';
import { PlayerStoryNotesService } from '../../services/player-story-notes.service';
import { ChatHistoryService } from '../../services/chat-history.service';
import { ConfirmPopup, ConfirmPopupModule } from 'primeng/confirmpopup';
import { ConfirmDialog } from 'primeng/confirmdialog';
import { ConfirmationService, MessageService } from 'primeng/api';
import { RollOptionsPanelComponent, RollState } from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { RollRequestBusService, RollMode } from '../../services/roll-request-bus.service';
import { skillsDictionary } from '../../shared/const/skills';
import { ActivatedRoute, Router } from '@angular/router';
import { RouteNames } from '../../shared/const/route-names';
import { CampaignResolverData } from '../../resolvers/campaign.resolver';
import { SavedGamesService } from '../../services/saved-games.service';
import { BugReportService } from '../../api/bug-report.service';
import { EffectDefinitionsService } from '../../services/effect-definitions.service';
import { ChargesService } from '../../services/charges.service';
import { PhaseTrackerService, CampaignPhase } from '../../services/phase-tracker.service';
import { ClientLogService } from '../../services/client-log.service';
import { ToastModule } from 'primeng/toast';
import { InputTextarea } from 'primeng/inputtextarea';
import { PanelModule } from 'primeng/panel';
import { InputTextModule } from 'primeng/inputtext';
import { InputNumberModule } from 'primeng/inputnumber';
import { CheckboxModule } from 'primeng/checkbox';
import { DividerModule } from 'primeng/divider';
import { TabsModule } from 'primeng/tabs';
import { AudioRecordingService } from '../../services/audio-recording.service';
import { extractFirstJsonObject, stripMarkdownJson } from '../../shared/utils/json-utils';
import { filter } from 'rxjs/operators';
import { NavigationStart } from '@angular/router';
import { TtsService } from '../../services/tts.service';
import { TtsSettingsService } from '../../services/tts-settings.service';
import { RollVisibilityService } from '../../services/roll-visibility.service';
import { ChatWebSocketService, StageFailedEvent, QueuedMessage, DiceRoll } from '../../services/chat-websocket.service';
import { MultiplayerStateService } from '../../services/multiplayer-state.service';
import { AuthService } from '../../services/auth.service';
import { PlayerListComponent } from '../multiplayer/player-list/player-list.component';
import { ReadyButtonComponent } from '../multiplayer/ready-button/ready-button.component';
import { LevelBadgeComponent } from '../../ui-kit/components/level-badge/level-badge.component';
import { HpBadgeComponent } from '../../ui-kit/components/hp-badge/hp-badge.component';
import { AcBadgeComponent } from '../../ui-kit/components/ac-badge/ac-badge.component';
import { StatBlockComponent } from '../../ui-kit/components/stat-block/stat-block.component';
import { SkillRowComponent } from '../../ui-kit/components/skill-row/skill-row.component';
import { ProficiencyLabelComponent } from '../../ui-kit/components/proficiency-label/proficiency-label.component';
import { TooltipIconComponent } from '../../ui-kit/components/tooltip-icon/tooltip-icon.component';
import { SpellbookDisplayComponent } from '../spellbook-display/spellbook-display.component';
import { Spell } from '../../shared/interfaces/spell.interface';
import { AdventureSummaryComponent } from '../campaign-sammary/adventure-summary.component';
import { TemplateRendererService } from '../../services/template-renderer.service';
import { SafeHtml } from '@angular/platform-browser';
import { InventoryItem } from '../../shared/interfaces/inventory.interface';
import { InventoryDisplayComponent } from '../inventory-display/inventory-display.component';
import { RollModePopupComponent, RollMode as UiRollMode } from '../../ui-kit/components/roll-mode-popup/roll-mode-popup.component';
import { DefensesBadgeComponent } from '../../ui-kit/components/defenses-badge/defenses-badge.component';
import { SessionIdService } from '../../services/session-id.service';
import { CampaignBindingService } from '../../services/campaign-binding.service';
import { DialogService } from 'primeng/dynamicdialog';
import { PreferencesEditorComponent } from '../player-card/preferences-editor/preferences-editor.component';
import { ResponsiveService } from '../../services/responsive.service';
import { MultiplayerSettingsComponent } from '../multiplayer/multiplayer-settings/multiplayer-settings.component';

// Pending roll message interface for rolls queued before sending
export interface PendingRoll {
  id: string;
  type: string;           // e.g., 'SKILL_CHECK_PERSUASION'
  label: string;          // e.g., 'Persuasion Check'
  description: string;    // full roll text: 'Persuasion Check: 18 (1d20+5)'
}

@Component({
  selector: 'app-dnd-chat',
  imports: [
    CommonModule,
    FormsModule,
    ReactiveFormsModule,
    PlayerCardComponent,
    ButtonDirective,
    Tooltip,
    ButtonLabel,
    ButtonIcon,
    LoadingIndicatorComponent,
    ConfirmPopup,
    ConfirmPopupModule,
    ConfirmDialog,
    RollOptionsPanelComponent,
    ToastModule,
    LevelBadgeComponent,
    HpBadgeComponent,
    AcBadgeComponent,
    StatBlockComponent,
    SkillRowComponent,
    ProficiencyLabelComponent,
    TooltipIconComponent,
    SpellbookDisplayComponent,
    AdventureSummaryComponent,
    InputTextarea,
    TabsModule,
    InventoryDisplayComponent,
    RollModePopupComponent,
    PanelModule,
    InputTextModule,
    InputNumberModule,
    CheckboxModule,
    DividerModule,
    DefensesBadgeComponent,
    MultiplayerSettingsComponent,
    PlayerListComponent,
    ReadyButtonComponent
  ],
  templateUrl: './dnd-chat.component.html',
  styleUrls: [
    '../../ui-kit/styles/ui-kit.scss',
    './dnd-chat.component.scss'
  ],
  encapsulation: ViewEncapsulation.None,
  standalone: true,
  providers: [ConfirmationService, MessageService, DialogService]
})
export class DndChatComponent implements OnInit, AfterViewInit {
  private chatService = inject(ChatService);
  private destroyRef = inject(DestroyRef);
  private zone: NgZone = inject(NgZone);
  private sessionStorageService = inject(SessionStorageService);
  private sessionIdService = inject(SessionIdService);
  private campaignBindingService = inject(CampaignBindingService);
  private pendingStats = inject(PendingStatsService);
  private cdRef: ChangeDetectorRef = inject(ChangeDetectorRef);
  private router = inject(Router);
  private phaseTracker = inject(PhaseTrackerService);
  private clientLog = inject(ClientLogService);
  private messageService = inject(MessageService);
  
  // Multiplayer state service
  multiplayerState = inject(MultiplayerStateService);
  private authService = inject(AuthService);
  
  // WebSocket reconnection state for UI feedback
  wsReconnecting = signal(false);
  wsReconnectAttempt = signal<{ attempt: number; maxAttempts: number } | null>(null);
  
  // TTS services (exposed for template binding)
  ttsService = inject(TtsService);
  ttsSettings = inject(TtsSettingsService);
  
  // Dev toggle: show old player-card UI (false = new UI only)
  showOldPlayerCard = signal(false);
  
  // Mobile responsive
  responsive = inject(ResponsiveService);
  mobileSheetOpen = signal(false);
  
  openMobileSheet() {
    this.mobileSheetOpen.set(true);
  }
  
  closeMobileSheet() {
    this.mobileSheetOpen.set(false);
  }
  
  // Computed signal for TTS state - helps Angular track changes
  ttsActiveMessageId = computed(() => {
    const id = this.ttsService.playingMessageId();
    const active = this.ttsService.isPlaying() || this.ttsService.isSynthesizing() || this.ttsService.isStreaming();
    return active ? id : null;
  });
  
  ttsIsLoading = computed(() => {
    return (this.ttsService.isSynthesizing() || this.ttsService.isStreaming()) && !this.ttsService.isPlaying();
  });
  
  // Effect to force change detection when TTS state changes
  private ttsChangeEffect = effect(() => {
    // Read all TTS signals to establish dependencies
    const activeId = this.ttsActiveMessageId();
    const loading = this.ttsIsLoading();
    console.log('[TTS UI] State changed - activeId:', activeId, 'loading:', loading);
    // Force immediate change detection
    setTimeout(() => this.cdRef.detectChanges(), 0);
  });
  
  // Roll visibility service (exposed for template binding)
  rollVisibility = inject(RollVisibilityService);

  // Services for Preferences tab
  private playerNotesService = inject(PlayerNotesService);
  private preferencesService = inject(PlayerPreferencesService);
  private synopsisService = inject(AdventureSynopsisService);
  private dialogService = inject(DialogService);

  // Expose pending state to template for the latest assistant message controls
  pending = this.pendingStats.pending$;

  acceptPending = (key: 'hp' | 'exp' | 'currency' | 'quantity') => {
    this.pendingStats.accept(key);
    // Keep attachment chip as info-only; buttons auto-hide because pending state is cleared
  };
  rejectPending = (key: 'hp' | 'exp' | 'currency' | 'quantity') => {
    this.pendingStats.reject(key);
    // Also remove the chip from the latest assistant message attachments
    try {
      const last = this.messages[this.messages.length - 1];
      if (last && last.role === 'assistant' && last.attachments && last.attachments.pending) {
        delete (last.attachments.pending as any)[key];
        const p = last.attachments.pending as any;
        const empty = !p?.hp && !p?.exp && !p?.currency;
        if (empty) {
          delete (last.attachments as any).pending;
          // If no logs either, drop attachments entirely
          if (!last.attachments.logs || last.attachments.logs.length === 0) {
            delete (last as any).attachments;
          }
        }
        // reflect in UI
        try { this.cdRef.detectChanges(); } catch {}
      }
    } catch {}
  };

  // Chip text helpers for persisted attachments
  getExpAttachmentText(entry: { old: number; next: number; logLine?: string } | undefined): string {
    if (!entry) return '';
    const delta = entry.next - entry.old;
    const sign = delta > 0 ? '+' : '';
    const base = `${sign}${delta} XP`;
    const log = String(entry.logLine || '').trim();
    return log ? `${base} (${log})` : base;
  }

  private ensureAssistantPayload(turn: ChatTurnResponse | null | undefined): AssistantPayload {
    if (turn?.payload && typeof turn.payload === 'object') {
      return turn.payload;
    }
    const fallback = turn?.raw?.content || '';
    return { message: fallback };
  }

  private rememberRequestSnapshot(messages: ChatMessage[], options: any, isSessionZero: boolean): void {
    try {
      const clonedMessages = JSON.parse(JSON.stringify(messages));
      const clonedOptions = options ? JSON.parse(JSON.stringify(options)) : undefined;
      this.lastUserRequestSnapshot = { messages: clonedMessages, options: clonedOptions, isSessionZero };
    } catch {
      this.lastUserRequestSnapshot = null;
    }
  }

  private updateChainStateForJob(jobId?: string | null, skipWatchers = false): void {
    const trimmed = typeof jobId === 'string' && jobId.trim().length ? jobId.trim() : null;
    this.currentJobId = trimmed;
    if (trimmed) {
      this.isChainInFlight.set(true);
      if (!this.chainProgressStage()) {
        this.chainProgressStage.set('editor');
      }
      if (!skipWatchers) {
        this.lastProgressResultSignature = null;
        this.startProgressPolling(trimmed);
        this.startWatchdog('editor');
      }
    } else {
      this.isChainInFlight.set(false);
      this.chainProgressStage.set(null);
      if (!skipWatchers) {
        this.stopProgressPolling();
        this.clearWatchdog();
      }
    }
  }

  private startWatchdog(stage: 'editor' | 'itemcreator'): void {
    this.clearWatchdog();
    this.watchdogSub = timer(120_000)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.handleWatchdogTimeout(stage));
  }

  private clearWatchdog(): void {
    if (this.watchdogSub) {
      try { this.watchdogSub.unsubscribe(); } catch {}
      this.watchdogSub = null;
    }
  }

  private handleWatchdogTimeout(stage: 'editor' | 'itemcreator'): void {
    this.watchdogSub = null;
    const detail = stage === 'editor'
      ? 'Editing your character sheet is taking longer than expected.'
      : 'Forging items is taking longer than expected.';
    this.chainError.set(detail);
    this.confirmationService.confirm({
      key: 'deleteMessageDialog',
      header: 'Still working...',
      message: `${detail} Would you like to retry or cancel?`,
      acceptLabel: 'Retry',
      rejectLabel: 'Cancel',
      accept: () => this.retryCurrentChain(),
      reject: () => this.cancelCurrentChain()
    });
  }

  private cancelCurrentChain(): void {
    if (!this.currentJobId) {
      this.finishChain('cancelled');
      return;
    }
    this.chatService.cancelChatJob(this.currentJobId)
      .pipe(take(1))
      .subscribe({
        next: () => this.finishChain('cancelled'),
        error: () => this.finishChain('cancelled')
      });
  }

  private retryCurrentChain(): void {
    if (!this.lastUserRequestSnapshot) {
      this.messageService.add({ severity: 'warn', summary: 'Nothing to retry', detail: 'No previous request is available.' });
      return;
    }
    const jobId = this.currentJobId;
    const proceed = () => {
      this.finishChain('retrying', true);
      this.resendLastRequest();
    };
    if (!jobId) {
      proceed();
      return;
    }
    this.chatService.cancelChatJob(jobId)
      .pipe(take(1))
      .subscribe({
        next: proceed,
        error: proceed
      });
  }

  private resendLastRequest(): void {
    const snapshot = this.lastUserRequestSnapshot;
    if (!snapshot) {
      return;
    }
    try {
      const clonedMessages = JSON.parse(JSON.stringify(snapshot.messages));
      const clonedOptions = snapshot.options ? JSON.parse(JSON.stringify(snapshot.options)) : undefined;
      this.rememberRequestSnapshot(clonedMessages, clonedOptions, snapshot.isSessionZero);
      this.isLoading.set(true);
      this.isNarrativeStreaming.set(true);
      this.chainError.set(null);
      const send$ = snapshot.isSessionZero
        ? this.chatService.sendSessionZero(clonedMessages, clonedOptions)
        : this.chatService.sendMessage(clonedMessages, clonedOptions);
      send$
        .pipe(
          tap(turn => this.handleAssistantTurn(turn)),
          switchMap(turn => this.resolveGenerateSummeryObservble(this.messages?.length ?? 0, turn.raw)),
          takeUntilDestroyed(this.destroyRef),
          finalize(() => {
            this.isLoading.set(false);
            this.isNarrativeStreaming.set(false);
          })
        )
        .subscribe();
    } catch (error) {
      console.error('[Retry] Failed to clone snapshot', error);
      this.messageService.add({ severity: 'error', summary: 'Retry failed', detail: 'Could not reconstruct the previous request.' });
    }
  }
  formatCopperDelta(copper: number): string {
    const sign = copper >= 0 ? '+' : '-';
    const abs = Math.abs(copper);
    const pp = Math.floor(abs / 1000);
    const gp = Math.floor((abs % 1000) / 100);
    const sp = Math.floor((abs % 100) / 10);
    const cp = abs % 10;
    const parts: string[] = [];
    if (pp) parts.push(`${pp}pp`);
    if (gp) parts.push(`${gp}gp`);
    if (sp) parts.push(`${sp}sp`);
    if (cp || parts.length === 0) parts.push(`${cp}cp`);
    return `${sign}${parts.join(' ')}`;
  }

  getCurrencyAttachmentText(entry: { old: number; next: number; logLine?: string } | undefined): string {
    if (!entry) return '';
    const delta = entry.next - entry.old;
    const base = this.formatCopperDelta(delta);
    const log = String(entry.logLine || '').trim();
    return log ? `${base} (${log})` : base;
  }
  getHpAttachmentText(entry: { old: { current: number; maximum: number; tempHP?: number }; next: { current: number; maximum: number; tempHP?: number }; logLine?: string } | undefined): string {
    if (!entry) return '';
    const currentChanged = entry.next.current !== entry.old.current;
    const maxChanged = entry.next.maximum !== entry.old.maximum;
    const tempChanged = (Number(entry.next.tempHP ?? 0) !== Number(entry.old.tempHP ?? 0));
    let base = '';
    if (tempChanged && !currentChanged && !maxChanged) {
      const oldT = Number(entry.old.tempHP ?? 0);
      const nextT = Number(entry.next.tempHP ?? 0);
      const delta = nextT - oldT;
      const sign = delta > 0 ? '+' : '';
      base = `Temp HP ${sign}${delta}`;
    } else if (currentChanged && maxChanged) {
      base = `${entry.old.current}/${entry.old.maximum} → ${entry.next.current}/${entry.next.maximum}`;
    } else if (currentChanged) {
      const delta = entry.next.current - entry.old.current;
      const sign = delta > 0 ? '+' : '';
      base = `${sign}${delta} HP`;
    } else if (maxChanged) {
      const delta = entry.next.maximum - entry.old.maximum;
      const sign = delta > 0 ? '+' : '';
      base = `Max ${sign}${delta}`;
    }
    if (!base) return '';
    const log = String((entry as any)?.logLine || '').trim();
    return log ? `${base} (${log})` : base;
  }
  private route = inject(ActivatedRoute);
  private bugReportService = inject(BugReportService);
  private resolverData: CampaignResolverData | null = null;
  messages: ChatMessage[] = [];
  userInput: string = '';
  isLoading: WritableSignal<boolean> = signal(false);

  // Pending rolls state - rolls queued before sending message
  pendingRolls: WritableSignal<PendingRoll[]> = signal([]);
  expandedRollIds: WritableSignal<Set<string>> = signal(new Set());
  hasPendingRolls = computed(() => this.pendingRolls().length > 0);

  // Roll mode popup state (for new UI skills/saves/abilities/items)
  rollModePopupVisible = false;
  rollModePopupX = 0;
  rollModePopupY = 0;
  private pendingRollRequest: 
    | { kind: 'skill' | 'save' | 'ability' | 'initiative'; key: string }
    | { kind: 'attack' | 'use'; item: InventoryItem }
    | null = null;
  
  // Edit mode state (mirrors old player-card edit mode)
  editModeActive = signal(false);

  // Audio recording state
  private audioService = inject(AudioRecordingService);
  isRecording = this.audioService.isRecording;
  isTranscribing = signal(false);
  
  // TTS autoplay state
  private autoplayTimeoutId: ReturnType<typeof setTimeout> | null = null;
  recordingTimeDisplay = computed(() => {
    const ms = this.audioService.durationMs();
    const seconds = Math.floor(ms / 1000);
    const maxSeconds = this.audioService.MAX_DURATION_MS / 1000;
    const remaining = maxSeconds - seconds;
    return remaining > 0 ? `${remaining}s` : '0s';
  });
  isNewCampaign: WritableSignal<boolean> = signal(true)
  instructions: string = '';
  playerCardStateService: PlayerCardStateService = inject(PlayerCardStateService);
  playerCard: Signal<PlayerCard | null> = this.playerCardStateService.playerCard$;
  campaignSummary: Signal<AdventureSummary | null> = this.playerCardStateService.campaignSummary$;
  armorClass = computed(() => {
    const mechanics = this.playerCardStateService.serverMechanics$();
    return mechanics?.armorClass ?? 10;
  });
  activeTab: WritableSignal<string> = signal('skills');
  activeInventoryCategory: WritableSignal<'all' | 'weapons' | 'armor' | 'consumables' | 'tools' | 'miscellaneous'> = signal('all');

  setActiveTab(tab: string): void {
    this.activeTab.set(tab);
  }

  setActiveInventoryCategory(category: 'all' | 'weapons' | 'armor' | 'consumables' | 'tools' | 'miscellaneous'): void {
    this.activeInventoryCategory.set(category);
  }

  objectKeys(obj: any): string[] {
    return Object.keys(obj || {});
  }

  // ===== Skills Tab Data =====

  proficiencyBonus = computed(() => {
    const mechanics = this.playerCardStateService.serverMechanics$();
    if (mechanics && typeof mechanics.proficiencyBonus === 'number') return mechanics.proficiencyBonus;
    const level = this.playerCard()?.level ?? 1;
    return Math.ceil(level / 4) + 1;
  });

  abilityModifiers = computed(() => {
    const mechanics = this.playerCardStateService.serverMechanics$();
    if (mechanics?.abilityModifiers) return mechanics.abilityModifiers;

    const card = this.playerCard();
    if (!card?.abilities) return { str: 0, dex: 0, con: 0, int: 0, wis: 0, cha: 0 };

    const modifiers: { [key: string]: number } = {};
    for (const key in card.abilities) {
      const value = card.abilities[key as keyof typeof card.abilities];
      modifiers[key] = Math.floor((value - 10) / 2);
    }
    return modifiers;
  });

  initiative = computed(() => {
    const mods = this.abilityModifiers();
    return mods.dex ?? 0;
  });

  speed = computed(() => {
    // TODO: implement actual speed calculation from race/items
    return 30;
  });

  spellsForDisplay = computed<Spell[]>(() => {
    const stateSpells: any = this.playerCardStateService.playerCard$()?.spells;
    if (Array.isArray(stateSpells)) return stateSpells as Spell[];
    const inputSpells: any = this.playerCard()?.spells;
    return Array.isArray(inputSpells) ? (inputSpells as Spell[]) : [];
  });

  readonly playerNotes = this.playerNotesService.notes$();
  notesLength = computed(() => (this.playerNotes()?.length || 0));

  // Preferences tab
  readonly playerPreferences = this.preferencesService.preferences$();
  readonly adventureSynopsis = this.synopsisService.synopsis$();
  preferencesTabsSelected = signal<string>('preferences');
  synopsisRevealed = signal<boolean>(false);

  // Multiplayer state
  isMultiplayer = signal<boolean>(false);
  
  getCampaignId(): number | null {
    const id = this.saves.activeSaveId();
    return id ? parseInt(id, 10) : null;
  }
  
  getCampaignName(): string {
    return this.buildSaveName();
  }
  
  onMultiplayerStatusChanged(isOpen: boolean): void {
    this.isMultiplayer.set(isOpen);
    console.log('[DndChat] Multiplayer status changed:', isOpen);

    if (isOpen) {
      const campaignId = this.getCampaignId();
      const user = this.authService.getCurrentUser();
      if (campaignId && user) {
        this.multiplayerState.initializeGame(campaignId, user.userId, true);
        this.wsService.connect(campaignId);
        console.log('[DndChat] Host multiplayer initialized, gameId:', campaignId, 'userId:', user.userId);
      }
    } else {
      this.multiplayerState.clearGame();
      this.wsService.connect();
      console.log('[DndChat] Multiplayer disabled, cleared state');
    }
  }

  getSkillBonus(skillName: string, abilityStat: string): number {
    const card = this.playerCard();
    if (!card) return 0;

    const skillKey = skillName.toLowerCase().replace(/\s+/g, '_') as keyof typeof card.skills;
    const skill = card.skills?.[skillKey];
    const mods = this.abilityModifiers();
    const abilityMod = mods[abilityStat] ?? 0;
    const prof = this.proficiencyBonus();

    let bonus = abilityMod;
    if (skill?.proficient) bonus += prof;
    if (skill?.doubleprof) bonus += prof;

    return bonus;
  }

  getProficiencyState(skillName: string): 'default' | 'proficiency' | 'expertise' {
    const card = this.playerCard();
    if (!card) return 'default';

    const skillKey = skillName.toLowerCase().replace(/\s+/g, '_') as keyof typeof card.skills;
    const skill = card.skills?.[skillKey];

    if (skill?.doubleprof) return 'expertise';
    if (skill?.proficient) return 'proficiency';
    return 'default';
  }

  getSaveBonus(abilityKey: string): number {
    const card = this.playerCard();
    if (!card) return 0;

    const save = card.savingThrows?.[abilityKey as keyof typeof card.savingThrows];
    const mods = this.abilityModifiers();
    const abilityMod = mods[abilityKey] ?? 0;
    const prof = this.proficiencyBonus();

    let bonus = abilityMod;
    if (save?.proficient) bonus += prof;
    if (save?.doubleprof) bonus += prof;

    return bonus;
  }

  getSaveProficiencyState(abilityKey: string): 'default' | 'proficiency' | 'expertise' {
    const card = this.playerCard();
    if (!card) return 'default';

    const save = card.savingThrows?.[abilityKey as keyof typeof card.savingThrows];

    if (save?.doubleprof) return 'expertise';
    if (save?.proficient) return 'proficiency';
    return 'default';
  }

  // ===== Backpack Tab Data =====

  currency = computed(() => {
    const card = this.playerCard();
    const totalCopper = card?.currency ?? 0;

    // Convert copper to coins
    const platinum = Math.floor(totalCopper / 1000);
    const gold = Math.floor((totalCopper % 1000) / 100);
    const silver = Math.floor((totalCopper % 100) / 10);
    const copper = totalCopper % 10;

    return { platinum, gold, silver, copper };
  });

  groupedInventory = computed(() => {
    const card = this.playerCard();
    if (!card?.loot) return {};

    const groups: { [key: string]: any[] } = {};

    card.loot.forEach((item: any) => {
      let category = 'Miscellaneous';

      switch (item.type) {
        case 'WEAPON':
          category = 'Weapons';
          break;
        case 'ARMOR':
        case 'SHIELD':
          category = 'Armor';
          break;
        case 'CONSUMABLE':
          category = 'Consumables';
          break;
        case 'MISC_ITEM':
          // Check if it's a tool
          if (item.name?.toLowerCase().includes('tools') || item.name?.toLowerCase().includes('kit')) {
            category = 'Tools';
          } else {
            category = 'Miscellaneous';
          }
          break;
        case 'ACCESSORY':
        case 'AMMUNITION':
        case 'OTHER':
          category = 'Miscellaneous';
          break;
      }

      if (!groups[category]) {
        groups[category] = [];
      }

      groups[category].push(item);
    });

    return groups;
  });

  getFilteredInventory() {
    const allInventory = this.groupedInventory();

    if (this.activeInventoryCategory() === 'all') {
      return allInventory;
    }

    const categoryMap: { [key: string]: string } = {
      'weapons': 'Weapons',
      'armor': 'Armor',
      'consumables': 'Consumables',
      'tools': 'Tools',
      'miscellaneous': 'Miscellaneous'
    };

    const categoryName = categoryMap[this.activeInventoryCategory()];
    if (categoryName && allInventory[categoryName]) {
      return { [categoryName]: allInventory[categoryName] };
    }

    return {};
  }

  // ===== Inventory Equip Toggle & Template Preview =====
  private templateRenderer = inject(TemplateRendererService);

  isItemEquipped(item: InventoryItem): boolean {
    return (item as any)?.equipped !== false;
  }

  toggleEquip(item: InventoryItem): void {
    const itemId = (item as any).item_id_suggestion || (item as any).id_suggestion;
    this.playerCardStateService.toggleEquip(itemId);
  }

  shouldShowTemplatePreview(item: InventoryItem): boolean {
    if (!item?.template) return false;
    // Hide if template is empty or only contains {{name}}
    const trimmed = item.template.trim();
    if (!trimmed) return false;
    // Check if template only has {{name}} placeholder (with optional whitespace)
    const onlyNamePattern = /^\{\{\s*name\s*\}\}$/i;
    if (onlyNamePattern.test(trimmed)) return false;
    return true;
  }

  getRenderedItemTemplate(item: InventoryItem): SafeHtml {
    return this.templateRenderer.renderItemTemplate(item);
  }

  // ===== Inventory Action Buttons =====
  hasToolsEffect(item: InventoryItem): boolean {
    try {
      return Array.isArray(item?.properties?.effects) && (item.properties.effects as any[]).some(e => e?.type === 'TOOLS');
    } catch { return false; }
  }

  hasAttackAction(item: InventoryItem): boolean {
    return item?.type === 'WEAPON' && Array.isArray(item?.properties?.effects) && (item.properties.effects as any[]).length > 0;
  }

  attackItem(item: InventoryItem): void {
    if (this.inventoryActions) {
      this.inventoryActions.rollAttackAndDamage(item);
    }
  }

  useItem(item: InventoryItem): void {
    if (!this.inventoryActions) return;
    if (item.type === 'CONSUMABLE') {
      this.inventoryActions.useConsumable(item);
    } else if (this.hasToolsEffect(item)) {
      this.inventoryActions.useItemGeneric(item);
    }
  }

  editItem(item: InventoryItem): void {
    if (this.inventoryActions) {
      this.inventoryActions.openEditModal(item);
    }
  }

  // Check if item has toggles that require the old roll-options-panel
  private itemHasToggles(item: InventoryItem): boolean {
    const effects = item?.properties?.effects as any[] || [];
    // Check for toggle-requiring effect types
    return effects.some(e => {
      const type = e?.type;
      return (
        type === 'GREAT_WEAPON_MASTER' ||
        type === 'SHARPSHOOTER' ||
        type === 'SAVAGE_ATTACKER' ||
        type === 'ADVANTAGE_TOGGLE' ||
        type === 'TOOLS' ||
        (type === 'CHECK_BONUS' && this.checkBonusAppliesTo(e, ['attack', 'tool'])) ||
        (e?.properties?.menuToggleEnabled === true)
      );
    });
  }

  private checkBonusAppliesTo(effect: any, targets: string[]): boolean {
    const raw = effect?.properties?.appliesTo;
    const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
    return targets.some(t => list.includes(t));
  }

  onAttackRightClick(item: InventoryItem, event: MouseEvent): void {
    event.preventDefault();
    if (this.itemHasToggles(item)) {
      // Fall back to old popup with toggles
      if (this.inventoryActions) {
        this.inventoryActions.callModeDialog(item, event);
      }
    } else {
      // Use new simple popup
      this.pendingRollRequest = { kind: 'attack', item };
      this.openRollModePopup(event);
    }
  }

  onUseRightClick(item: InventoryItem, event: MouseEvent): void {
    event.preventDefault();
    if (this.itemHasToggles(item)) {
      // Fall back to old popup with toggles
      if (this.inventoryActions) {
        this.inventoryActions.callModeDialog(item, event);
      }
    } else {
      // Use new simple popup
      this.pendingRollRequest = { kind: 'use', item };
      this.openRollModePopup(event);
    }
  }

  private chargesService = inject(ChargesService);
  private storyNotesService = inject(PlayerStoryNotesService);
  private chatHistoryService = inject(ChatHistoryService);
  private confirmationService = inject(ConfirmationService);
  private rollBus = inject(RollRequestBusService);
  // Item/Spell rendering support
  private effectDefinitions = inject(EffectDefinitionsService);
  private saves = inject(SavedGamesService);
  private catalogService = inject(CatalogService);
  private wsService = inject(ChatWebSocketService);
  // Debug switch to control console logging during investigation
  public debug: boolean = false;
  public showTestSummaryButton: boolean = false;
  // Summary debounce: track last trigger time and in-flight status to prevent spam
  private summaryInFlight = false;
  private lastSummaryTriggerTime = 0;
  private lastSummaryTriggerIdx = -1; // Track the lastSummarizedIdx when we triggered
  private readonly SUMMARY_DEBOUNCE_MS = 5000; // 5 seconds between retries on same batch

  // Onboarding state cache
  private onboardingCompleteState: WritableSignal<boolean> = signal(true);
  private sessionZeroMode: WritableSignal<boolean> = signal(false);
  sessionZeroStartPending = false;
  sessionZeroFinishPending = false;
  private sessionZeroIntroBlock: string | null = null;
  private sessionZeroIntroSent = false;
  // Track whether we restored state from a save in this session
  private restoredFromSave: boolean = false;
  manualShadowSaveInProgress = false;
  currentJobId: string | null = null;
  isNarrativeStreaming: WritableSignal<boolean> = signal(false);
  isChainInFlight: WritableSignal<boolean> = signal(false);
  chainProgressStage: WritableSignal<'narrative' | 'editor' | 'itemcreator' | null> = signal(null);
  chainError: WritableSignal<string | null> = signal(null);
  chainStatusLabel = computed(() => {
    const stage = this.chainProgressStage();
    switch (stage) {
      case 'editor':
        return 'Editing your character sheet...';
      case 'itemcreator':
        return 'Forging your items...';
      default:
        return 'Finishing assistant updates...';
    }
  });

  // Load JSON dialog state
  private showLoadJsonState: WritableSignal<boolean> = signal(false);
  loadJsonText: string = '';
  loadJsonError: string = '';

  // Debug Add Entity dialog state
  private showDebugAddEntityState: WritableSignal<boolean> = signal(false);
  debugAddEntityIds: string = '';
  debugAddEntityError: string = '';
  debugAddEntityResults: string[] = [];

  showDebugAddEntity(): boolean { return this.showDebugAddEntityState(); }

  @ViewChild('messagesArea') private messagesArea!: ElementRef<HTMLDivElement>;
  @ViewChild('inventoryActions') inventoryActions!: InventoryDisplayComponent;
  @ViewChild('playerCardRef') playerCardRef!: PlayerCardComponent;
  @ViewChild('chatInput') private chatInput!: ElementRef<HTMLTextAreaElement>;

  private pendingInlineRoll: { kind: 'skill'|'ability'|'savingThrow'; key: string } | null = null;

  // Loading progress stage and label
  loadingStage: WritableSignal<'narrative' | 'editor' | 'itemcreator' | null> = signal<'narrative' | 'editor' | 'itemcreator' | null>(null);
  loadingLabel = computed(() => {
    const stage = this.loadingStage();
    switch (stage) {
      case 'narrative':
        return 'Writing the story...';
      case 'editor':
        return 'Editing Character Sheet...';
      case 'itemcreator':
        return 'Forging items in your Character Sheet...';
      default:
        return 'Writing the story...';
    }
  });
  private progressPollSub: Subscription | null = null;
  private watchdogSub: Subscription | null = null;
  private lastUserRequestSnapshot: { messages: ChatMessage[]; options?: Record<string, any>; isSessionZero: boolean } | null = null;
  private lastProgressResultSignature: string | null = null;
  private onBeforeUnload = (event: BeforeUnloadEvent) => {
    if (!this.currentJobId) return;
    this.resetChainState(true, true, true);
    event.preventDefault();
    event.returnValue = '';
  };

  private loadingEffect = effect(() => {
    if (this.isLoading()) {
      this.loadingStage.set('narrative');
    } else {
      this.loadingStage.set(null);
    }
  });

  ngOnInit(): void {
    console.log('[Init] DndChatComponent ngOnInit STARTED');
    this.resetChainState(true);
    try {
      window.addEventListener('beforeunload', this.onBeforeUnload);
    } catch {}
    
    // Detect multiplayer mode from query params (set when guest joins a game)
    const gameIdParam = this.route.snapshot.queryParams['gameId'];
    const parsedGameId = gameIdParam ? parseInt(gameIdParam, 10) : NaN;
    if (!isNaN(parsedGameId)) {
      const user = this.authService.getCurrentUser();
      const userId = user?.userId ?? 0;
      // isHost will be corrected by the gameStateSync event from the backend
      this.multiplayerState.initializeGame(parsedGameId, userId, false);
      console.log('[DndChat] Multiplayer mode detected from queryParams, gameId:', parsedGameId, 'userId:', userId);
      this.wsService.connect(parsedGameId);
    } else {
      this.wsService.connect();
    }
    this.setupWebSocketSubscriptions();
    this.router.events
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        filter((evt): evt is NavigationStart => evt instanceof NavigationStart)
      )
      .subscribe(evt => {
        if (this.shouldCancelForNavigation(evt)) {
          this.resetChainState(true, true, true);
        }
      });
    // Determine Session 0 mode based on the routed path first, then fall back to window location
    const routePath = this.route.snapshot.routeConfig?.path || this.route.routeConfig?.path || '';
    if (routePath?.startsWith('session-zero')) {
      this.sessionZeroMode.set(true);
      this.chatHistoryService.setSessionZeroMode(true);
    } else if (routePath?.startsWith(RouteNames.campaign)) {
      this.sessionZeroMode.set(false);
      this.chatHistoryService.setSessionZeroMode(false);
    } else {
      try {
        const pathname = (window && window.location && typeof window.location.pathname === 'string') ? window.location.pathname : '';
        if (pathname.includes('/session-zero')) {
          this.sessionZeroMode.set(true);
          this.chatHistoryService.setSessionZeroMode(true);
        }
      } catch {}
    }

    const resolved = this.route.snapshot.data?.['campaign'] as CampaignResolverData | undefined;
    if (resolved) {
      this.resolverData = resolved;
    }

    this.initializePhaseFromRoute();
    this.checkCampaignHistory();
    // Load active save id if present
    try {
      const activeId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID);
      if (activeId) {
        this.saves.setActiveSaveId(activeId);
      }
    } catch {}
    // Ensure a session id exists for backend calls when arriving directly from adventure selection
    // Uses backend-authoritative session ID service
    this.sessionIdService.ensureSessionId()
      .then(sessionId => console.log('[DndChat] Session ID ensured:', sessionId))
      .catch(err => console.warn('[DndChat] Failed to ensure session ID:', err));
    // Fetch onboarding status
    try {
      this.chatService.getOnboardingStatus()
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(({ onboarding }) => {
          const incoming = !!onboarding;
          const currentPhase = this.phaseTracker.getPhase();
          if (this.restoredFromSave && !incoming && currentPhase === 'play') {
            return;
          }
          const wasCompleted = this.onboardingCompleteState();
          this.onboardingCompleteState.set(incoming);
          if (!incoming && !this.sessionZeroMode()) {
            this.phaseTracker.setPhase('create');
          } else if (incoming && wasCompleted !== incoming) {
            const phase = this.phaseTracker.getPhase();
            if (phase === 'create') {
              this.phaseTracker.setPhase('play');
            }
          }
        });
    } catch {}

    if (resolved?.mode === 'load' && !this.sessionZeroMode() && resolved.data) {
      this.hydrateFromSave(resolved.data);
    }

    if (this.sessionZeroMode()) {
      queueMicrotask(() => this.tryBindSaveIdForSessionZero('[Init] session0 mount', true));
    } else if (!this.resolverData || this.resolverData.mode !== 'load') {
      queueMicrotask(() => this.tryRestoreActiveSave());
    }

    if (this.sessionZeroMode()) {
      this.prefillSessionZeroPrompt();
    } else {
      try {
        const sid = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
        const active = this.saves.activeSaveId();
        console.log('[Init] Campaign mode init. sessionId=', sid, 'activeSaveId=', active);
      } catch {}
      queueMicrotask(() => {
        this.kickoffNewCampaignIfFlagged();
      });
    }

    // Subscribe to local UI messages (e.g., inventory/editor updates outside chat)
    try {
      this.chatService.localUiMessage$
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(msg => {
          this.pushMessage(msg);
          this.saveMessageToHistory(JSON.stringify(this.messages));
          this.autoSaveSnapshot();
        });
    } catch {}

    // Subscribe to backend save complete events for summary triggering
    // This ensures summarization only runs AFTER messages are persisted to DB
    try {
      this.chatHistoryService.onBackendSaveComplete()
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(({ messageCount, sessionId }) => {
          console.log('[Summary Debug] 📥 Backend save complete, messageCount:', messageCount, 'sessionId:', sessionId);
          // Trigger summarization check now that messages are persisted
          this.checkAndTriggerSummaryIfNeeded();
        });
    } catch {}

    // Subscribe to TTS status events for toast notifications
    try {
      this.ttsService.status$
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(event => {
          switch (event.status) {
            case 'synthesizing':
              this.messageService.add({
                severity: 'info',
                summary: 'Generating Speech',
                detail: 'Please wait while audio is being generated...',
                life: 30000, // Long duration as synthesis can take time
                key: 'tts-status'
              });
              break;
            case 'playing':
              this.messageService.clear('tts-status');
              this.messageService.add({
                severity: 'success',
                summary: 'Playing',
                detail: 'Click the button again to stop or replay',
                life: 3000,
                key: 'tts-status'
              });
              break;
            case 'error':
              this.messageService.clear('tts-status');
              this.messageService.add({
                severity: 'error',
                summary: 'TTS Error',
                detail: event.message || 'Speech synthesis failed',
                life: 5000
              });
              break;
            case 'idle':
              this.messageService.clear('tts-status');
              break;
          }
        });
    } catch {}
  }

  ngAfterViewInit(): void {
    this.scrollToBottom();
    this.setupInlineRollHandlers();
    this.focusChatInput();
  }

  /** Focus the chat input textarea */
  private focusChatInput(): void {
    // Use setTimeout to ensure DOM is ready and avoid ExpressionChangedAfterItHasBeenCheckedError
    setTimeout(() => {
      this.chatInput?.nativeElement?.focus();
    }, 0);
  }

  ngOnDestroy(): void {
    try {
      window.removeEventListener('beforeunload', this.onBeforeUnload);
    } catch {}
    // Clear autoplay timeout
    if (this.autoplayTimeoutId) {
      clearTimeout(this.autoplayTimeoutId);
      this.autoplayTimeoutId = null;
    }
    // Stop TTS if playing
    this.ttsService.stop();
    // Disconnect WebSocket
    this.wsService.disconnect();
  }

  // === Load Character JSON ===
  showLoadJson(): boolean { return this.showLoadJsonState(); }
  openLoadJson(): void {
    this.loadJsonText = '';
    this.loadJsonError = '';
    this.showLoadJsonState.set(true);
  }
  closeLoadJson(): void {
    this.showLoadJsonState.set(false);
    this.loadJsonText = '';
    this.loadJsonError = '';
  }

  // === Debug Add Entity ===
  openDebugAddEntity(): void {
    this.debugAddEntityIds = '';
    this.debugAddEntityError = '';
    this.debugAddEntityResults = [];
    this.showDebugAddEntityState.set(true);
  }

  closeDebugAddEntity(): void {
    this.showDebugAddEntityState.set(false);
    this.debugAddEntityIds = '';
    this.debugAddEntityError = '';
    this.debugAddEntityResults = [];
  }

  addEntityById(): void {
    this.debugAddEntityError = '';
    this.debugAddEntityResults = [];

    const idsText = (this.debugAddEntityIds || '').trim();
    if (!idsText) {
      this.debugAddEntityError = 'Please enter at least one ID.';
      return;
    }

    // Parse comma-separated IDs
    const idStrings = idsText.split(',').map(id => id.trim()).filter(id => id.length > 0);

    if (idStrings.length === 0) {
      this.debugAddEntityError = 'Please enter valid ID(s).';
      return;
    }

    // Validate all IDs are numbers
    const ids = idStrings.map(idStr => {
      const parsed = parseInt(idStr, 10);
      if (isNaN(parsed) || parsed <= 0) {
        throw new Error(`Invalid ID: ${idStr}`);
      }
      return parsed;
    });

    this.processEntityIds(ids);
  }

  private async processEntityIds(ids: number[]): Promise<void> {
    const currentCard = this.playerCard();
    if (!currentCard) {
      this.debugAddEntityError = 'No active character card found.';
      return;
    }

    const results: string[] = [];
    let successCount = 0;

    for (const id of ids) {
      try {
        const entity = await this.catalogService.getById(id).toPromise();

        if (entity) {
          // Check if it's a spell, ability, or item and add accordingly
          if (entity.type === 'SPELL') {
            this.addSpellToPlayerCard(entity);
            results.push(`✓ Added spell: ${entity.name || entity.id_suggestion}`);
          } else if (entity.type === 'ABILITY') {
            this.addSpellToPlayerCard(entity);
            results.push(`✓ Added ability: ${entity.name || entity.id_suggestion}`);
          } else if (entity.type === 'ITEM' || entity.type === 'MISC_ITEM' || entity.type === 'WEAPON' || entity.type === 'ARMOR' || entity.type === 'OTHER' || entity.type === 'CONSUMABLE' || entity.type === 'AMMUNITION') {
            this.playerCardStateService.addItemToInventory(entity);
            results.push(`✓ Added item: ${entity.name || entity.item_id_suggestion || entity.id_suggestion}`);
          } else {
            results.push(`⚠ Unknown entity type "${entity.type}" for ID ${id}`);
          }
          successCount++;
        } else {
          results.push(`✗ ID ${id} doesn't exist`);
        }
      } catch (error) {
        results.push(`✗ ID ${id} doesn't exist or error occurred`);
      }
    }

    this.debugAddEntityResults = results;

    if (successCount === 0) {
      this.debugAddEntityError = `No valid entities found. Check that the IDs exist in the database.`;
    } else if (successCount < ids.length) {
      this.debugAddEntityError = `Added ${successCount} of ${ids.length} entities. Some IDs may not exist.`;
    }
  }

  private addSpellToPlayerCard(spell: any): void {
    const currentCard = this.playerCard();
    if (currentCard) {
      const currentSpells = Array.isArray(currentCard.spells) ? currentCard.spells : [];
      // Normalize DB dto into unified spell shape so runtime can treat it as a parent
      const dto = spell || {};
      const idSuggestion = dto?.id_suggestion || dto?.itemIdSuggestion || dto?.item_id_suggestion || '';
      const level = (typeof dto?.level === 'number') ? dto.level : (typeof dto?.properties?.level === 'number' ? dto.properties.level : 0);
      const isPassive = (typeof dto?.isPassive === 'boolean') ? dto.isPassive : (typeof dto?.properties?.isPassive === 'boolean' ? dto.properties.isPassive : true);
      const castType = (typeof dto?.castType === 'string') ? dto.castType : (typeof dto?.properties?.castType === 'string' ? dto.properties.castType : undefined);
      const effectsTop = Array.isArray(dto?.effects) ? dto.effects : [];
      const effectsProps = Array.isArray(dto?.properties?.effects) ? dto.properties.effects : [];
      const effects = effectsTop.length ? effectsTop : effectsProps;
      const tagsTop = Array.isArray(dto?.tags) ? dto.tags : [];
      const tagsProps = Array.isArray(dto?.properties?.tags) ? dto.properties.tags : [];
      const tags = (tagsTop && tagsTop.length ? tagsTop : tagsProps) || [];
      // Clean up properties object by removing fields moved to top-level to avoid duplication
      const cleanProperties: any = { ...(dto?.properties || {}) };
      if (typeof cleanProperties.level === 'number') delete cleanProperties.level;
      if (typeof cleanProperties.isPassive === 'boolean') delete cleanProperties.isPassive;
      if (typeof cleanProperties.castType === 'string') delete cleanProperties.castType;
      if (Array.isArray(cleanProperties.effects)) delete cleanProperties.effects;

      const normalized = {
        ...dto,
        id_suggestion: idSuggestion,
        level,
        isPassive,
        // keep castType only for non-passive; passive entries omit castType
        ...(isPassive ? {} : { castType: castType || 'utility' }),
        effects,
        tags,
        properties: { ...cleanProperties, tags: tagsProps && tagsProps.length ? tagsProps : tags }
      };
      const updatedSpells = [...currentSpells, normalized];

      // On AI-driven removal flows elsewhere, call updatePlayerCard which now clears suppression keys
      this.playerCardStateService.updatePlayerCard({ ...currentCard, spells: updatedSpells as any });
    }
  }

  private coerceNumber(value: any, fallback: number): number {
    const n = Number(value);
    return Number.isFinite(n) ? n : fallback;
  }

  private ensureSkills(raw: any): any {
    const keys = [
      'acrobatics','animal_handling','arcana','athletics','deception','history','insight','intimidation',
      'investigation','medicine','nature','perception','performance','persuasion','religion','sleight_of_hand','stealth','survival'
    ];
    const out: any = {};
    const src = (raw && typeof raw === 'object') ? raw : {};
    for (const k of keys) {
      const v = src[k];
      if (typeof v === 'object' && v !== null) {
        out[k] = { proficient: !!v.proficient, doubleprof: !!v.doubleprof };
      } else if (typeof v === 'boolean') {
        out[k] = { proficient: v };
      } else {
        out[k] = { proficient: false };
      }
    }
    return out;
  }

  private ensureAbilities(raw: any): any {
    const keys = ['str','dex','con','int','wis','cha'];
    const src = (raw && typeof raw === 'object') ? raw : {};
    const out: any = {};
    for (const k of keys) out[k] = this.coerceNumber(src[k], 8);
    return out;
  }

  private normalizePlayerCard(input: any): PlayerCard {
    const current = this.playerCard() as any;
    const base: any = current && typeof current === 'object' ? { ...current } : {};

    const cardSrc: any = (input && typeof input === 'object') ? input : {};

    const hp = cardSrc.hp && typeof cardSrc.hp === 'object' ? cardSrc.hp : {};
    const maxHp = this.coerceNumber(hp.maximum, 8);
    const curHp = this.coerceNumber(hp.current, Math.min(8, maxHp));

    const spellsRaw = Array.isArray(cardSrc.spells) ? cardSrc.spells : [];
    const spells = spellsRaw.map(s => this.normalizeSpellForState(s));

    const lootRaw = Array.isArray(cardSrc.loot) ? cardSrc.loot : [];
    const loot = lootRaw.map(i => this.normalizeItemForState(i));

    const normalized: PlayerCard = {
      name: typeof cardSrc.name === 'string' ? cardSrc.name : (base.name || ''),
      race: typeof cardSrc.race === 'string' ? cardSrc.race : (base.race || ''),
      class: typeof cardSrc.class === 'string' ? cardSrc.class : (base.class || ''),
      background: typeof cardSrc.background === 'string' ? cardSrc.background : (base.background || ''),
      level: this.coerceNumber(cardSrc.level, 1),
      exp: this.coerceNumber(cardSrc.exp, 0),
      tempHP: this.coerceNumber((cardSrc as any).tempHP, (typeof base.tempHP === 'number' ? base.tempHP : 0)),
      hp: { current: curHp, maximum: maxHp },
      hpLog: typeof cardSrc.hpLog === 'string' ? cardSrc.hpLog : (base.hpLog || ''),
      currency: this.coerceNumber(cardSrc.currency, (typeof base.currency === 'number' ? base.currency : 0)),
      currencyLog: typeof cardSrc.currencyLog === 'string' ? cardSrc.currencyLog : (base.currencyLog || ''),
      chargesLog: typeof cardSrc.chargesLog === 'string' ? cardSrc.chargesLog : (base.chargesLog || ''),
      abilities: this.ensureAbilities(cardSrc.abilities),
      skills: this.ensureSkills(cardSrc.skills),
      loot: loot as any,
      spells: spells as any,
      expLog: typeof cardSrc.expLog === 'string' ? cardSrc.expLog : (base.expLog || ''),
      isUpdated: typeof cardSrc.isUpdated === 'boolean' ? cardSrc.isUpdated : true
    };

    return normalized;
  }

  confirmLoadJson(): void {
    this.loadJsonError = '';
    const text = (this.loadJsonText || '').trim();
    if (!text) { this.loadJsonError = 'Please paste JSON.'; return; }
    try {
      const unwrapped = stripMarkdownJson(text);
      const candidateStr = extractFirstJsonObject(unwrapped) ?? unwrapped;
      const parsed: any = JSON.parse(candidateStr);
      const cardPayload = (parsed && typeof parsed === 'object' && parsed.playerCard) ? parsed.playerCard : parsed;
      const normalized = this.normalizePlayerCard(cardPayload);
      this.playerCardStateService.updatePlayerCard(normalized);
      this.closeLoadJson();
      // Force change detection in case inputs are memoized
      queueMicrotask(() => { try { this.cdRef.detectChanges(); } catch {} });
    } catch (e: any) {
      this.loadJsonError = 'Invalid JSON. ' + (e?.message || '');
    }
  }

  private setupInlineRollHandlers(): void {
    const root = this.messagesArea?.nativeElement;
    if (!root) {
      return;
    }
    root.addEventListener('click', (ev: Event) => {
      const el = (ev.target as HTMLElement)?.closest('.roll-token') as HTMLElement | null;
      if (!el) {
        // Roll click handler logs disabled to reduce console clutter
        return;
      }
      const cl = el.classList;
      const kind = cl.contains('kind-skill') ? 'skill' : (cl.contains('kind-ability') ? 'ability' : (cl.contains('kind-savingthrow') ? 'savingThrow' : (cl.contains('kind-initiative') ? 'initiative' : (cl.contains('kind-dice') ? 'dice' : (cl.contains('kind-item') ? 'item' : (cl.contains('kind-spell') ? 'spell' : ''))))));
      const key = Array.from(cl).find(c => c.startsWith('key-'))?.replace('key-', '') || '';
      const modeCls = Array.from(cl).find(c => c.startsWith('mode-'))?.replace('mode-', '') || 'normal';
      const mode = (modeCls.toUpperCase() as RollMode) || 'NORMAL';
      if (!kind) {
        return;
      }
      if (kind === 'skill') this.rollBus.requestSkill(key, mode);
      else if (kind === 'ability') this.rollBus.requestAbility(key, mode);
      else if (kind === 'savingThrow') this.rollBus.requestSavingThrow(key as any, mode);
      else if (kind === 'initiative') this.rollBus.requestInitiative(mode);
      else if (kind === 'dice') {
        // Decode notation from class: notation-1d20p5 -> 1d20+5, notation-1d20m4 -> 1d20-4
        const notationCls = Array.from(cl).find(c => c.startsWith('notation-'))?.replace('notation-', '') || '';
        const notation = notationCls.replace(/p/g, '+').replace(/m/g, '-');
        if (notation) {
          this.rollBus.requestDice(notation, mode);
        }
      } else if (kind === 'item' || kind === 'spell') {
        // Dispatch to PlayerCard via roll bus so real roll logic runs and emits results
        if (kind === 'item') this.rollBus.requestItem(key, mode);
        else this.rollBus.requestSpell(key, mode);
      }
    });

    root.addEventListener('contextmenu', (ev: Event) => {
      const el = (ev.target as HTMLElement)?.closest('.roll-token') as HTMLElement | null;
      if (!el) {
        // Roll context menu handler logs disabled to reduce console clutter
        return;
      }
      ev.preventDefault();
      const cl = el.classList;
      const kind = cl.contains('kind-skill') ? 'skill' : (cl.contains('kind-ability') ? 'ability' : (cl.contains('kind-savingthrow') ? 'savingThrow' : (cl.contains('kind-initiative') ? 'initiative' : '')));
      const key = Array.from(cl).find(c => c.startsWith('key-'))?.replace('key-', '') || '';
      // Roll context menu handler logs disabled to reduce console clutter
      if (!kind || !key) {
        // Roll context menu handler logs disabled to reduce console clutter
        return;
      }
      this.pendingInlineRoll = { kind: kind as any, key };
      this.confirmationService.confirm({
        target: el,
        acceptVisible: false,
        rejectVisible: false,
        closable: true
      });
    });
  }

  onInlineRollMode(mode: RollState): void {
    const req = this.pendingInlineRoll;
    this.pendingInlineRoll = null;
    if (!req) return;
    const castMode = (mode || 'NORMAL') as RollMode;
    // Roll mode handler logs disabled to reduce console clutter
    if (req.kind === 'skill') this.rollBus.requestSkill(req.key, castMode);
    else if (req.kind === 'ability') this.rollBus.requestAbility(req.key, castMode);
    else if (req.kind === 'savingThrow') this.rollBus.requestSavingThrow(req.key as any, castMode);
    else this.rollBus.requestInitiative(castMode);
    this.confirmationService.close();
  }

  onInlineRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    // Future: extend roll bus to include enabledToggleIds; for now, just forward mode
    this.onInlineRollMode(payload?.rollState || 'NORMAL');
  }

  private generateId(): string {
    return Math.random().toString(36).substring(2, 9)
  };

  private pushMessage(message: ChatMessage): void {
    const newMessage: ChatMessage = {
      ...message,
      id: this.generateId(),
    };
    this.messages.push(newMessage);
    console.log('[SESSION0_DEBUG] 📝 pushMessage - added message:', { 
      role: newMessage.role, 
      contentPreview: newMessage.content?.substring(0, 80),
      totalMessages: this.messages.length 
    });
    this.scrollToBottom();

    // NOTE: Summary triggering moved to onBackendSaveComplete subscription
    // to avoid race condition where summarize runs before messages are saved to DB
  }

  private checkAndTriggerSummaryIfNeeded(): void {
    const count = this.messages.length;
    const summary = this.campaignSummary();
    const lastSummarizedIdx = summary?.lastSummarizedMessageIndex ?? -1;
    
    // Calculate what the backend expects vs what frontend sees
    // Frontend message indices are 0-based, so max index = count - 1
    const maxMessageIndex = count - 1;
    const backendNextStart = lastSummarizedIdx + 1;
    const backendNextEnd = backendNextStart + 9; // 10 messages per batch
    
    // BACKEND IS SOURCE OF TRUTH: Trigger if backend has at least 10 unsummarized messages
    // This means: maxMessageIndex >= backendNextEnd (we have enough for a full batch)
    const backendHasFullBatch = count > 0 && maxMessageIndex >= backendNextEnd;

    console.log('[Summary Debug] checkAndTriggerSummaryIfNeeded called', {
      frontendMessageCount: count,
      maxMessageIndex,
      backendLastSummarizedIdx: lastSummarizedIdx,
      backendExpectsNextSlice: `[${backendNextStart} - ${backendNextEnd}]`,
      backendHasFullBatch,
      unsummarizedMessages: maxMessageIndex - lastSummarizedIdx,
      onboardingCompleted: this.onboardingCompleted(),
      sessionZeroMode: this.sessionZeroMode()
    });

    // Suppress summarize during onboarding and Session 0
    if (!this.onboardingCompleted() || this.sessionZeroMode()) {
      console.warn('[Summary Debug] BLOCKED - guard failed', {
        onboardingCompleted: this.onboardingCompleted(),
        sessionZeroMode: this.sessionZeroMode()
      });
      return;
    }

    // BACKEND IS SOURCE OF TRUTH: Trigger if there's a full batch of unsummarized messages
    if (backendHasFullBatch) {
      // Debounce: prevent spamming if a request is in flight
      if (this.summaryInFlight) {
        console.log('[Summary Debug] ⏳ SKIPPED - summary request already in flight');
        return;
      }
      
      // Apply debounce only if we're retrying the same batch (backend didn't advance)
      const now = Date.now();
      const timeSinceLastTrigger = now - this.lastSummaryTriggerTime;
      const sameBackendState = lastSummarizedIdx === this.lastSummaryTriggerIdx;
      
      if (sameBackendState && timeSinceLastTrigger < this.SUMMARY_DEBOUNCE_MS) {
        console.log('[Summary Debug] ⏳ SKIPPED - debounce active (backend stuck at idx %d), %dms until retry', 
          lastSummarizedIdx, this.SUMMARY_DEBOUNCE_MS - timeSinceLastTrigger);
        return;
      }
      
      console.log('[Summary Debug] 🚀 TRIGGERING summarization - backend has full batch to process');
      console.log('[Summary Debug] Backend will summarize slice [%d - %d], unsummarized count: %d', 
        backendNextStart, backendNextEnd, maxMessageIndex - lastSummarizedIdx);
      
      this.summaryInFlight = true;
      this.lastSummaryTriggerTime = now;
      this.lastSummaryTriggerIdx = lastSummarizedIdx;
      
      const lastMessage = this.messages[this.messages.length - 1];
      if (lastMessage) {
        this.generateSummery(lastMessage).subscribe({
          complete: () => { this.summaryInFlight = false; },
          error: () => { this.summaryInFlight = false; }
        });
      } else {
        this.summaryInFlight = false;
      }
    } else {
      // Log why we're NOT triggering
      const messagesNeeded = backendNextEnd - maxMessageIndex;
      console.log('[Summary Debug] NOT triggering - need %d more messages for backend to have full batch [%d - %d]', 
        messagesNeeded, backendNextStart, backendNextEnd);
    }
  }

  private scrollToBottom(): void {
    this.zone.runOutsideAngular(() => {
      const schedule = typeof requestAnimationFrame === 'function'
        ? requestAnimationFrame
        : (cb: FrameRequestCallback) => setTimeout(() => cb(performance.now()), 0);
      schedule(() => {
        const el = this.messagesArea?.nativeElement;
        if (el) el.scrollTop = el.scrollHeight;
      });
    });
  }

  private wipeMessagesIds(): ChatMessage[] {
    return this.messages.map(({content, role}) => ({content, role}))
  }

  /**
   * Returns a trimmed version of the campaign summary for the narrative agent.
   * Removes metadata (version, lastSummarizedMessageIndex) and unit arrays
   * (historyUnits, relationshipsUnits) which contain UUIDs, timestamps, and ranges.
   * The narrative agent only needs the text summaries, not the technical tracking data.
   */
  private buildLightSummary(): { adventureHistory: string; keyRelationships: string } | null {
    const full = this.campaignSummary();
    if (!full) return null;
    return {
      adventureHistory: full.adventureHistory ?? '',
      keyRelationships: full.keyRelationships ?? ''
    };
  }

  private buildOutgoingHistory(): ChatMessage[] {
    if (this.sessionZeroMode()) {
      // No summary injection during Session 0
      return this.wipeMessagesIds();
    }
    const lightSummary = this.buildLightSummary();
    if (!lightSummary) {
      return this.wipeMessagesIds();
    }
    const stringifySummery = JSON.stringify(lightSummary);
    const preparedMessages = this.wipeMessagesIds();
    const unsummarised = Math.min(15, preparedMessages.length); // Always send up to last 15 messages
    const tail = preparedMessages.slice(-unsummarised);
    return [
      { role: 'system', content: stringifySummery },
      ...tail
    ];
  }

  private checkCampaignHistory(): void {
    this.isLoading.set(true);
    
    // Sync session-zero mode with ChatHistoryService
    this.chatHistoryService.setSessionZeroMode(this.sessionZeroMode());
    
    // Get messages from ChatHistoryService (which loads from localStorage cache initially)
    const cachedMessages = this.chatHistoryService.getMessages();
    this.isNewCampaign.set(!cachedMessages?.length);
    if (cachedMessages?.length) {
      this.messages = cachedMessages;
    }
    
    this.isLoading.set(false);
  }

  private logSaveDebug(tag: string, details: Record<string, any> = {}): void {
    try {
      const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || undefined;
      const payload = { ...details, sessionZero: this.sessionZeroMode(), phase: this.phaseTracker.getPhase(), timestamp: new Date().toISOString() };
      this.clientLog.log(tag, payload, sessionId);
    } catch {}
  }

  private prefillSessionZeroPrompt(): void {
    this.sessionZeroIntroBlock = null;
    this.sessionZeroIntroSent = false;
    this.sessionZeroStartPending = false;
    if (!this.sessionZeroMode()) return;
    if (Array.isArray(this.messages) && this.messages.length > 0) return;
    let quizBlock = '';
    try { quizBlock = sessionStorage.getItem(sessionStorageKeys.SESSION0_QUIZ_BLOCK) || ''; } catch {}
    if (!quizBlock.trim()) return;
    const intro = 'Player selected these preferences for the campaign:';
    const content = `${intro}\n\n${quizBlock}`.trim();
    if (!content) return;
    this.sessionZeroIntroBlock = content;
    this.logSaveDebug('session0_prefill_prompt', { length: content.length });
  }

  showSessionZeroStartCta(): boolean {
    // Hide the banner if user has already sent a message
    if (this.messages && this.messages.length > 0) return false;
    return this.sessionZeroMode() && !!this.sessionZeroIntroBlock && !this.sessionZeroIntroSent;
  }

  sessionZeroIntroPreview(): string {
    if (!this.sessionZeroIntroBlock) return '';
    const trimmed = this.sessionZeroIntroBlock.trim();
    return trimmed.length > 280 ? `${trimmed.slice(0, 280)}…` : trimmed;
  }

  startSessionZeroFromCta(): void {
    if (this.blockIfChainActive('Start Session 0')) return;
    if (!this.sessionZeroIntroBlock || this.sessionZeroStartPending) return;
    const content = this.sessionZeroIntroBlock;
    this.sessionZeroStartPending = true;
    this.sessionZeroIntroSent = true;
    this.pushMessage({ role: 'user', content });
    this.saveMessageToHistory(JSON.stringify(this.messages));
    this.triggerInitialSaveIfMissing();
    const messages: ChatMessage[] = [{ role: 'user', content }];
    this.isLoading.set(true);
    const payload = this.buildSessionZeroPayload();
    this.isNarrativeStreaming.set(true);
    this.chainError.set(null);
    this.rememberRequestSnapshot(messages, payload, true);
    this.chatService.sendSessionZero(messages, payload)
      .pipe(
        tap(turn => this.handleAssistantTurn(turn)),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          this.isLoading.set(false);
          this.isNarrativeStreaming.set(false);
          this.sessionZeroStartPending = false;
        })
      )
      .subscribe({
        next: () => {
          this.logSaveDebug('session0_intro_sent', { length: content.length });
        },
        error: (err) => {
          this.sessionZeroIntroSent = false;
          console.error('[Session0] Intro send failed', err);
          this.logSaveDebug('session0_intro_error', { message: err?.message });
        }
      });
  }

  private buildSessionZeroPayload(): any {
    const payload: any = {};
    const preferences = (this.preferencesService.getPreferences() || '').slice(0, 30000).trim();
    if (preferences) {
      payload.preferencesUpdated = true;
      payload.preferences = preferences;
    }
    const synopsis = (this.synopsisService.getSynopsis() || '').slice(0, 30000).trim();
    if (synopsis) {
      payload.synopsisUpdated = true;
      payload.synopsis = synopsis;
    }
    const storyNotes = (this.storyNotesService.getStoryNotes() || '').slice(0, 2000).trim();
    if (storyNotes) {
      payload.storyNotesUpdated = true;
      payload.storyNotes = storyNotes;
    }
    return Object.keys(payload).length ? payload : undefined;
  }

  private getGameStartPrompts(): string { return ''; }

  private sendInstructionsAndStart(): void {
    if (this.blockIfChainActive('Start a new session')) {
      return;
    }
    const initialSystem = '';

    const preferences = (this.preferencesService.getPreferences() || '').slice(0, 30000).trim();
    const synopsis = (this.synopsisService.getSynopsis() || '').slice(0, 30000).trim();
    const storyNotes = (this.storyNotesService.getStoryNotes() || '').slice(0, 2000).trim();

    const userPrompt = `
    **Game Context:**
    The player has provided these initial instructions: "${this.instructions}"
  `;

    const messages: ChatMessage[] = [
      { role: 'user', content: userPrompt }
    ];

    // Send preferences to backend on first call so they are injected into systemInstruction (cacheable)
    const firstTurnPayload: any = { preferencesUpdated: true, preferences };
    if (synopsis) {
      firstTurnPayload.synopsisUpdated = true;
      firstTurnPayload.synopsis = synopsis;
    }
    if (storyNotes) {
      firstTurnPayload.storyNotesUpdated = true;
      firstTurnPayload.storyNotes = storyNotes;
    }
    this.isNarrativeStreaming.set(true);
    this.chainError.set(null);
    this.rememberRequestSnapshot(messages, firstTurnPayload, false);
    this.chatService.sendMessage(messages, firstTurnPayload)
      .pipe(
        tap(turn => this.handleAssistantTurn(turn)),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          this.isLoading.set(false);
          this.isNarrativeStreaming.set(false);
        })
      )
      .subscribe();
  }

  /**
   * Save messages to backend via ChatHistoryService (backend-authoritative).
   * The service handles debouncing, localStorage cache, and backend sync.
   */
  private saveMessageToHistory(messages: string): void {
    try {
      const parsed = JSON.parse(messages);
      if (Array.isArray(parsed)) {
        // Update ChatHistoryService which will handle backend sync with debouncing
        this.chatHistoryService.setMessages(parsed, false);
        if (this.debug) {
          console.log('[CHAT_HISTORY_DEBUG] Queued messages for backend save, count=', parsed.length);
        }
      }
    } catch (e) {
      console.warn('[CHAT_HISTORY_DEBUG] Failed to parse messages for save:', e);
    }
  }

  private getCampaignMessages(): string | null {
    // Use ChatHistoryService as the source - it maintains localStorage cache
    const messages = this.chatHistoryService.getMessages();
    if (messages && messages.length > 0) {
      return JSON.stringify(messages);
    }
    return null;
  }

  private processMarkdown(text: string): string {
    let s = text;
    // Bold: **text**
    s = s.replace(/\*\*([^\n]+?)\*\*/g, '<strong>$1</strong>');
    // Italics: *text*
    s = s.replace(/\*([^*\n]+?)\*/g, '<em>$1</em>');
    // Simple bullet points: - item or * item
    s = s.replace(/(^|\n)\s*[-*]\s+([^\n]+)/g, '$1&#8226; $2');
    return s;
  }

  private escapeHtml(text: string): string {
    return text
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  private escapeRegex(str: string): string {
    return str.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  }

  private toHtmlBreaks(text: string): string {
    return text.replace(/\\n|\n/g, '<br>').replace(/\t/g, '    ');
  }

  private normalizeEscapes(text: string): string {
    if (!text) return '';
    let s = text;
    // Common escaped sequences to real characters
    s = s.replace(/\\r\\n/g, '\n');
    s = s.replace(/\\n/g, '\n');
    s = s.replace(/\\t/g, '\t');
    // Unescape quotes
    s = s.replace(/\\"/g, '"').replace(/\\'/g, "'");
    // Remove stray backslashes not part of known escapes (keep \\ and recognized ones)
    s = s.replace(/\\(?![\\nrtbfv"'])/g, '');
    return s;
  }

  private buildSkillRegex(): { regex: RegExp; map: Record<string,string> } {
    const skills: Record<string, string> = {
      'acrobatics': 'Acrobatics',
      'animal_handling': 'Animal Handling',
      'arcana': 'Arcana',
      'athletics': 'Athletics',
      'deception': 'Deception',
      'history': 'History',
      'insight': 'Insight',
      'intimidation': 'Intimidation',
      'investigation': 'Investigation',
      'medicine': 'Medicine',
      'nature': 'Nature',
      'perception': 'Perception',
      'performance': 'Performance',
      'persuasion': 'Persuasion',
      'religion': 'Religion',
      'sleight_of_hand': 'Sleight of Hand',
      'stealth': 'Stealth',
      'survival': 'Survival'
    };
    const alternates: string[] = Object.values(skills)
      .map(n => n.replace(/[-\/\\^$*+?.()|[\]{}]/g, '\\$&'));
    // Capture the skill name in group 1 and require a trailing check/test/roll word
    const pattern = `(${alternates.join('|')})\\b\\s+(?:check|test|roll)\\b`;
    return { regex: new RegExp(`\\b${pattern}`, 'gi'), map: skills };
  }

  private buildAbilityRegex() {
    const abilities: Record<string, string[]> = {
      'str': ['Strength', 'STR'],
      'dex': ['Dexterity', 'DEX'],
      'con': ['Constitution', 'CON'],
      'int': ['Intelligence', 'INT'],
      'wis': ['Wisdom', 'WIS'],
      'cha': ['Charisma', 'CHA']
    };
    const flat = Object.values(abilities).flat().map(n => n.replace(/[-\/\\^$*+?.()|[\]{}]/g, '\\$&'));
    const pattern = `(?:${flat.join('|')})`;
    // Require explicit check/test/roll after the ability word/abbr
    return { abilities, regex: new RegExp(`\\b${pattern}\\s+(?:check|test|roll)\\b`, 'gi') };
  }

  private buildSavingThrowRegex() {
    // Support full names and abbreviations, with "save" or "saving throw"
    const abilityMap: Record<string, string[]> = {
      'str': ['Strength','STR'],
      'dex': ['Dexterity','DEX'],
      'con': ['Constitution','CON'],
      'int': ['Intelligence','INT'],
      'wis': ['Wisdom','WIS'],
      'cha': ['Charisma','CHA']
    };
    const nameAlternates = Object.values(abilityMap).flat().map(n => n.replace(/[-\/\\^$*+?.()|[\]{}]/g, '\\$&'));
    const namePattern = `(?:${nameAlternates.join('|')})`;
    const suffix = '(?:saving\\s*throw|save)';
    const pattern = `\\b${namePattern}\\s+${suffix}\\b`;
    return { regex: new RegExp(pattern, 'gi'), abilityMap };
  }

  private buildInitiativeRegex(): RegExp {
    // Match 'roll initiative', 'roll init', 'initiative', 'init'
    return new RegExp('\\b(?:roll\\s+init(?:iative)?|initiative|init)\\b', 'gi');
  }

  private buildAbilitySkillPairRegex(): RegExp {
    const abilityNames = ['Strength','Dexterity','Constitution','Intelligence','Wisdom','Charisma'];
    const skillNames = ['Acrobatics','Animal Handling','Arcana','Athletics','Deception','History','Insight','Intimidation','Investigation','Medicine','Nature','Perception','Performance','Persuasion','Religion','Sleight of Hand','Stealth','Survival'];
    const ab = abilityNames.map(n => n.replace(/[-/\\^$*+?.()|[\]{}]/g, '\\$&')).join('|');
    const sk = skillNames.map(n => n.replace(/[-/\\^$*+?.()|[\]{}]/g, '\\$&')).join('|');
    return new RegExp(`\\b(?:${ab})\\s*\\(\\s*(?:${sk})\\s*\\)`, 'gi');
  }

  private inferMode(around: string): RollMode {
    const s = (around || '').toLowerCase();
    if (/(with|at)\s+disadvantage|disadvantage\b/.test(s)) return 'DISADVANTAGE';
    if (/(with|at)\s+advantage|advantage\b/.test(s)) return 'ADVANTAGE';
    return 'NORMAL';
  }

  private renderToken(kind: 'skill'|'ability', key: string, label: string, mode: RollMode): string {
    // Button-like inline element. Encode metadata in classes to avoid sanitizer stripping attributes.
    const kindCls = kind === 'skill' ? 'kind-skill' : 'kind-ability';
    const keyCls = `key-${key}`; // keys are lowercase with underscores
    const modeCls = `mode-${mode.toLowerCase()}`;
    
    // Build display text with emoji and modifier
    let displayLabel: string;
    if (kind === 'skill') {
      const mod = this.getSkillModifier(key);
      const friendlyName = this.formatSkillName(key);
      displayLabel = `🎲 ${friendlyName} ${this.formatModifier(mod)}`;
    } else {
      // ability check
      const mod = this.getAbilityModifier(key);
      const friendlyName = this.abilityFullNames[key] || key.toUpperCase();
      displayLabel = `🎲 ${friendlyName} ${this.formatModifier(mod)}`;
    }
    const safe = this.escapeHtml(displayLabel);
    return `<span class="roll-token ${kindCls} ${keyCls} ${modeCls}">${safe}</span>`;
  }

  // Skill-to-ability mapping
  private readonly skillAbilityMap: Record<string, string> = {
    acrobatics: 'dex', animal_handling: 'wis', arcana: 'int', athletics: 'str',
    deception: 'cha', history: 'int', insight: 'wis', intimidation: 'cha',
    investigation: 'int', medicine: 'wis', nature: 'int', perception: 'wis',
    performance: 'cha', persuasion: 'cha', religion: 'int', sleight_of_hand: 'dex',
    stealth: 'dex', survival: 'wis'
  };

  // Ability key to full name mapping
  private readonly abilityFullNames: Record<string, string> = {
    str: 'Strength', dex: 'Dexterity', con: 'Constitution',
    int: 'Intelligence', wis: 'Wisdom', cha: 'Charisma'
  };

  private formatSkillName(key: string): string {
    return key.replace(/_/g, ' ').replace(/\b\w/g, l => l.toUpperCase());
  }

  private formatModifier(mod: number | null): string {
    if (mod === null) return '(?)';
    return mod >= 0 ? `(+${mod})` : `(${mod})`;
  }

  private getProficiencyBonus(): number {
    const card = this.playerCard();
    if (!card) return 0;
    const level = Number((card as any)?.level ?? 1);
    return Math.ceil(level / 4) + 1;
  }

  private getSkillModifier(skillKey: string): number | null {
    const card = this.playerCard();
    if (!card) return null;

    const abilityKey = this.skillAbilityMap[skillKey];
    if (!abilityKey) return null;

    const abilities = (card as any)?.abilities || {};
    const abilityScore = abilities[abilityKey];
    if (typeof abilityScore !== 'number') return null;

    const abilityMod = Math.floor((abilityScore - 10) / 2);
    const profBonus = this.getProficiencyBonus();

    const skillsData = (card as any)?.skills || {};
    const raw = skillsData[skillKey];
    const isProficient = typeof raw === 'boolean' ? raw : (raw?.proficient ?? false);
    const isDouble = typeof raw === 'boolean' ? false : (raw?.doubleprof ?? false);

    let totalBonus = abilityMod + (isProficient ? (isDouble ? (profBonus * 2) : profBonus) : 0);

    // Apply SHAPESHIFT skill floor if present
    try {
      const floors = this.playerCardStateService.shapeshiftFloors$();
      const floor = typeof floors?.skills?.[skillKey] === 'number' ? Number(floors.skills[skillKey]) : undefined;
      if (typeof floor === 'number') {
        totalBonus = Math.max(totalBonus, floor);
      }
    } catch {}

    return totalBonus;
  }

  private getAbilityModifier(abilityKey: string): number | null {
    const card = this.playerCard();
    if (!card) return null;

    const abilities = (card as any)?.abilities || {};
    const abilityScore = abilities[abilityKey];
    if (typeof abilityScore !== 'number') return null;

    let mod = Math.floor((abilityScore - 10) / 2);

    // Apply SHAPESHIFT ability mod floor if present
    try {
      const floors = this.playerCardStateService.shapeshiftFloors$();
      const floor = typeof (floors?.abilityMods as any)?.[abilityKey] === 'number' 
        ? Number((floors?.abilityMods as any)[abilityKey]) 
        : undefined;
      if (typeof floor === 'number') {
        mod = Math.max(mod, floor);
      }
    } catch {}

    return mod;
  }

  private getSavingThrowModifier(abilityKey: string): number | null {
    const card = this.playerCard();
    if (!card) return null;

    const abilities = (card as any)?.abilities || {};
    const abilityScore = abilities[abilityKey];
    if (typeof abilityScore !== 'number') return null;

    const abilityMod = Math.floor((abilityScore - 10) / 2);
    const profBonus = this.getProficiencyBonus();

    const savingThrows = (card as any)?.savingThrows || {};
    const raw = savingThrows[abilityKey];
    const isProficient = !!(raw && raw.proficient);
    const isDouble = !!(raw && raw.doubleprof);

    let totalBonus = abilityMod + (isProficient ? (isDouble ? (profBonus * 2) : profBonus) : 0);

    // Apply SHAPESHIFT save mod floor if present
    try {
      const floors = this.playerCardStateService.shapeshiftFloors$();
      const floor = typeof (floors?.saveMods as any)?.[abilityKey] === 'number' 
        ? Number((floors?.saveMods as any)[abilityKey]) 
        : undefined;
      if (typeof floor === 'number') {
        totalBonus = Math.max(totalBonus, floor);
      }
    } catch {}

    return totalBonus;
  }

  private normalizeEntityKey(input: string): string {
    return String(input || '')
      .toLowerCase()
      .replace(/[\s-]+/g, '');
  }

  private resolveEntityByKey(rawKey: string): { kind: 'spell'|'item'; spell?: any; item?: any } | null {
    const card = this.playerCard();
    if (!card) return null;
    const target = this.normalizeEntityKey(rawKey);
    const spells = Array.isArray(card.spells) ? card.spells : [];
    const items = Array.isArray(card.loot) ? card.loot : [];

    // Prefer spells over items when both share an ID
    const foundSpell = spells.find((sp: any) => {
      const idMatch = this.normalizeEntityKey(sp?.id_suggestion || '') === target;
      const nameMatch = this.normalizeEntityKey(sp?.name || '') === target;
      return idMatch || nameMatch;
    }) || null;
    if (foundSpell) return { kind: 'spell', spell: foundSpell };

    const foundItem = items.find((it: any) => {
      const idMatch = this.normalizeEntityKey((it?.item_id_suggestion || it?.id_suggestion || '')) === target;
      const nameMatch = this.normalizeEntityKey(it?.name || '') === target;
      return idMatch || nameMatch;
    }) || null;
    if (foundItem) return { kind: 'item', item: foundItem };
    return null;
  }

  private itemHasAction(item: any): boolean {
    const type = String(item?.type || '').toUpperCase();
    const effects = Array.isArray(item?.properties?.effects) ? item.properties.effects : [];
    const hasAttack = (type === 'WEAPON') && effects.length > 0;
    const hasConsumableUse = (type === 'CONSUMABLE') && Array.isArray(item?.properties?.effect_details) && item.properties.effect_details.length > 0;
    const hasTools = effects.some((e: any) => String(e?.type || '') === 'TOOLS');
    const genericUse = (type !== 'CONSUMABLE') && hasTools && !hasAttack;
    return hasAttack || hasConsumableUse || genericUse;
  }

  private spellHasAction(spell: any): boolean {
    return !(spell?.isPassive) && !!spell?.castType;
  }

  private renderItemTemplateText(item: any): string {
    try {
      const tpl = String(item?.template || '').trim();
      const effects = Array.isArray(item?.properties?.effects) ? item.properties.effects : [];
      if (!tpl) return String(item?.name || '');
      // Replace {{name}}
      let out = tpl.replace(/\{\{\s*name\s*\}\}/gi, String(item?.name || ''));
      // Replace other placeholders using effect definitions
      out = out.replace(/\{\{([^}]+)\}\}/g, (_m: string, id: string) => {
        const key = String(id || '').trim();
        const eff = effects.find((e: any) => String(e?.id || '') === key);
        if (!eff) return `[${key}]`;
        const def = this.effectDefinitions.getEffectDefinition(eff.type as any);
        if (!def || def.isSystemEffect) return '';
        const text = typeof def.outputTemplate === 'function' ? String(def.outputTemplate(eff.properties || {})) : '';
        return text || '';
      });
      // Collapse extra spaces
      return out.replace(/\s+/g, ' ').trim();
    } catch { return String(item?.name || ''); }
  }

  private renderSpellTemplateText(spell: any): string {
    try {
      const tpl = String(spell?.template || '').trim();
      const effects = Array.isArray(spell?.effects) ? spell.effects : [];
      if (!tpl) return String(spell?.name || '');
      let out = tpl.replace(/\{\{\s*name\s*\}\}/gi, String(spell?.name || ''));
      out = out.replace(/\{\{([^}]+)\}\}/g, (_m: string, id: string) => {
        const key = String(id || '').trim();
        const eff = effects.find((e: any) => String(e?.id || '') === key);
        if (!eff) return `[${key}]`;
        const def = this.effectDefinitions.getEffectDefinition(eff.type as any);
        if (!def || def.isSystemEffect) return '';
        const text = typeof def.outputTemplate === 'function' ? String(def.outputTemplate(eff.properties || {})) : '';
        return text || '';
      });
      return out.replace(/\s+/g, ' ').trim();
    } catch { return String(spell?.name || ''); }
  }

  /**
   * Get tooltip text for an attachment change badge (item/spell added/deleted).
   * Returns the description field for items and spells.
   */
  getChangeTooltip(chg: { kind: 'item' | 'spell'; op: 'add' | 'delete'; name: string; count?: number }): string {
    if (!chg?.name) return '';
    try {
      const resolved = this.resolveEntityByKey(chg.name);
      if (!resolved) return '';
      if (resolved.kind === 'spell' && resolved.spell) {
        return resolved.spell.description || '';
      }
      if (resolved.kind === 'item' && resolved.item) {
        return resolved.item.description || '';
      }
    } catch {}
    return '';
  }

  // Legacy helper kept in case of future fallback needs (unused with roll bus dispatch)
  private handleEntityTokenClick(_kind: 'item'|'spell', _normalizedKey: string, _mode: RollMode): void { /* no-op */ }

  /**
   * Get the author label for a message.
   * For user messages: character name (or "You" if not available)
   * For assistant messages: "DM"
   */
  getMessageAuthor(message: { role: string; playerName?: string; characterName?: string }): string {
    if (message.role === 'assistant') {
      return 'DM';
    }
    // For user messages, prefer character name from message (multiplayer), then current player card, then fallback
    if (message.characterName) {
      return message.characterName;
    }
    if (message.playerName) {
      return message.playerName;
    }
    // Single-player: use current character name
    const card = this.playerCard();
    if (card?.name) {
      return card.name;
    }
    return 'You';
  }

  formatMessageContent(content: string, role?: string): string {
    if (!content) return '';
    const normalizedRole = (role || '').trim().toLowerCase();
    const isAssistant = normalizedRole === 'assistant';
    let src = content;

    // Normalize quotes trimming like original implementation
    if (src.startsWith('"') && src.endsWith('"')) {
      src = src.substring(1, src.length - 1);
    }

    // Normalize stray escape sequences before further processing
    src = this.normalizeEscapes(src);

    if (!isAssistant) {
      // Handle blind roll markers for user messages
      const startMarker = RollVisibilityService.BLIND_MARKER_START;
      const endMarker = RollVisibilityService.BLIND_MARKER_END;
      
      if (src.includes(startMarker) && src.includes(endMarker)) {
        // Process blind markers - either hide or reveal based on current visibility state
        const shouldHide = this.rollVisibility.shouldHideSentRolls();
        const markerRegex = new RegExp(
          this.escapeRegex(startMarker) + '([\\s\\S]*?)' + this.escapeRegex(endMarker),
          'g'
        );
        
        const processed = src.replace(markerRegex, (_match, innerContent) => {
          if (shouldHide) {
            // Render as hidden badge (greyed out)
            return '<span class="roll-hidden-badge" title="Roll result hidden">🎲 ???</span>';
          } else {
            // Reveal the actual content
            return innerContent;
          }
        });
        
        return this.toHtmlBreaks(this.escapeHtml(processed).replace(/&lt;span class=&quot;roll-hidden-badge&quot;.*?&gt;.*?&lt;\/span&gt;/g, (m) => {
          // Unescape the badge HTML we just inserted (including quotes)
          return m.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"');
        }));
      }
      
      return this.toHtmlBreaks(this.escapeHtml(src));
    }

    // Build regex helpers
    const pairRegex = this.buildAbilitySkillPairRegex();
    const { regex: skillRegex } = this.buildSkillRegex();
    const { regex: abilityRegex, abilities } = this.buildAbilityRegex();
    const { regex: saveRegex, abilityMap: saveAbilities } = this.buildSavingThrowRegex();
    const initRegex = this.buildInitiativeRegex();

    type InlineMatch = { start: number; end: number; html: string };
    const matches: InlineMatch[] = [];
    const addMatch = (start: number, end: number, html: string) => {
      if (start < 0 || end <= start) return;
      // Skip overlaps
      const overlaps = matches.some(m => !(end <= m.start || start >= m.end));
      if (!overlaps) matches.push({ start, end, html });
    };

    // 0) Explicit [[...]] roll tokens (highest priority)
    // V1 accepted forms:
    // [[Persuasion]]
    // [[Persuasion|dc=15]]
    // [[DEX save|dc=15]]
    // [[1d20+5]]
    try {
      const bracketRe = /\[\[([\s\S]*?)\]\]/g;
      let bm: RegExpExecArray | null;
      bracketRe.lastIndex = 0;
      while ((bm = bracketRe.exec(src)) !== null) {
        const start = bm.index;
        const end = start + bm[0].length;
        const overlaps = matches.some(x => !(end <= x.start || start >= x.end));
        if (overlaps) continue;

        const inner = (bm[1] || '').trim();
        if (!inner) continue;
        // Split label and optional params after '|'
        const [rawLabel, rawParams] = inner.split('|', 2);
        const label = (rawLabel || '').trim();
        const paramsStr = (rawParams || '').trim();

        // Parse params into a map: key=value, space-separated; allow quoted values
        const params: Record<string,string> = {};
        if (paramsStr) {
          const tokenRe = /(dc|adv|comment)\s*=\s*("([^"]*)"|'([^']*)'|[^\s]+)\b/gi;
          let pm: RegExpExecArray | null;
          while ((pm = tokenRe.exec(paramsStr)) !== null) {
            const k = pm[1].toLowerCase();
            const v = (pm[3] ?? pm[4] ?? pm[2] ?? '').replace(/^['"]|['"]$/g, '');
            params[k] = v;
          }
        }

        // Normalize adv to mode class
        const advNorm = (params['adv'] || '').toLowerCase();
        const mode: RollMode = advNorm === 'adv' || advNorm === 'advantage' ? 'ADVANTAGE' : advNorm === 'dis' || advNorm === 'disadvantage' ? 'DISADVANTAGE' : 'NORMAL';

        const dc = params['dc'] ? String(params['dc']).trim() : '';
        const comment = params['comment'] ? String(params['comment']).trim() : '';

        // Classify label
        const diceMatch = label.match(/^\s*(\d+)\s*[dD]\s*(\d+)(?:\s*([+-])\s*(\d+))?\s*$/);
        const saveMatch = label.match(/^\s*(STR|DEX|CON|INT|WIS|CHA|Strength|Dexterity|Constitution|Intelligence|Wisdom|Charisma)\s+(?:saving\s*throw|save)\s*$/i);
        const abilityOnlyMatch = label.match(/^\s*(STR|DEX|CON|INT|WIS|CHA|Strength|Dexterity|Constitution|Intelligence|Wisdom|Charisma)\s*$/i);

        let html = '';
        // Build visible label with optional ADV/DISADV prefix and comment/DC
        const safeLabel = this.escapeHtml(label);
        const safeComment = comment ? this.escapeHtml(comment) : '';
        const visibleParts: string[] = [];
        if (mode === 'ADVANTAGE') {
          visibleParts.push('(ADV)');
        } else if (mode === 'DISADVANTAGE') {
          visibleParts.push('(DISADV)');
        }
        if (safeComment) visibleParts.push(safeComment + ':');
        if (dc) visibleParts.push(`DC ${this.escapeHtml(dc)}`);
        visibleParts.push(safeLabel);
        const visibleText = visibleParts.join(' ');

        if (diceMatch) {
          // Encode notation in a class-safe format: 1d20+5 -> notation-1d20p5, 1d20-4 -> notation-1d20m4
          const encodedNotation = label.replace(/\+/g, 'p').replace(/-/g, 'm').replace(/\s+/g, '');
          // Build visible text with emoji for dice rolls: 🎲 1d20+5
          const diceVisibleParts: string[] = [];
          if (mode === 'ADVANTAGE') diceVisibleParts.push('(ADV)');
          else if (mode === 'DISADVANTAGE') diceVisibleParts.push('(DISADV)');
          if (safeComment) diceVisibleParts.push(safeComment + ':');
          if (dc) diceVisibleParts.push(`DC ${this.escapeHtml(dc)}`);
          diceVisibleParts.push(`🎲 ${safeLabel}`);
          const diceVisibleText = diceVisibleParts.join(' ');
          html = `<span class="roll-token kind-dice notation-${encodedNotation} mode-${mode.toLowerCase()}">${diceVisibleText}</span>`;
        } else if (saveMatch) {
          const abilRaw = saveMatch[1];
          const map: Record<string,string> = { 'strength':'str','dexterity':'dex','constitution':'con','intelligence':'int','wisdom':'wis','charisma':'cha','str':'str','dex':'dex','con':'con','int':'int','wis':'wis','cha':'cha' };
          const key = map[(abilRaw || '').toLowerCase()];
          if (!key) continue;
          const attrs: string[] = [];
          if (dc) attrs.push(`data-dc=\"${this.escapeHtml(dc)}\"`);
          if (comment) attrs.push(`data-comment=\"${this.escapeHtml(comment)}\"`);
          // Build visible text with emoji and modifier: 🎲 STR Save (+3)
          const saveMod = this.getSavingThrowModifier(key);
          const saveVisibleParts: string[] = [];
          if (mode === 'ADVANTAGE') saveVisibleParts.push('(ADV)');
          else if (mode === 'DISADVANTAGE') saveVisibleParts.push('(DISADV)');
          if (safeComment) saveVisibleParts.push(safeComment + ':');
          if (dc) saveVisibleParts.push(`DC ${this.escapeHtml(dc)}`);
          saveVisibleParts.push(`🎲 ${key.toUpperCase()} Save ${this.formatModifier(saveMod)}`);
          const saveVisibleText = saveVisibleParts.join(' ');
          html = `<span class=\"roll-token kind-savingthrow key-${key} mode-${mode.toLowerCase()}\" ${attrs.join(' ')}>${saveVisibleText}</span>`;
        } else if (label.match(/^\s*(roll\s+)?initiative\s*$/i)) {
          const initVisibleText = this.escapeHtml('Roll Initiative');
          html = `<span class=\"roll-token kind-initiative key-initiative mode-${mode.toLowerCase()}\">${initVisibleText}</span>`;
        } else if (abilityOnlyMatch) {
          const abilRaw = abilityOnlyMatch[1];
          const map: Record<string,string> = { 'strength':'str','dexterity':'dex','constitution':'con','intelligence':'int','wisdom':'wis','charisma':'cha','str':'str','dex':'dex','con':'con','int':'int','wis':'wis','cha':'cha' };
          const key = map[(abilRaw || '').toLowerCase()];
          if (!key) continue;
          const attrs: string[] = [];
          if (dc) attrs.push(`data-dc=\"${this.escapeHtml(dc)}\"`);
          if (comment) attrs.push(`data-comment=\"${this.escapeHtml(comment)}\"`);
          // Build visible text with emoji and modifier: 🎲 Strength (+2)
          const abilMod = this.getAbilityModifier(key);
          const abilFullName = this.abilityFullNames[key] || key.toUpperCase();
          const abilVisibleParts: string[] = [];
          if (mode === 'ADVANTAGE') abilVisibleParts.push('(ADV)');
          else if (mode === 'DISADVANTAGE') abilVisibleParts.push('(DISADV)');
          if (safeComment) abilVisibleParts.push(safeComment + ':');
          if (dc) abilVisibleParts.push(`DC ${this.escapeHtml(dc)}`);
          abilVisibleParts.push(`🎲 ${abilFullName} ${this.formatModifier(abilMod)}`);
          const abilVisibleText = abilVisibleParts.join(' ');
          html = `<span class=\"roll-token kind-ability key-${key} mode-${mode.toLowerCase()}\" ${attrs.join(' ')}>${abilVisibleText}</span>`;
        } else {
          // Ability(Skill) form inside brackets, e.g., "Strength (Athletics)" or "STR(Athletics)"
          const abilSkillMatch = label.match(/^\s*(STR|DEX|CON|INT|WIS|CHA|Strength|Dexterity|Constitution|Intelligence|Wisdom|Charisma)\s*\(\s*([^\)]+?)\s*\)\s*$/i);
          if (abilSkillMatch) {
            const skillNameRaw = (abilSkillMatch[2] || '').replace(/\s+/g, ' ').trim().toLowerCase();
            const skillKey = skillsDictionary[skillNameRaw];
            if (skillKey) {
              const attrs: string[] = [];
              if (dc) attrs.push(`data-dc=\"${this.escapeHtml(dc)}\"`);
              if (comment) attrs.push(`data-comment=\"${this.escapeHtml(comment)}\"`);
              // Build visible text with emoji and modifier: 🎲 Athletics (+5)
              const skillMod = this.getSkillModifier(skillKey);
              const skillFriendlyName = this.formatSkillName(skillKey);
              const skillVisibleParts: string[] = [];
              if (mode === 'ADVANTAGE') skillVisibleParts.push('(ADV)');
              else if (mode === 'DISADVANTAGE') skillVisibleParts.push('(DISADV)');
              if (safeComment) skillVisibleParts.push(safeComment + ':');
              if (dc) skillVisibleParts.push(`DC ${this.escapeHtml(dc)}`);
              skillVisibleParts.push(`🎲 ${skillFriendlyName} ${this.formatModifier(skillMod)}`);
              const skillVisibleText = skillVisibleParts.join(' ');
              html = `<span class=\"roll-token kind-skill key-${skillKey} mode-${mode.toLowerCase()}\" ${attrs.join(' ')}>${skillVisibleText}</span>`;
              addMatch(start, end, html);
              continue;
            }
          }

          // Try skill by friendly name
          const norm = label.replace(/\s+/g, ' ').trim().toLowerCase();
          const key = skillsDictionary[norm];
          if (key) {
            const attrs: string[] = [];
            if (dc) attrs.push(`data-dc=\"${this.escapeHtml(dc)}\"`);
            if (comment) attrs.push(`data-comment=\"${this.escapeHtml(comment)}\"`);
            // Build visible text with emoji and modifier: 🎲 Athletics (+5)
            const skillMod2 = this.getSkillModifier(key);
            const skillFriendlyName2 = this.formatSkillName(key);
            const skillVisibleParts2: string[] = [];
            if (mode === 'ADVANTAGE') skillVisibleParts2.push('(ADV)');
            else if (mode === 'DISADVANTAGE') skillVisibleParts2.push('(DISADV)');
            if (safeComment) skillVisibleParts2.push(safeComment + ':');
            if (dc) skillVisibleParts2.push(`DC ${this.escapeHtml(dc)}`);
            skillVisibleParts2.push(`🎲 ${skillFriendlyName2} ${this.formatModifier(skillMod2)}`);
            const skillVisibleText2 = skillVisibleParts2.join(' ');
            html = `<span class=\"roll-token kind-skill key-${key} mode-${mode.toLowerCase()}\" ${attrs.join(' ')}>${skillVisibleText2}</span>`;
          } else {
            // Try item/spell by ID suggestion (case-insensitive, spaces/dashes ignored). Prefer spells over items.
            const resolved = this.resolveEntityByKey(label);
            if (resolved && (resolved.kind === 'spell' || resolved.kind === 'item')) {
              const normalizedKey = this.normalizeEntityKey(label);
              const kindClass = resolved.kind === 'spell' ? 'kind-spell' : 'kind-item';
              const displayName = this.escapeHtml(String(resolved.kind === 'spell' ? (resolved.spell?.name || '') : (resolved.item?.name || '')) || '');
              // Build visible text with ADV/DISADV prefix, comment, DC, and item name
              const itemVisibleParts: string[] = [];
              if (mode === 'ADVANTAGE') itemVisibleParts.push('(ADV)');
              else if (mode === 'DISADVANTAGE') itemVisibleParts.push('(DISADV)');
              if (safeComment) itemVisibleParts.push(safeComment + ':');
              if (dc) itemVisibleParts.push(`DC ${this.escapeHtml(dc)}`);
              itemVisibleParts.push(displayName || this.escapeHtml(label));
              const text = itemVisibleParts.join(' ');
              html = `<span class=\"roll-token ${kindClass} key-${this.escapeHtml(normalizedKey)} mode-${mode.toLowerCase()}\">${text}</span>`;
            } else {
              // Unknown form; leave as plain text
              continue;
            }
          }
        }

        addMatch(start, end, html);
      }
    } catch {}

    /*
    // A) Ability(Skill) pairs — highest priority remains first
    // 1) Ability(Skill) pairs — highest priority
    {
      let m: RegExpExecArray | null;
      pairRegex.lastIndex = 0;
      while ((m = pairRegex.exec(src)) !== null) {
        const start = m.index;
        const end = start + m[0].length;
        const around = src.substring(Math.max(0, start - 40), Math.min(src.length, end + 40));
        const mode = this.inferMode(around);
        const rawSkillName = (m[0].match(/\(([^)]+)\)/)?.[1] || '').trim();
        const skillNameNorm = rawSkillName.replace(/\s+/g, ' ').toLowerCase();
        const keyMap: Record<string, string> = {
          'Acrobatics': 'acrobatics',
          'Animal Handling': 'animal_handling',
          'Arcana': 'arcana',
          'Athletics': 'athletics',
          'Deception': 'deception',
          'History': 'history',
          'Insight': 'insight',
          'Intimidation': 'intimidation',
          'Investigation': 'investigation',
          'Medicine': 'medicine',
          'Nature': 'nature',
          'Perception': 'perception',
          'Performance': 'performance',
          'Persuasion': 'persuasion',
          'Religion': 'religion',
          'Sleight of Hand': 'sleight_of_hand',
          'Stealth': 'stealth',
          'Survival': 'survival'
        };
        const keyMapLower: Record<string, string> = Object.fromEntries(
          Object.entries(keyMap).map(([k, v]) => [k.toLowerCase(), v])
        );
        const key = keyMapLower[skillNameNorm];
        // Roll token matching logs disabled to reduce console clutter
        if (!key) {
          continue;
        }
        addMatch(start, end, this.renderToken('skill', key, m[0], mode));
      }
    }

    // B) Saving throws
    {
      let m: RegExpExecArray | null;
      saveRegex.lastIndex = 0;
      while ((m = saveRegex.exec(src)) !== null) {
        const start = m.index;
        const end = start + m[0].length;
        const overlaps = matches.some(x => !(end <= x.start || start >= x.end));
        if (overlaps) continue;
        const around = src.substring(Math.max(0, start - 40), Math.min(src.length, end + 40));
        const mode = this.inferMode(around);
        const raw = m[0].replace(/\s+(saving\s+throw|save)$/i, '').trim();
        const key = (Object.entries(saveAbilities).find(([k, arr]) => arr.some(n => n.toLowerCase() === raw.toLowerCase()))?.[0] || '').toLowerCase();
        const finalKey = key as 'str'|'dex'|'con'|'int'|'wis'|'cha' | '';
        if (!finalKey) continue;
        const label = m[0];
        const safe = this.escapeHtml(label);
        const token = `<span class=\"roll-token kind-savingthrow key-${finalKey} mode-${mode.toLowerCase()}\">${safe}</span>`;
        addMatch(start, end, token);
      }
    }

    // C) Initiative
    {
      let m: RegExpExecArray | null;
      let initCount = 0;
      initRegex.lastIndex = 0;
      while ((m = initRegex.exec(src)) !== null) {
        const start = m.index;
        const end = start + m[0].length;
        const overlaps = matches.some(x => !(end <= x.start || start >= x.end));
        if (overlaps) continue;
        const around = src.substring(Math.max(0, start - 40), Math.min(src.length, end + 40));
        const mode = this.inferMode(around);
        const label = 'Roll Initiative';
        const safe = this.escapeHtml(label);
        const token = `<span class=\"roll-token kind-initiative key-initiative mode-${mode.toLowerCase()}\">${safe}</span>`;
        addMatch(start, end, token);
        initCount++;
      }
      if (this.debug && initCount > 0) {
        try {  } catch {}
      }
    }


    {
      let m: RegExpExecArray | null;
      skillRegex.lastIndex = 0;
      while ((m = skillRegex.exec(src)) !== null) {
        const start = m.index;
        const end = start + m[0].length;
        const overlaps = matches.some(x => !(end <= x.start || start >= x.end));
        if (overlaps) continue;
        const around = src.substring(Math.max(0, start - 40), Math.min(src.length, end + 40));
        const mode = this.inferMode(around);
        const matchedSkill = (m[1] || '').toLowerCase();
        const key = skillsDictionary[matchedSkill] || '';
        // Roll token matching logs disabled to reduce console clutter
        if (!key) {
          continue;
        }
        addMatch(start, end, this.renderToken('skill', key, m[0], mode));
      }
    }

    {
      let m: RegExpExecArray | null;
      abilityRegex.lastIndex = 0;
      while ((m = abilityRegex.exec(src)) !== null) {
        const start = m.index;
        const end = start + m[0].length;
        const overlaps = matches.some(x => !(end <= x.start || start >= x.end));
        if (overlaps) continue;
        const around = src.substring(Math.max(0, start - 40), Math.min(src.length, end + 40));
        const mode = this.inferMode(around);
        const raw = m[0].replace(/\s+(check|test|roll)$/i, '').toUpperCase();
        const key = Object.entries(abilities).find(([k, arr]) => arr.some(n => n.toUpperCase() === raw))?.[0] || '';
        // Roll token matching logs disabled to reduce console clutter
        if (!key) {
          continue;
        }
        addMatch(start, end, this.renderToken('ability', key, m[0], mode));
      }
    }

    */
    // Build final HTML: concatenate escaped gaps + raw tokens
    matches.sort((a, b) => a.start - b.start);
    let cursor = 0;
    let out = '';
    for (const m of matches) {
      if (cursor < m.start) {
        out += this.processMarkdown(this.escapeHtml(src.slice(cursor, m.start)));
      }
      out += m.html;
      cursor = m.end;
    }
    if (cursor < src.length) {
      out += this.processMarkdown(this.escapeHtml(src.slice(cursor)));
    }

    out = out.replace(/\n|\\n/g, '<br>').replace(/\t/g, '    ');
    // Removed verbose per-message logging to reduce console noise
    return out;
  }

  private getBasePrompt(): string { return ''; }

  handleTextareaEnter(event: Event): void {
    const keyboardEvent = event as KeyboardEvent;
    if (keyboardEvent.shiftKey) {
      return;
    }
    if (this.isChainInFlight()) {
      this.blockIfChainActive('Send a new message');
      return;
    }
    event.preventDefault();
    this.sendMessage();
  }

  // ===== AUDIO RECORDING FOR SPEECH-TO-TEXT =====
  
  onMicDown(event: Event): void {
    event.preventDefault();
    if (this.isLoading() || this.isChainInFlight() || this.isTranscribing()) {
      return;
    }
    // Stop any TTS autoplay when user starts recording
    this.cancelAutoplay();
    this.audioService.startRecording().then(started => {
      if (!started) {
        const error = this.audioService.error();
        if (error) {
          this.messageService.add({
            severity: 'warn',
            summary: 'Microphone Error',
            detail: error
          });
        }
      }
    });
  }

  onMicUp(event: Event): void {
    event.preventDefault();
    if (!this.isRecording()) {
      return;
    }
    this.processRecording();
  }

  onMicLeave(event: Event): void {
    // If mouse leaves while recording, treat as release
    if (this.isRecording()) {
      this.processRecording();
    }
  }

  private async processRecording(): Promise<void> {
    const result = await this.audioService.stopRecording();
    
    if (!result) {
      // Recording was too short (< 1s) or failed - already handled by service
      return;
    }

    this.isTranscribing.set(true);

    try {
      const base64 = await this.audioService.blobToBase64(result.blob);
      
      this.chatService.transcribeAudio(base64, result.mimeType)
        .pipe(take(1))
        .subscribe({
          next: (response) => {
            this.isTranscribing.set(false);
            if (response.text && response.text.trim()) {
              // Append to existing input with newline if there's already text
              if (this.userInput.trim()) {
                this.userInput = this.userInput.trimEnd() + '\n' + response.text.trim();
              } else {
                this.userInput = response.text.trim();
              }
            } else {
              this.messageService.add({
                severity: 'info',
                summary: 'No speech detected',
                detail: 'Could not transcribe any speech from the recording.'
              });
            }
          },
          error: (err) => {
            this.isTranscribing.set(false);
            console.error('[DndChat] Transcription error:', err);
            this.messageService.add({
              severity: 'error',
              summary: 'Transcription Failed',
              detail: err.message || 'Failed to transcribe audio. Please try again.'
            });
          }
        });
    } catch (err) {
      this.isTranscribing.set(false);
      console.error('[DndChat] Failed to process recording:', err);
      this.messageService.add({
        severity: 'error',
        summary: 'Recording Error',
        detail: 'Failed to process the recording. Please try again.'
      });
    }
  }

  // ===== END AUDIO RECORDING =====

  // ===== TEXT-TO-SPEECH =====
  
  /**
   * Speak a message using TTS.
   * If already speaking this message, stops playback.
   */
  speakMessage(message: ChatMessage): void {
    // Ensure message has an ID for consistent TTS tracking
    // This ID is used both in the template comparison and service tracking
    if (!message.id) {
      message.id = crypto.randomUUID();
    }
    const messageId = message.id;
    
    // If already playing this message, stop it
    if (this.ttsService.isPlayingMessage(messageId)) {
      this.ttsService.stop();
      return;
    }
    
    // Extract plain text from message content (strip any JSON formatting)
    let textToSpeak = message.content || '';
    
    // Try to parse as JSON and extract the message field
    try {
      const stripped = stripMarkdownJson(textToSpeak);
      const candidate = extractFirstJsonObject(stripped) ?? stripped;
      const parsed = JSON.parse(candidate);
      if (parsed && typeof parsed === 'object' && parsed.message) {
        textToSpeak = parsed.message;
      }
    } catch {
      // Not JSON, use content as-is
    }
    
    // Strip HTML tags for cleaner speech
    textToSpeak = textToSpeak.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
    
    if (!textToSpeak) {
      this.messageService.add({
        severity: 'warn',
        summary: 'Nothing to speak',
        detail: 'This message has no text content.'
      });
      return;
    }
    
    // Check text length limit
    if (textToSpeak.length > TtsService.MAX_TEXT_LENGTH) {
      this.messageService.add({
        severity: 'warn',
        summary: 'Text too long',
        detail: `Message exceeds ${TtsService.MAX_TEXT_LENGTH} characters. TTS is limited to shorter messages.`
      });
      return;
    }
    
    // Use streaming TTS for real-time audio
    this.ttsService.speakMessageStreaming(textToSpeak, messageId).catch(err => {
      console.error('[TTS] Streaming TTS error:', err);
      // Fallback to non-streaming TTS if streaming fails
      console.log('[TTS] Falling back to non-streaming TTS');
      this.ttsService.speakMessage(textToSpeak, messageId);
    });
  }
  
  /**
   * Get the appropriate icon for the TTS button based on state.
   */
  getTtsIcon(message: ChatMessage): string {
    const messageId = message.id ?? '';
    const isThisMessage = this.ttsService.playingMessageId() === messageId;
    
    // Synthesizing (non-streaming) or streaming connection
    if (isThisMessage && (this.ttsService.isSynthesizing() || this.ttsService.isStreaming())) {
      return 'pi-spin pi-spinner';
    }
    // Currently playing (streaming or non-streaming)
    if (this.ttsService.isPlayingMessage(messageId)) {
      return 'pi-stop';
    }
    return 'pi-volume-up';
  }
  
  /**
   * Trigger TTS autoplay for a newly arrived assistant message.
   * Stops any current playback, waits 2 seconds, then starts the new message.
   */
  private triggerAutoplay(message: ChatMessage): void {
    // Check if autoplay is enabled
    if (!this.ttsSettings.isEnabled() || !this.ttsSettings.isAutoplay()) {
      return;
    }
    
    // Only autoplay assistant messages
    if (message.role !== 'assistant') {
      return;
    }
    
    // Clear any pending autoplay timeout
    if (this.autoplayTimeoutId) {
      clearTimeout(this.autoplayTimeoutId);
      this.autoplayTimeoutId = null;
    }
    
    // Check if currently playing something
    const wasPlaying = this.ttsService.isPlaying() || this.ttsService.isSynthesizing() || this.ttsService.isStreaming();
    
    if (wasPlaying) {
      // Stop current playback
      this.ttsService.stop();
      // Wait 2 seconds before starting new autoplay
      this.autoplayTimeoutId = setTimeout(() => {
        this.autoplayTimeoutId = null;
        this.speakMessage(message);
      }, 2000);
    } else {
      // No current playback, start immediately
      this.speakMessage(message);
    }
  }
  
  /**
   * Cancel any pending autoplay (e.g., when user starts recording).
   */
  private cancelAutoplay(): void {
    if (this.autoplayTimeoutId) {
      clearTimeout(this.autoplayTimeoutId);
      this.autoplayTimeoutId = null;
    }
    // Also stop any current TTS playback
    this.ttsService.stop();
  }
  
  // ===== END TEXT-TO-SPEECH =====

  private blockIfChainActive(action?: string): boolean {
    if (!this.isChainInFlight()) {
      return false;
    }
    const detail = action
      ? `${action} is unavailable while the previous turn finishes.`
      : 'Previous turn is still processing. Please wait.';
    this.messageService.add({
      severity: 'info',
      summary: 'Please wait',
      detail
    });
    return true;
  }

  private resetChainState(cancelBackend = false, preserveSnapshot = false, useBeacon = false): void {
    const activeJobId = this.currentJobId;
    this.currentJobId = null;
    this.isNarrativeStreaming.set(false);
    this.isChainInFlight.set(false);
    this.chainProgressStage.set(null);
    this.chainError.set(null);
    if (cancelBackend && activeJobId) {
      if (useBeacon) {
        try { this.chatService.cancelChatJobBeacon(activeJobId); } catch {}
      } else {
        try {
          this.chatService.cancelChatJob(activeJobId)
            .pipe(take(1))
            .subscribe({ next: () => {}, error: () => {} });
        } catch {}
      }
    }
    this.stopProgressPolling();
    this.clearWatchdog();
    this.lastProgressResultSignature = null;
    if (!preserveSnapshot) {
      this.lastUserRequestSnapshot = null;
    }
  }

  sendMessage(): void {
    const hasText = this.userInput.trim();
    const rolls = this.pendingRolls();
    const hasRolls = rolls.length > 0;
    
    // Need either text or pending rolls to send
    if (!hasText && !hasRolls) return;
    
    // In multiplayer mode, queue the message instead of sending directly
    if (this.multiplayerState.isMultiplayer()) {
      this.queueMultiplayerMessage();
      return;
    }
    
    if (this.blockIfChainActive('Send a new message')) return;

    // Ensure no ambiguity: commit any pending stat changes before serializing state
    this.pendingStats.acceptAll();

    // Build message content: user text + pending rolls (if any)
    let messageContent = this.userInput.trim();
    
    if (hasRolls) {
      // For full-blind mode, wrap each roll in markers to hide the result
      const shouldHide = this.rollVisibility.shouldHideSentRolls();
      const rollsText = rolls.map(r => {
        if (shouldHide) {
          // Store label for display, wrap description in blind markers
          return `${r.label}: ${this.rollVisibility.wrapInBlindMarkers(r.description)}`;
        }
        return r.description;
      }).join('\n');
      messageContent = messageContent
        ? `${messageContent}\n---\n${rollsText}`
        : rollsText;
    }

    this.pushMessage({
      content: messageContent,
      role: 'user'
    });
    this.saveMessageToHistory(JSON.stringify(this.messages));
    this.autoSaveSnapshot();

    // Clear both user input and pending rolls
    this.userInput = '';
    this.pendingRolls.set([]);
    this.expandedRollIds.set(new Set());
    this.isLoading.set(true);
    
    // Retain focus on chat input so user can pre-type next message
    this.focusChatInput();
    this.isNarrativeStreaming.set(true);
    this.chainError.set(null);

    // System JSON rules and player preferences are injected by backend now

    const userPrompt = `
      **Game Context (History):**
      ${JSON.stringify(this.buildOutgoingHistory())}
      ---
      Previous summary: ${JSON.stringify(this.buildLightSummary())}
    `;

    const messages: ChatMessage[] = [];
    messages.push({ role: 'user', content: userPrompt });

    // Backend handles all system prompts; no system message sent from FE

    const prefsPayload = this.preferencesService.consumeDirtyPayload();
    const synopsisPayload = this.synopsisService.consumeDirtyPayload();
    const storyNotesPayload = this.storyNotesService.consumeDirtyPayload();
    const merged: any = { };
    if (prefsPayload) Object.assign(merged, prefsPayload);
    if (synopsisPayload) Object.assign(merged, synopsisPayload);
    if (storyNotesPayload) Object.assign(merged, storyNotesPayload);
    const requestOptions = (Object.keys(merged).length ? merged : undefined);
    this.rememberRequestSnapshot(messages, requestOptions, this.sessionZeroMode());
    const send$ = this.sessionZeroMode()
      ? this.chatService.sendSessionZero(messages, requestOptions)
      : this.chatService.sendMessage(messages, requestOptions);

    send$
      .pipe(
        tap(turn => {
          this.handleAssistantTurn(turn);
        }),
        switchMap(turn => {
          const count = this.messages?.length ?? 0;
          return this.resolveGenerateSummeryObservble(count, turn.raw);
        }),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          this.isLoading.set(false);
          this.isNarrativeStreaming.set(false);
        })
      )
      .subscribe();
  }

  /**
   * Queue a message for multiplayer turn processing.
   * Instead of sending directly to the AI, queues the message for when all players are ready.
   */
  private queueMultiplayerMessage(): void {
    const hasText = this.userInput.trim();
    const rolls = this.pendingRolls();
    const hasRolls = rolls.length > 0;

    // Build message text
    let messageText = this.userInput.trim();

    // Build dice roll if present (attach to message)
    let diceRoll: DiceRoll | undefined;
    if (hasRolls && rolls.length > 0) {
      // Take the first roll for the dice roll data
      const firstRoll = rolls[0];
      // Parse result from description (format: "Label: X (dice)")
      const match = firstRoll.description.match(/:\s*(\d+)/);
      const result = match ? parseInt(match[1], 10) : 0;
      diceRoll = {
        type: firstRoll.type,
        result: result,
        description: firstRoll.label
      };
      
      // If there are multiple rolls, append them to the text
      if (rolls.length > 1) {
        const rollsText = rolls.slice(1).map(r => r.description).join('\n');
        messageText = messageText ? `${messageText}\n${rollsText}` : rollsText;
      }
    }

    // Queue via WebSocket
    this.wsService.queueMessage(messageText, diceRoll);

    // Clear input and pending rolls
    this.userInput = '';
    this.pendingRolls.set([]);
    this.expandedRollIds.set(new Set());
    
    // Retain focus on chat input
    this.focusChatInput();
    
    console.log('[Multiplayer] Queued message:', messageText, diceRoll);
  }

  /**
   * Delete a queued multiplayer message.
   */
  deleteQueuedMessage(messageId: string): void {
    this.wsService.deleteMessage(messageId);
  }

  private sendKickoffAfterSessionZero(kickoff: string): void {
    console.log('[SESSION0_DEBUG] 📨 sendKickoffAfterSessionZero() called');
    if (this.blockIfChainActive('Send kickoff')) {
      console.log('[SESSION0_DEBUG] ⚠️ Chain active, returning early');
      return;
    }
    // Ensure pending stat changes are committed before serializing state
    this.pendingStats.acceptAll();

    this.isLoading.set(true);
    // Dismiss the session0 finish overlay - normal loading state takes over
    this.sessionZeroFinishPending = false;

    const userPrompt = `
      **Game Context (History):**
      ${JSON.stringify(this.buildOutgoingHistory())}
      ---
      Kickoff: ${kickoff}
      Previous summary: ${JSON.stringify(this.buildLightSummary())}
    `;

    const messages: ChatMessage[] = [{ role: 'user', content: userPrompt }];

    const prefsPayload = this.preferencesService.consumeDirtyPayload();
    const synopsisPayload = this.synopsisService.consumeDirtyPayload();
    const storyNotesPayload = this.storyNotesService.consumeDirtyPayload();
    const merged: any = { };
    if (prefsPayload) Object.assign(merged, prefsPayload);
    if (synopsisPayload) Object.assign(merged, synopsisPayload);
    if (storyNotesPayload) Object.assign(merged, storyNotesPayload);

    this.isNarrativeStreaming.set(true);
    this.chainError.set(null);
    const requestOptions = (Object.keys(merged).length ? merged : undefined);
    this.rememberRequestSnapshot(messages, requestOptions, this.sessionZeroMode());
    console.log('[SESSION0_DEBUG] 🌐 Sending kickoff message to backend...');
    this.chatService.sendMessage(messages, requestOptions)
      .pipe(
        tap(turn => {
          console.log('[SESSION0_DEBUG] 📥 tap() received turn from backend, calling handleAssistantTurn');
          console.log('[SESSION0_DEBUG] Turn raw content preview:', turn?.raw?.content?.substring(0, 100));
          this.handleAssistantTurn(turn);
          console.log('[SESSION0_DEBUG] ✅ handleAssistantTurn completed, messages count:', this.messages?.length);
          console.log('[SESSION0_DEBUG] Last message role:', this.messages?.[this.messages.length - 1]?.role);
        }),
        switchMap(turn => {
          console.log('[SESSION0_DEBUG] switchMap() - resolving summary observable');
          const count = this.messages?.length ?? 0;
          return this.resolveGenerateSummeryObservble(count, turn.raw);
        }),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          console.log('[SESSION0_DEBUG] finalize() called - setting loading to false');
          this.isLoading.set(false);
          this.isNarrativeStreaming.set(false);
        })
      )
      .subscribe({
        next: () => {
          console.log('[SESSION0_DEBUG] 🎯 subscribe.next() - pipe completed successfully');
          console.log('[SESSION0_DEBUG] Messages count before save:', this.messages?.length);
          console.log('[SESSION0_DEBUG] Last 2 messages:', this.messages?.slice(-2).map(m => ({ role: m.role, contentLen: m.content?.length })));
          // Save snapshot and navigate to campaign route only after successful save
          this.autoSaveSnapshotThen(() => {
            console.log('[SESSION0_DEBUG] 🧭 autoSaveSnapshotThen callback - navigating to campaign route');
            this.navigateToCampaignRoute(true);
          });
        },
        error: (err) => {
          console.error('[SESSION0_DEBUG] ❌ subscribe.error() - Kickoff failed', err);
        }
      });
  }

  private sendNewCampaignKickoff(kickoff: string): void {
    if (this.blockIfChainActive('Send kickoff')) {
      return;
    }
    // Ensure pending stat changes are committed before serializing state
    this.pendingStats.acceptAll();
    this.triggerInitialSaveIfMissing();

    this.isLoading.set(true);

    const userPrompt = `
      **Game Context (History):**
      ${JSON.stringify(this.buildOutgoingHistory())}
      ---
      Kickoff: ${kickoff}
      Previous summary: ${JSON.stringify(this.buildLightSummary())}
    `;

    const messages: ChatMessage[] = [{ role: 'user', content: userPrompt }];

    // On first normal turn, always send preferences, synopsis, and storyNotes if available
    const preferences = (this.preferencesService.getPreferences() || '').slice(0, 30000).trim();
    const synopsis = (this.synopsisService.getSynopsis() || '').slice(0, 30000).trim();
    const storyNotes = (this.storyNotesService.getStoryNotes() || '').slice(0, 2000).trim();
    const payload: any = { preferencesUpdated: true, preferences };
    if (synopsis) { payload.synopsisUpdated = true; payload.synopsis = synopsis; }
    if (storyNotes) { payload.storyNotesUpdated = true; payload.storyNotes = storyNotes; }

    this.isNarrativeStreaming.set(true);
    this.chainError.set(null);
    this.rememberRequestSnapshot(messages, payload, false);
    this.chatService.sendMessage(messages, payload)
      .pipe(
        tap(turn => {
          this.handleAssistantTurn(turn);
        }),
        switchMap(turn => {
          const count = this.messages?.length ?? 0;
          return this.resolveGenerateSummeryObservble(count, turn.raw);
        }),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          this.isLoading.set(false);
          this.isNarrativeStreaming.set(false);
          this.autoSaveSnapshot();
        })
      )
      .subscribe();
  }

  private kickoffNewCampaignIfFlagged(): void {
    try {
      const flagged = (typeof sessionStorage !== 'undefined') ? (sessionStorage.getItem('NEW_CAMPAIGN_KICKOFF') || '') : '';
      if (!flagged) return;
      // Consume the flag immediately to avoid duplicate sends
      try { sessionStorage.removeItem('NEW_CAMPAIGN_KICKOFF'); } catch {}
      if (this.sessionZeroMode()) return;
      if (Array.isArray(this.messages) && this.messages.length > 0) return;
      this.phaseTracker.setPhase('create');
      const kickoff = "I'd like to create a new character for this adventure.";
      this.sendNewCampaignKickoff(kickoff);
    } catch {}
  }

  private initializePhaseFromRoute(): void {
    const pathPhase = this.sessionZeroMode() ? 'session0' : null;
    const stored = this.phaseTracker.getPhase();
    if (pathPhase === 'session0') {
      if (stored !== 'session0') {
        this.phaseTracker.setPhase('session0');
      }
      return;
    }
    if (!stored) {
      this.phaseTracker.setPhase('play');
      return;
    }
    if (stored === 'quiz') {
      void this.router.navigate([RouteNames.sessionZeroQuiz]);
      return;
    }
    if (stored === 'session0') {
      this.navigateToSessionZeroRoute();
    }
  }

  private getCurrentPath(): string {
    try {
      return window?.location?.pathname ?? '';
    } catch {
      return '';
    }
  }

  private embedPhaseMetadata(text: string, phase: CampaignPhase | null): string {
    const withoutMarker = (text || '').replace(/<!--phase:(create|quiz|session0|play)-->\s*/i, '').trimStart();
    if (!phase) {
      return withoutMarker;
    }
    const marker = `<!--phase:${phase}-->`;
    return withoutMarker ? `${marker}\n${withoutMarker}` : marker;
  }

  private stripPhaseMetadata(text: string | null | undefined): { value: string; phase: CampaignPhase | null } {
    if (!text) {
      return { value: '', phase: null };
    }
    const match = text.match(/<!--phase:(create|quiz|session0|play)-->/i);
    if (!match) {
      return { value: text, phase: null };
    }
    const value = text.replace(/<!--phase:(create|quiz|session0|play)-->\s*/i, '').trimStart();
    const phase = match[1] ? (match[1].toLowerCase() as CampaignPhase) : null;
    return { value, phase };
  }

  private resolveGenerateSummeryObservble(count: number, result: ChatMessage): Observable<ChatMessage> {
    

    // Summary triggering is now handled in checkAndTriggerSummaryIfNeeded() after every message is added
    // This method is kept for backward compatibility but no longer handles summary logic
    return of(result);
  }

  private handleAssistantTurn(turn: ChatTurnResponse, options?: { pushMessage?: boolean; skipStateUpdate?: boolean }): void {
    console.log('[SESSION0_DEBUG] 🔄 handleAssistantTurn START, options:', options);
    // CRITICAL: Reset streaming state IMMEDIATELY when response arrives
    // This prevents infinite "Writing the story..." if any code below throws
    this.isNarrativeStreaming.set(false);

    const parsedAnswer = this.ensureAssistantPayload(turn);
    const role = turn?.raw?.role || 'assistant';
    // Prefer narrativeMessage (has proper \n line breaks) over message (flattened text)
    const displayMessage = typeof parsedAnswer.narrativeMessage === 'string'
      ? parsedAnswer.narrativeMessage
      : (typeof parsedAnswer.message === 'string'
        ? parsedAnswer.message
        : (turn?.raw?.content || ''));
    console.log('[SESSION0_DEBUG] displayMessage preview:', displayMessage?.substring(0, 100));
    const shouldPush = options?.pushMessage !== false;
    const shouldUpdateState = options?.skipStateUpdate !== true;
    console.log('[SESSION0_DEBUG] shouldPush:', shouldPush, 'shouldUpdateState:', shouldUpdateState);

    // Only auto-accept pending changes when processing a NEW assistant turn (pushMessage=true).
    // Skip when handling incremental WebSocket updates (editor/creator results) to allow
    // user confirmation of hp/exp/currency changes before they're committed.
    if (shouldPush) {
      try {
        this.pendingStats.acceptAll();
      } catch (e) {
        console.warn('[handleAssistantTurn] pendingStats.acceptAll() failed:', e);
      }
    }

    try {
      if (shouldPush) {
        this.pushMessage({
          content: displayMessage,
          role
        });
        // Trigger TTS autoplay for new assistant messages
        if (role === 'assistant') {
          const newMessage = this.messages[this.messages.length - 1];
          if (newMessage) {
            this.triggerAutoplay(newMessage);
          }
        }
      }
      this.saveMessageToHistory(JSON.stringify(this.messages));
      if (shouldUpdateState) {
        this.updateChainStateForJob(parsedAnswer?.jobId);
      }
      this.autoSaveSnapshot();
      // Persist display message and current player card snapshot to backend
      if (shouldPush) {
        try {
          const userText = this.messages.length >= 2 ? this.messages[this.messages.length - 2]?.content : '';
          const assistantText = displayMessage || '';
          const snapshot = this.playerCard();
          const sanitized = snapshot ? this.playerCardStateService.getSanitizedPlayerCardForBackend(snapshot as any) : null;
          this.chatService.logTurn(userText, assistantText, sanitized || snapshot).subscribe({ next: () => {}, error: () => {} });
        } catch {}
      }

      const newCardFromAI = parsedAnswer.playerCard
        ? { ...(parsedAnswer.playerCard as Record<string, any>) }
        : null;
      const playerCardDelta = parsedAnswer.playerCardDelta;
      const hasDelta = playerCardDelta && typeof playerCardDelta === 'object';

      // Ensure player card state is up to date before applying delta
      this.ensurePlayerCardInitialized();

      const currentCard = this.playerCard();
      // Snapshots BEFORE mutation for change summaries (names on deletes)
      const prevLoot: any[] = Array.isArray((currentCard as any)?.loot) ? [ ...((currentCard as any).loot) ] : [];
      const prevSpells: any[] = Array.isArray((currentCard as any)?.spells) ? [ ...((currentCard as any).spells) ] : [];
      const finalUpdatedCard = { ...currentCard } as PlayerCard;

      // Only update player card if newCardFromAI is not null
      if (newCardFromAI) {
        // Inventory/spell changes must always come from playerCardDelta; never trust top-level arrays
        delete (newCardFromAI as any).loot;
        delete (newCardFromAI as any).spells;

        // Strings: ignore empty; Numbers: require typeof number
        if (typeof newCardFromAI.name === 'string' && newCardFromAI.name.trim()) {
          finalUpdatedCard.name = newCardFromAI.name;
        }
        if (typeof newCardFromAI.race === 'string' && newCardFromAI.race.trim()) {
          finalUpdatedCard.race = newCardFromAI.race;
        }
        if (typeof newCardFromAI.class === 'string' && newCardFromAI.class.trim()) {
          (finalUpdatedCard as any).class = newCardFromAI.class;
        }
        if (typeof newCardFromAI.level === 'number') {
          finalUpdatedCard.level = newCardFromAI.level;
        }
        if (newCardFromAI && typeof newCardFromAI.skills === 'object' && newCardFromAI.skills !== null) {
          const mergedSkills: any = { ...(finalUpdatedCard.skills || {}) };
          const incomingSkills: any = newCardFromAI.skills;
          Object.keys(incomingSkills).forEach(key => {
            const incoming = incomingSkills[key];
            if (incoming && typeof incoming === 'object') {
              const base = mergedSkills[key] && typeof mergedSkills[key] === 'object' ? mergedSkills[key] : {};
              mergedSkills[key] = {
                ...base,
                ...incoming
              };
            } else {
              mergedSkills[key] = incoming;
            }
          });
          finalUpdatedCard.skills = mergedSkills;
        }
        if (newCardFromAI && typeof newCardFromAI.abilities === 'object' && newCardFromAI.abilities !== null && !Array.isArray(newCardFromAI.abilities)) {
          const mergedAbilities: any = { ...(finalUpdatedCard.abilities || {}) };
          const incomingAbilities: any = newCardFromAI.abilities;
          Object.keys(incomingAbilities).forEach(key => {
            const incomingVal = (incomingAbilities as any)[key];
            if (typeof incomingVal === 'number' && Number.isFinite(incomingVal)) {
              (mergedAbilities as any)[key] = incomingVal;
            }
          });
          (finalUpdatedCard as any).abilities = mergedAbilities;
        }
        if (newCardFromAI && typeof newCardFromAI.savingThrows === 'object' && newCardFromAI.savingThrows !== null && !Array.isArray(newCardFromAI.savingThrows)) {
          const mergedSavingThrows: any = { ...(finalUpdatedCard.savingThrows || {}) };
          const incomingSavingThrows: any = newCardFromAI.savingThrows;
          Object.keys(incomingSavingThrows).forEach(key => {
            const incoming = (incomingSavingThrows as any)[key];
            if (incoming && typeof incoming === 'object') {
              const base = mergedSavingThrows[key] && typeof mergedSavingThrows[key] === 'object' ? mergedSavingThrows[key] : {};
              mergedSavingThrows[key] = {
                ...base,
                ...incoming
              };
            }
          });
          (finalUpdatedCard as any).savingThrows = mergedSavingThrows;
        }
        // ignore legacy notes field from AI
        if (typeof newCardFromAI.isUpdated === 'boolean') {
          finalUpdatedCard.isUpdated = newCardFromAI.isUpdated;
        }
        if (typeof newCardFromAI?.chargesLog === 'string') {
          (finalUpdatedCard as any).chargesLog = newCardFromAI.chargesLog;
        }
        if (typeof newCardFromAI?.consumablesLog === 'string') {
          (finalUpdatedCard as any).consumablesLog = newCardFromAI.consumablesLog;
        }

      }

      // Apply delta-based updates for loot and spells if provided
      // Prepare change summary accumulators BEFORE applying delta
      const changesRaw: Array<{ kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; oldQty?: number; newQty?: number; description?: string }> = [];
      // Pending quantity changes (not applied immediately - user must accept)
      const pendingQuantityChanges: Array<{ itemId: string; name: string; oldQty: number; newQty: number; description?: string }> = [];
      if (hasDelta) {
        const ensureArray = <T>(arr: T[] | undefined | null): T[] => Array.isArray(arr) ? arr : [];
        finalUpdatedCard.loot = ensureArray((finalUpdatedCard as any).loot) as any;
        finalUpdatedCard.spells = ensureArray((finalUpdatedCard as any).spells) as any;

        // Case-insensitive compare helper
        const fold = (s: any) => (typeof s === 'string' ? s.trim().toLowerCase() : '');

        // Apply chargesOverviewDelta (top-level charges delta) before other upserts
        try {
          const deltas: Array<{ id: string; effectId: string; used: number }> = Array.isArray((playerCardDelta as any)?.chargesOverviewDelta)
            ? (playerCardDelta as any).chargesOverviewDelta
            : [];
          if (deltas.length) {
            const cardNow = (finalUpdatedCard as any) as PlayerCard;
            const level = Number((cardNow as any)?.level ?? 1);
            const abilityMods = this.playerCardStateService.serverMechanics$()?.abilityModifiers
              || this.playerCardStateService.abilityModifiers$();
            const pb = this.playerCardStateService.getProficiencyBonus(level);

            const applyToSpell = (sp: any, effId: string, nextUsed: number) => {
              const nextEff = (Array.isArray(sp?.effects) ? sp.effects : []).map((e: any) => {
                if (e?.id !== effId) return e;
                const max = this.chargesService.computeMax((e?.properties || {}), { level, abilityModifiers: abilityMods || {}, proficiencyBonus: pb });
                if (max === 'unlimited') return e;
                const m = Number(max || 0);
                if (!Number.isFinite(m) || m <= 0) return e;
                const clamped = Math.max(0, Math.min(Number(nextUsed || 0), m));
                return { ...e, properties: { ...(e.properties || {}), chargesUsed: clamped } };
              });
              return { ...sp, effects: nextEff };
            };
            const applyToItem = (it: any, effId: string, nextUsed: number) => {
              const props = (it?.properties || {});
              const effs = Array.isArray(props?.effects) ? props.effects : [];
              const nextEffs = effs.map((e: any) => {
                if (e?.id !== effId) return e;
                const max = this.chargesService.computeMax((e?.properties || {}), { level, abilityModifiers: abilityMods || {}, proficiencyBonus: pb });
                if (max === 'unlimited') return e;
                const m = Number(max || 0);
                if (!Number.isFinite(m) || m <= 0) return e;
                const clamped = Math.max(0, Math.min(Number(nextUsed || 0), m));
                return { ...e, properties: { ...(e.properties || {}), chargesUsed: clamped } };
              });
              return { ...it, properties: { ...props, effects: nextEffs } };
            };

            let nextSpells: any[] = Array.isArray((finalUpdatedCard as any).spells) ? ([...(finalUpdatedCard as any).spells] as any[]) : [];
            let nextLoot: any[] = Array.isArray((finalUpdatedCard as any).loot) ? ([...(finalUpdatedCard as any).loot] as any[]) : [];

            for (const d of deltas) {
              const targetId = fold((d as any)?.id);
              const effId = String((d as any)?.effectId || '').trim();
              const nextUsed = Number((d as any)?.used);
              if (!targetId || !effId || !Number.isFinite(nextUsed)) continue;

              let applied = false;
              // Try spells by id_suggestion
              const sIdx = nextSpells.findIndex((s: any) => fold((s?.id_suggestion || '').toString()) === targetId);
              if (sIdx >= 0) {
                nextSpells[sIdx] = applyToSpell(nextSpells[sIdx], effId, nextUsed);
                applied = true;
              }
              if (!applied) {
                // Try loot by item_id_suggestion or id_suggestion
                const lIdx = nextLoot.findIndex((it: any) => {
                  const idA = fold((it?.item_id_suggestion || '').toString());
                  const idB = fold((it?.id_suggestion || '').toString());
                  return idA === targetId || idB === targetId;
                });
                if (lIdx >= 0) {
                  nextLoot[lIdx] = applyToItem(nextLoot[lIdx], effId, nextUsed);
                  applied = true;
                }
              }

              // Unknown entries are ignored silently
            }

            (finalUpdatedCard as any).spells = nextSpells as any;
            (finalUpdatedCard as any).loot = nextLoot as any;
          }
        } catch {}

        // Build maps from previous state for quick lookup of names by id
        const prevLootById = new Map<string, any>();
        for (const it of prevLoot) {
          const id = ((it?.item_id_suggestion || it?.id_suggestion || '').toString()).trim();
          if (id) prevLootById.set(fold(id), it);
        }
        const prevSpellsById = new Map<string, any>();
        for (const sp of prevSpells) {
          const id = ((sp?.id_suggestion || '').toString()).trim();
          if (id) prevSpellsById.set(fold(id), sp);
        }

        // 1) Deletions first
        const lootDeleteIds: string[] = Array.isArray(playerCardDelta.lootDeleteIds) ? playerCardDelta.lootDeleteIds : [];
        if (lootDeleteIds.length) {
          const delSet = new Set(lootDeleteIds.map(fold));
          // Summarize BEFORE deletion (name resolution from prev)
          for (const rawId of lootDeleteIds) {
            const k = fold(rawId);
            const ref = prevLootById.get(k);
            const name = String(ref?.name || rawId).trim();
            const description = ref?.description ? String(ref.description).trim() : undefined;
            changesRaw.push({ kind: 'item', op: 'delete', name, description });
          }
          finalUpdatedCard.loot = (finalUpdatedCard.loot || []).filter((item: any) => {
            const id = (item?.item_id_suggestion || item?.id_suggestion || '').toString();
            return !delSet.has(fold(id));
          });
        }

        const spellsDeleteIds: string[] = Array.isArray(playerCardDelta.spellsDeleteIds) ? playerCardDelta.spellsDeleteIds : [];
        if (spellsDeleteIds.length) {
          const delSet = new Set(spellsDeleteIds.map(fold));
          // Summarize BEFORE deletion (name resolution from prev)
          for (const rawId of spellsDeleteIds) {
            const k = fold(rawId);
            const ref = prevSpellsById.get(k);
            const name = String(ref?.name || rawId).trim();
            const description = ref?.description ? String(ref.description).trim() : undefined;
            changesRaw.push({ kind: 'spell', op: 'delete', name, description });
          }
          finalUpdatedCard.spells = (finalUpdatedCard.spells || []).filter((s: any) => !delSet.has(fold((s?.id_suggestion || '').toString())));
        }

        // 2) Upserts (replace if exists else add), preserving client-only fields
        const lootUpsert: any[] = Array.isArray(playerCardDelta.lootUpsert) ? playerCardDelta.lootUpsert : [];
        // Work on a fresh copy to guarantee reference change for Angular inputs
        let nextLoot: any[] = Array.isArray(finalUpdatedCard.loot) ? [...(finalUpdatedCard.loot as any[])] : [];
        for (const raw of lootUpsert) {
          if (!raw || typeof raw !== 'object') continue;
          const incoming = this.normalizeItemForState(raw);
          const incomingId = fold((incoming as any)?.item_id_suggestion);
          if (!incomingId) continue;
          const idx = nextLoot.findIndex((it: any) => fold((it?.item_id_suggestion || it?.id_suggestion || '').toString()) === incomingId);
          if (idx >= 0) {
            if (this.isChargesOnlyItemUpsert(raw)) {
              const merged = this.applyChargesOnlyToExistingItem(nextLoot[idx], raw);
              nextLoot[idx] = merged as any;
            } else if (this.isQuantityOnlyItemUpsert(raw)) {
              // Quantity-only update - collect as pending, don't apply immediately
              const existingItem = nextLoot[idx];
              const oldQty = typeof existingItem?.quantity === 'number' ? existingItem.quantity : 1;
              const newQty = typeof raw.quantity === 'number' ? raw.quantity : oldQty;
              if (oldQty !== newQty) {
                const name = String(existingItem?.name || incomingId).trim();
                const description = existingItem?.description ? String(existingItem.description).trim() : undefined;
                pendingQuantityChanges.push({ itemId: incomingId, name, oldQty, newQty, description });
                // Note: not added to changesRaw - shown via pending.quantity chip instead
              }
              // Don't update nextLoot[idx] here - will be applied when user accepts
            } else {
              const preserved = this.preserveLootClientState(nextLoot[idx], incoming);
              nextLoot[idx] = preserved as any;
            }
          } else {
            nextLoot = [...nextLoot, incoming as any];
            // Added item: use provided name, fallback to id; include quantity if > 1
            const name = String((incoming as any)?.name || (incoming as any)?.item_id_suggestion || '').trim();
            const qty = typeof (incoming as any)?.quantity === 'number' ? (incoming as any).quantity : 1;
            const description = (incoming as any)?.description ? String((incoming as any).description).trim() : undefined;
            if (name) changesRaw.push({ kind: 'item', op: 'add', name, newQty: qty > 1 ? qty : undefined, description });
          }
          finalUpdatedCard.loot = nextLoot as any;
        }

        const spellsUpsert: any[] = Array.isArray(playerCardDelta.spellsUpsert) ? playerCardDelta.spellsUpsert : [];
        // Fresh copy to ensure new reference for bindings
        let nextSpells: any[] = Array.isArray(finalUpdatedCard.spells) ? [...(finalUpdatedCard.spells as any[])] : [];
        for (const raw of spellsUpsert) {
          if (!raw || typeof raw !== 'object') continue;
          const incoming = this.normalizeSpellForState(raw);
          const incomingId = fold((incoming as any)?.id_suggestion);
          if (!incomingId) continue;
          const idx = nextSpells.findIndex((s: any) => fold((s?.id_suggestion || '').toString()) === incomingId);
          if (idx >= 0) {
            if (this.isChargesOnlySpellUpsert(raw)) {
              const merged = this.applyChargesOnlyToExistingSpell(nextSpells[idx], raw);
              nextSpells[idx] = merged as any;
            } else {
              const preserved = this.preserveSpellClientState(nextSpells[idx], incoming);
              nextSpells[idx] = preserved as any;
            }
          } else {
            nextSpells = [...nextSpells, incoming as any];
            // Added spell
            const name = String((incoming as any)?.name || (incoming as any)?.id_suggestion || '').trim();
            const description = (incoming as any)?.description ? String((incoming as any).description).trim() : undefined;
            if (name) changesRaw.push({ kind: 'spell', op: 'add', name, description });
          }
          finalUpdatedCard.spells = nextSpells as any;
        }
      }

      if (!currentCard) {
        if (newCardFromAI?.hp) {
          finalUpdatedCard.hp = { current: newCardFromAI.hp.current, maximum: newCardFromAI.hp.maximum };
        }
        if (typeof newCardFromAI?.tempHP === 'number') {
          (finalUpdatedCard as any).tempHP = Number(newCardFromAI.tempHP);
        }
        if (typeof newCardFromAI?.exp === 'number') {
          finalUpdatedCard.exp = newCardFromAI.exp;
        }
        if (typeof newCardFromAI?.currency === 'number') {
          finalUpdatedCard.currency = newCardFromAI.currency;
        }
        if (typeof newCardFromAI?.hpLog === 'string') {
          finalUpdatedCard.hpLog = newCardFromAI.hpLog;
        }
        if (typeof newCardFromAI?.expLog === 'string') {
          finalUpdatedCard.expLog = newCardFromAI.expLog;
        }
        if (typeof newCardFromAI?.currencyLog === 'string') {
          finalUpdatedCard.currencyLog = newCardFromAI.currencyLog;
        }
        if (typeof newCardFromAI?.chargesLog === 'string') {
          (finalUpdatedCard as any).chargesLog = newCardFromAI.chargesLog;
        }
      } else {
        if (!currentCard.hp && newCardFromAI?.hp) {
          finalUpdatedCard.hp = { current: newCardFromAI.hp.current, maximum: newCardFromAI.hp.maximum };
          if (typeof newCardFromAI?.hpLog === 'string') {
            finalUpdatedCard.hpLog = newCardFromAI.hpLog;
          }
        }
        // Legacy tempHP add-on: if missing in current and provided by AI, set it directly
        if (typeof (currentCard as any)?.tempHP !== 'number' && typeof newCardFromAI?.tempHP === 'number') {
          (finalUpdatedCard as any).tempHP = Number(newCardFromAI.tempHP);
          if (typeof newCardFromAI?.hpLog === 'string') {
            finalUpdatedCard.hpLog = newCardFromAI.hpLog;
          }
        }
        if (typeof currentCard.exp !== 'number' && typeof newCardFromAI?.exp === 'number') {
          finalUpdatedCard.exp = newCardFromAI.exp;
          if (typeof newCardFromAI?.expLog === 'string') {
            finalUpdatedCard.expLog = newCardFromAI.expLog;
          }
        }
        if (typeof currentCard.currency !== 'number' && typeof newCardFromAI?.currency === 'number') {
          finalUpdatedCard.currency = newCardFromAI.currency;
          if (typeof newCardFromAI?.currencyLog === 'string') {
            finalUpdatedCard.currencyLog = newCardFromAI.currencyLog;
          }
        }
        if (typeof (currentCard as any).chargesLog !== 'string' && typeof newCardFromAI?.chargesLog === 'string') {
          (finalUpdatedCard as any).chargesLog = newCardFromAI.chargesLog;
        }
        if (typeof (currentCard as any).consumablesLog !== 'string' && typeof newCardFromAI?.consumablesLog === 'string') {
          (finalUpdatedCard as any).consumablesLog = newCardFromAI.consumablesLog;
        }
      }

      const pending: PendingChangesState = {};

      const getTop = (log: string | undefined | null) => {
        const src = String(log || '').trim();
        if (!src) return '';
        // Take only the first visual line if there are multiple lines
        const firstLineEnd = src.indexOf('\n');
        const line = (firstLineEnd >= 0 ? src.slice(0, firstLineEnd) : src).trim();

        // Try to cut before the start of a second entry on the same line.
        // Entries typically start with patterns like "7->15;", "x1->x0;" (charges), etc.
        const entryStartRegex = /(?:^|\s)(x?\d+)->(x?\d+)/g;
        let match: RegExpExecArray | null;
        let count = 0;
        let secondStartIdx = -1;
        while ((match = entryStartRegex.exec(line)) !== null) {
          count++;
          if (count === 2) { // position of the second entry start
            secondStartIdx = match.index;
            break;
          }
        }
        if (secondStartIdx > 0) {
          return line.slice(0, secondStartIdx).trim();
        }

        // Fallback: cut at the end of the first sentence if present
        const dotIdx = line.indexOf('.');
        if (dotIdx >= 0) {
          return line.slice(0, dotIdx + 1).trim();
        }

        // Otherwise return the whole first line
        return line;
      };

      // HP and tempHP pending proposal
      const oldHpObj = currentCard?.hp;
      const oldCur = Number(oldHpObj?.current ?? 0);
      const oldMax = Number(oldHpObj?.maximum ?? 0);
      const oldTemp = Number(((currentCard as any)?.tempHP ?? 0));
      const hasIncomingHp = !!(newCardFromAI?.hp && typeof newCardFromAI.hp === 'object');
      const incomingCur = hasIncomingHp ? Number(newCardFromAI.hp.current ?? oldCur) : oldCur;
      const incomingMax = hasIncomingHp ? Number(newCardFromAI.hp.maximum ?? oldMax) : oldMax;
      const hasIncomingTemp = (typeof newCardFromAI?.tempHP === 'number');
      const incomingTemp = hasIncomingTemp ? Number(newCardFromAI.tempHP) : oldTemp;
      if (currentCard) {
        const currentTop = getTop(currentCard?.hpLog);
        const aiTop = getTop(newCardFromAI?.hpLog);
        const curChanged = hasIncomingHp && (incomingCur !== oldCur);
        const maxChanged = hasIncomingHp && (incomingMax !== oldMax);
        const tempChanged = hasIncomingTemp && (incomingTemp !== oldTemp);
        if (curChanged || maxChanged || tempChanged) {
          pending.hp = {
            old: { current: oldCur, maximum: oldMax, tempHP: oldTemp },
            next: { current: incomingCur, maximum: incomingMax, tempHP: incomingTemp }
          } as any;
          if (aiTop && aiTop !== currentTop) {
            pending.hp.logLine = aiTop;
          }
        }
      }
      if (typeof newCardFromAI?.exp === 'number' && typeof currentCard?.exp === 'number') {
        if (newCardFromAI.exp !== currentCard.exp) {
          const currentTop = getTop(currentCard?.expLog);
          const aiTop = getTop(newCardFromAI?.expLog);
          pending.exp = { old: currentCard.exp, next: newCardFromAI.exp };
          if (aiTop && aiTop !== currentTop) {
            pending.exp.logLine = aiTop;
          }
        }
      }
      if (typeof newCardFromAI?.currency === 'number' && typeof currentCard?.currency === 'number') {
        if (newCardFromAI.currency !== currentCard.currency) {
          const currentTop = getTop(currentCard?.currencyLog);
          const aiTop = getTop(newCardFromAI?.currencyLog);
          pending.currency = { old: currentCard.currency, next: newCardFromAI.currency };
          if (aiTop && aiTop !== currentTop) {
            pending.currency.logLine = aiTop;
          }
        }
      }

      this.playerCardStateService.updatePlayerCard(finalUpdatedCard as PlayerCard);
      // Force view to pick up new state, including components gated by previous emptiness
      queueMicrotask(() => {
        try {
          this.cdRef.detectChanges();
        } catch {}
      });

      // Add pending quantity changes if any
      if (pendingQuantityChanges.length > 0) {
        pending.quantity = pendingQuantityChanges;
      }

      if (pending.hp || pending.exp || pending.currency || pending.quantity) {
        this.pendingStats.propose(pending);
      }

      // Attach UI snapshot to the last assistant message: pending chips, change summary, and informational logs
      try {
        const last = this.messages[this.messages.length - 1];
        if (last && last.role === 'assistant') {
          const attachments: any = last.attachments || {};
          // Pending snapshot for this message (persisted without controls for history)
          const pend: any = {};
          if (pending.exp) pend.exp = { ...pending.exp };
          if (pending.currency) pend.currency = { ...pending.currency };
          if (pending.hp) pend.hp = { ...pending.hp };
          if (pending.quantity && pending.quantity.length > 0) pend.quantity = [...pending.quantity];
          if (pend.exp || pend.currency || pend.hp || pend.quantity) {
            attachments.pending = pend;
          }

          // Summarize changes: collapse duplicates by (kind, op, name)
          if (changesRaw.length) {
            const key = (c: any) => `${c.kind}__${c.op}__${c.name}`;
            const map = new Map<string, { kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; count: number; oldQty?: number; newQty?: number; description?: string }>();
            for (const c of changesRaw) {
              const k = key(c);
              const prev = map.get(k);
              if (prev) {
                prev.count += 1;
              } else {
                map.set(k, { ...c, count: 1 });
              }
            }
            attachments.changes = Array.from(map.values());
          }

          // Info logs: latest charges/consumables lines if changed in this reply
          const getTop = (s: any) => {
            try { return String(s || '').split('\n').filter(Boolean)[0] || ''; } catch { return ''; }
          };
          const prevChargesTop = getTop((currentCard as any)?.chargesLog);
          const incomingChargesTop = getTop((newCardFromAI as any)?.chargesLog);
          const prevConsumTop = getTop((currentCard as any)?.consumablesLog);
          const incomingConsumTop = getTop((newCardFromAI as any)?.consumablesLog);
          const logs: string[] = [];
          if (incomingChargesTop && incomingChargesTop !== prevChargesTop) logs.push(incomingChargesTop);
          if (incomingConsumTop && incomingConsumTop !== prevConsumTop) logs.push(incomingConsumTop);
          if (logs.length) attachments.logs = logs;

          last.attachments = attachments;
        }
      } catch {}

      this.saveMessageToHistory(JSON.stringify(this.messages));
    } catch (error) {
      console.error('Error applying assistant response:', error);
      console.error('Turn payload:', turn);
      this.messages.push({
        content: "⚠️ Unfortunately, an error occurred. Please, repeat your answer.",
        role: turn?.raw?.role || 'assistant'
      });
      this.isNarrativeStreaming.set(false);
      this.isChainInFlight.set(false);
    }
  }

  // --- Helpers: normalization and preservation for delta updates ---
  private normalizeItemForState(item: any): any {
    if (!item || typeof item !== 'object') return item;
    const n: any = { ...item };
    n.properties = n.properties && typeof n.properties === 'object' ? { ...n.properties } : { effects: [] };
    if (!Array.isArray(n.properties.effects)) {
      n.properties.effects = Array.isArray(n?.properties?.effects) ? n.properties.effects : [];
    }
    return n;
  }

  private normalizeSpellForState(spell: any): any {
    if (!spell || typeof spell !== 'object') return spell;
    const n: any = { ...spell };
    if (typeof n.level !== 'number') n.level = 0;
    if (typeof n.isPassive !== 'boolean') n.isPassive = true;
    if (n.isPassive) delete n.castType;
    if (!Array.isArray(n.effects)) {
      const propsEffects = n?.properties?.effects;
      n.effects = Array.isArray(propsEffects) ? propsEffects : [];
    }
    // Hydrate tags from properties if missing
    if (!Array.isArray(n.tags) || n.tags.length === 0) {
      const propTags = Array.isArray(n?.properties?.tags) ? n.properties.tags : [];
      if (propTags && propTags.length) n.tags = propTags;
    }
    return n;
  }

  private isChargesOnlyEffectsArray(effects: any[]): boolean {
    if (!Array.isArray(effects) || effects.length === 0) return false;
    return effects.every((e: any) => (
      e && typeof e === 'object' && typeof e.id === 'string' && (e.type === 'CHARGES') &&
      e.properties && typeof e.properties === 'object' &&
      Object.keys(e.properties).every((k: string) => k === 'chargesUsed') &&
      typeof e.properties.chargesUsed === 'number'
    ));
  }

  private isChargesOnlySpellUpsert(raw: any): boolean {
    if (!raw || typeof raw !== 'object') return false;
    const allowedTop = new Set(['id_suggestion', 'effects']);
    const keys = Object.keys(raw);
    if (!keys.includes('id_suggestion') || !keys.includes('effects')) return false;
    if (!keys.every(k => allowedTop.has(k))) return false;
    return this.isChargesOnlyEffectsArray(raw.effects);
  }

  private isChargesOnlyItemUpsert(raw: any): boolean {
    if (!raw || typeof raw !== 'object') return false;
    const allowedTop = new Set(['item_id_suggestion', 'properties']);
    const keys = Object.keys(raw);
    if (!keys.includes('item_id_suggestion') || !keys.includes('properties')) return false;
    if (!keys.every(k => allowedTop.has(k))) return false;
    const props = raw.properties;
    if (!props || typeof props !== 'object') return false;
    const propKeys = Object.keys(props);
    if (!(propKeys.length === 1 && propKeys[0] === 'effects')) return false;
    return this.isChargesOnlyEffectsArray(props.effects);
  }

  private applyChargesOnlyToExistingSpell(existing: any, partial: any): any {
    if (!existing || typeof existing !== 'object') return existing;
    const nextEffects = (Array.isArray(existing.effects) ? existing.effects : []).map((e: any) => {
      const incoming = (partial.effects || []).find((ie: any) => ie && ie.id === e?.id);
      if (incoming && (e?.type === 'CHARGES')) {
        const used = incoming?.properties?.chargesUsed;
        if (typeof used === 'number') {
          return { ...e, properties: { ...(e.properties || {}), chargesUsed: used } };
        }
      }
      return e;
    });
    return { ...existing, effects: nextEffects };
  }

  private applyChargesOnlyToExistingItem(existing: any, partial: any): any {
    if (!existing || typeof existing !== 'object') return existing;
    const existingEffects = (((existing as any)?.properties?.effects) || []) as any[];
    const nextEffects = existingEffects.map((e: any) => {
      const incoming = (((partial as any)?.properties?.effects) || []).find((ie: any) => ie && ie.id === e?.id);
      if (incoming && (e?.type === 'CHARGES')) {
        const used = incoming?.properties?.chargesUsed;
        if (typeof used === 'number') {
          return { ...e, properties: { ...(e.properties || {}), chargesUsed: used } };
        }
      }
      return e;
    });
    const nextProps = { ...(existing.properties || {}), effects: nextEffects };
    return { ...existing, properties: nextProps };
  }

  /** Check if upsert is quantity-only: { item_id_suggestion, quantity } */
  private isQuantityOnlyItemUpsert(raw: any): boolean {
    if (!raw || typeof raw !== 'object') return false;
    const keys = Object.keys(raw);
    if (!keys.includes('item_id_suggestion') || !keys.includes('quantity')) return false;
    const allowedTop = new Set(['item_id_suggestion', 'quantity']);
    return keys.every(k => allowedTop.has(k)) && typeof raw.quantity === 'number';
  }

  /** Apply quantity-only update to existing item, returns { updated, oldQty } */
  private applyQuantityOnlyToExistingItem(existing: any, partial: any): { updated: any; oldQty: number } {
    const oldQty = typeof existing?.quantity === 'number' ? existing.quantity : 1;
    const newQty = typeof partial?.quantity === 'number' ? partial.quantity : oldQty;
    return { updated: { ...existing, quantity: newQty }, oldQty };
  }

  private preserveLootClientState(oldItem: any, newItem: any): any {
    const out: any = { ...newItem };
    // Preserve equipped flags
    if (typeof (oldItem as any)?.equipped !== 'undefined') out.equipped = (oldItem as any).equipped;
    if (typeof (oldItem as any)?.equippedAt !== 'undefined') out.equippedAt = (oldItem as any).equippedAt;
    // Preserve missing descriptive fields (LLM stripped)
    if (!out.description && (oldItem as any)?.description) out.description = (oldItem as any).description;
    if (!out.template && (oldItem as any)?.template) out.template = (oldItem as any).template;
    if (!out.name && (oldItem as any)?.name) out.name = (oldItem as any).name;
    if (!out.type && (oldItem as any)?.type) out.type = (oldItem as any).type;
    // Preserve grantedBy metadata
    if (!out.grantedBy && (oldItem as any)?.grantedBy) out.grantedBy = (oldItem as any).grantedBy;

    // Preserve CHARGES.chargesUsed by effect id
    const oldEff: any[] = (((oldItem as any)?.properties?.effects) || []) as any[];
    const newEff: any[] = (((out as any)?.properties?.effects) || []) as any[];
    if (Array.isArray(oldEff) && Array.isArray(newEff)) {
      const byId = new Map<string, any>();
      oldEff.forEach(e => { if (e && typeof e === 'object' && typeof e.id === 'string') byId.set(e.id, e); });
      out.properties.effects = newEff.map(ne => {
        const old = byId.get(ne?.id);
        // Merge missing description on effects too
        if (old && !ne.description && old.description) {
          ne.description = old.description;
        }
        if (old && (ne?.type === 'CHARGES' || old?.type === 'CHARGES')) {
          const used = (old?.properties?.chargesUsed);
          if (typeof used === 'number') {
            return { ...ne, properties: { ...(ne?.properties || {}), chargesUsed: used } };
          }
        }
        return ne;
      });
    }
    return out;
  }

  private preserveSpellClientState(oldSpell: any, newSpell: any): any {
    const out: any = { ...newSpell };
    // Preserve armor-as-main toggles
    if (typeof (oldSpell as any)?.armorAsMainEquipped !== 'undefined') out.armorAsMainEquipped = (oldSpell as any).armorAsMainEquipped;
    if (typeof (oldSpell as any)?.armorAsMainEquippedAt !== 'undefined') out.armorAsMainEquippedAt = (oldSpell as any).armorAsMainEquippedAt;
    // Preserve missing descriptive fields (LLM stripped)
    if (!out.description && (oldSpell as any)?.description) out.description = (oldSpell as any).description;
    if (!out.school && (oldSpell as any)?.school) out.school = (oldSpell as any).school;
    if (!out.level && typeof (oldSpell as any)?.level === 'number') out.level = (oldSpell as any).level;
    if (!out.name && (oldSpell as any)?.name) out.name = (oldSpell as any).name;
    // Preserve grantedBy metadata
    if (!out.grantedBy && (oldSpell as any)?.grantedBy) out.grantedBy = (oldSpell as any).grantedBy;

    // Preserve CHARGES.chargesUsed by effect id
    const oldEff: any[] = (((oldSpell as any)?.effects) || []) as any[];
    const newEff: any[] = (((out as any)?.effects) || []) as any[];
    if (Array.isArray(oldEff) && Array.isArray(newEff)) {
      const byId = new Map<string, any>();
      oldEff.forEach(e => { if (e && typeof e === 'object' && typeof e.id === 'string') byId.set(e.id, e); });
      out.effects = newEff.map(ne => {
        const old = byId.get(ne?.id);
        // Merge missing description on effects too
        if (old && !ne.description && old.description) {
          ne.description = old.description;
        }
        if (old && (ne?.type === 'CHARGES' || old?.type === 'CHARGES')) {
          const used = (old?.properties?.chargesUsed);
          if (typeof used === 'number') {
            return { ...ne, properties: { ...(ne?.properties || {}), chargesUsed: used } };
          }
        }
        return ne;
      });
    }
    return out;
  }

  startEditing(target: ChatMessage): void {
    if (!target) return;
    this.messages.forEach(m => m.isEditing = false);
    target.isEditing = true;
  }

  cancelEdit(messageToUpdate: ChatMessage): void {
    messageToUpdate.isEditing = false;
  }

  saveEdit(messageToUpdate: ChatMessage, newContent: string): void {
    messageToUpdate.content = newContent;
    messageToUpdate.isEditing = false;
    this.saveMessageToHistory(JSON.stringify(this.messages));
    // After message handling cycle, ensure UI reflects any state changes
    queueMicrotask(() => {
      try {
        this.cdRef.detectChanges();
      } catch {}
    });
  }

  confirmDeleteMessage(event: Event, index: number): void {
    this.confirmationService.confirm({
      key: 'deleteMessageDialog',
      message: "Are you sure you want to delete this message? It can't be returned.",
      header: 'Delete Message',
      icon: 'pi pi-trash',
      acceptLabel: 'Delete',
      rejectLabel: 'Cancel',
      acceptButtonStyleClass: 'p-button-danger',
      accept: () => {
        this.deleteMessage(index);
      }
    });
  }

  deleteMessage(index: number): void {
    if (index < 0 || index >= this.messages.length) return;
    const deletedContent = this.messages[index]?.content?.substring(0, 50);
    console.log('[DELETE_DEBUG] Deleting message at index', index, 'content preview:', deletedContent);
    console.log('[DELETE_DEBUG] Messages BEFORE delete:', this.messages.length);
    
    // Remove from local state immediately for UI responsiveness
    this.messages.splice(index, 1);
    console.log('[DELETE_DEBUG] Messages AFTER delete:', this.messages.length);
    this.saveMessageToHistory(JSON.stringify(this.messages));
    
    // Persist deletion to backend via dedicated endpoint
    const campaignId = this.saves.activeSaveId();
    if (campaignId) {
      console.log('[DELETE_DEBUG] Calling backend delete endpoint for campaign', campaignId, 'messageIndex', index);
      this.chatService.deleteMessage(campaignId, index).subscribe({
        next: (res) => {
          console.log('[DELETE_DEBUG] ✅ Backend delete SUCCESS - remaining:', res.remainingCount);
        },
        error: (err) => {
          console.error('[DELETE_DEBUG] ❌ Backend delete FAILED:', err);
          // Message is already removed from UI; backend will catch up on next full save
        }
      });
    } else {
      console.warn('[DELETE_DEBUG] No campaign ID, falling back to autoSaveSnapshot');
      this.autoSaveSnapshot();
    }
    
    queueMicrotask(() => {
      try {
        this.cdRef.detectChanges();
      } catch {}
    });
  }

  regenerateLastAssistant(): void {
    if (this.blockIfChainActive('Regenerate response')) return;
    if (this.isLoading()) return;

    // Find last assistant message index
    const lastIndex = this.messages.length - 1;
    if (lastIndex < 1) return;
    const lastMsg = this.messages[lastIndex];
    if (!lastMsg || lastMsg.role !== 'assistant') return;

    // Find the preceding user message (walk backwards)
    let userIndex = lastIndex - 1;
    while (userIndex >= 0 && this.messages[userIndex]?.role !== 'user') {
      userIndex--;
    }
    if (userIndex < 0) return;
    const userMsg = this.messages[userIndex];

    // Remove last assistant optimistically
    const removed = this.messages.pop();
    this.saveMessageToHistory(JSON.stringify(this.messages));
    
    // Persist removal to backend via dedicated endpoint
    const campaignId = this.saves.activeSaveId();
    if (campaignId) {
      console.log('[Regenerate] Deleting assistant message at index', lastIndex, 'from backend');
      this.chatService.deleteMessage(campaignId, lastIndex).subscribe({
        next: (res) => console.log('[Regenerate] Backend delete OK, remaining:', res.remainingCount),
        error: (err) => console.error('[Regenerate] Backend delete failed:', err)
      });
    } else {
      this.autoSaveSnapshot(); // Fallback if no campaign ID
    }
    this.isLoading.set(true);

    // Ensure no ambiguity: commit any pending stat changes before serializing state
    this.pendingStats.acceptAll();

    const userPrompt = `
      **Game Context (History):**
      ${JSON.stringify(this.buildOutgoingHistory())}
      ---
      Previous summary: ${JSON.stringify(this.buildLightSummary())}
    `;

    const messages: ChatMessage[] = [];
    messages.push({ role: 'user', content: userPrompt });

    const prefsPayload = this.preferencesService.consumeDirtyPayload();
    const synopsisPayload = this.synopsisService.consumeDirtyPayload();
    const storyNotesPayload = this.storyNotesService.consumeDirtyPayload();
    const merged: any = { };
    if (prefsPayload) Object.assign(merged, prefsPayload);
    if (synopsisPayload) Object.assign(merged, synopsisPayload);
    if (storyNotesPayload) Object.assign(merged, storyNotesPayload);

    const requestOptions = (Object.keys(merged).length ? merged : undefined);
    this.rememberRequestSnapshot(messages, requestOptions, this.sessionZeroMode());
    const send$ = this.sessionZeroMode()
      ? this.chatService.sendSessionZero(messages, requestOptions)
      : this.chatService.sendMessage(messages, requestOptions);

    this.isNarrativeStreaming.set(true);
    this.chainError.set(null);
    send$
      .pipe(
        tap(turn => {
          this.handleAssistantTurn(turn);
        }),
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          this.isLoading.set(false);
          this.isNarrativeStreaming.set(false);
        })
      )
      .subscribe({
        error: () => {
          // Restore removed assistant message on failure
          if (removed) {
            this.messages.push(removed);
            this.saveMessageToHistory(JSON.stringify(this.messages));
          }
        }
      });
  }

  // Debug method to manually trigger summary generation for testing
  testSummaryGeneration(): void {
    if (this.debug) {
      const currentMessage = this.messages[this.messages.length - 1];
      if (currentMessage) {
        this.generateSummery(currentMessage).subscribe({
          next: () => {},
          error: (error) => console.error('[Summary Test] Manual summary generation failed:', error)
        });
      }
    }
  }

  private generateSummery(message: ChatMessage): Observable<ChatMessage> {
    
    const existingSummary = this.campaignSummary();
    const lastSummarizedIdx = existingSummary?.lastSummarizedMessageIndex ?? -1;
    this.isLoading.set(false);

    // Send sanitized message list without client-only ids to satisfy backend ChatMessage schema
    const outboundMessages = this.wipeMessagesIds();
    
    console.log('[Summary Debug] generateSummery called', {
      frontendMessageCount: this.messages.length,
      outboundMessageCount: outboundMessages.length,
      existingSummaryLastIdx: lastSummarizedIdx,
      backendWillProcessSlice: `[${lastSummarizedIdx + 1} - ${lastSummarizedIdx + 10}]`,
      summaryVersion: existingSummary?.version,
      historyUnitsCount: existingSummary?.historyUnits?.length ?? 0
    });
    
    // Server will compute next slice using lastSummarizedMessageIndex
    return this.chatService.getSummarize(outboundMessages)
      .pipe(
        delay(1000),
        take(1),
        tap(result => {
          console.log('[Summary Debug] Summary API response received', {
            contentLength: result.content?.length,
            contentPreview: result.content?.substring(0, 200)
          });
          this.playerCardStateService.parseAndSaveSummary(result.content);
          
          // Log the updated summary after parsing
          const updatedSummary = this.campaignSummary();
          console.log('[Summary Debug] After parsing summary response', {
            newLastSummarizedIdx: updatedSummary?.lastSummarizedMessageIndex ?? -1,
            newHistoryUnitsCount: updatedSummary?.historyUnits?.length ?? 0
          });
        }),
        catchError(error => {
          console.error('[Summary Debug] Summary API call failed:', error);
          // Return the original message to continue the flow
          return of(message);
        }),
        map(() => message),
        tap(() => {})
      )
  }

  async prepareInstructions(): Promise<void> {
    // Generate new session ID from backend (backend-authoritative)
    try {
      const newSessionId = await this.sessionIdService.createNewSessionId();
      console.log('[DndChat] prepareInstructions created new session ID:', newSessionId);
    } catch (err) {
      console.error('[DndChat] Failed to create session ID in prepareInstructions:', err);
    }
    this.isNewCampaign.set(false);
    this.sendInstructionsAndStart();
  }

  /**
   * @deprecated Use SessionIdService.createNewSessionId() instead.
   * Kept for fallback compatibility.
   */
  makeCompactId(date = new Date()): string {
    return date.getTime().toString(36);
  }

  // === Pending Roll Helpers ===
  
  // Maps for label extraction
  private readonly abilitiesMap: Record<string, string> = {
    str: 'Strength',
    dex: 'Dexterity',
    con: 'Constitution',
    int: 'Intelligence',
    wis: 'Wisdom',
    cha: 'Charisma'
  };

  private readonly skillsLabelMap: Record<string, string> = {
    acrobatics: 'Acrobatics',
    animal_handling: 'Animal Handling',
    arcana: 'Arcana',
    athletics: 'Athletics',
    deception: 'Deception',
    history: 'History',
    insight: 'Insight',
    intimidation: 'Intimidation',
    investigation: 'Investigation',
    medicine: 'Medicine',
    nature: 'Nature',
    perception: 'Perception',
    performance: 'Performance',
    persuasion: 'Persuasion',
    religion: 'Religion',
    sleight_of_hand: 'Sleight of Hand',
    stealth: 'Stealth',
    survival: 'Survival'
  };

  /**
   * Extract a human-readable label from a roll event type and description.
   * Examples:
   *   SKILL_CHECK_PERCEPTION -> "Perception Check"
   *   SAVING_THROW_DEX -> "Dexterity Save"
   *   WEAPON_ATTACK_xxx -> extracts weapon name from description
   */
  private extractRollLabel(type: string, description: string): string {
    const upperType = (type || '').toUpperCase();
    
    // Skill checks: SKILL_CHECK_PERCEPTION -> "Perception Check"
    if (upperType.startsWith('SKILL_CHECK_')) {
      const skillKey = upperType.replace('SKILL_CHECK_', '').toLowerCase();
      const skillName = this.skillsLabelMap[skillKey] || this.capitalize(skillKey.replace(/_/g, ' '));
      return `${skillName} Check`;
    }
    
    // Ability checks: ABILITY_CHECK_STRENGTH -> "Strength Check"
    if (upperType.startsWith('ABILITY_CHECK_')) {
      const abilityKey = upperType.replace('ABILITY_CHECK_', '').toLowerCase();
      const abilityName = this.abilitiesMap[abilityKey] || this.capitalize(abilityKey);
      return `${abilityName} Check`;
    }
    
    // Saving throws: SAVING_THROW_DEX -> "Dexterity Save"
    if (upperType.startsWith('SAVING_THROW_')) {
      const abilityKey = upperType.replace('SAVING_THROW_', '').toLowerCase();
      const abilityName = this.abilitiesMap[abilityKey] || this.capitalize(abilityKey);
      return `${abilityName} Save`;
    }
    
    // Initiative
    if (upperType === 'INITIATIVE') {
      return 'Initiative';
    }
    
    // Free dice rolls: extract notation from description like "Rolling 1d20: 15"
    if (upperType === 'FREE_DICE_ROLL' || upperType === 'DICE') {
      const match = description.match(/Rolling?\s+(\d+d\d+)/i) || description.match(/Roll\s+(\d+d\d+)/i);
      if (match) {
        return `${match[1]} Roll`;
      }
      return 'Dice Roll';
    }
    
    // Weapon attacks: extract item name from description (usually starts with name)
    if (upperType.startsWith('WEAPON_ATTACK_')) {
      // Description format: "Longsword Attack: 18 to hit..."
      const nameMatch = description.match(/^([^:]+)\s+Attack/i);
      if (nameMatch) {
        return `${nameMatch[1].trim()} Attack`;
      }
      return 'Weapon Attack';
    }
    
    // Consumable use: "Used Potion of Healing..."
    if (upperType.startsWith('CONSUMABLE_USE_')) {
      const nameMatch = description.match(/^Used\s+([^.]+)/i);
      if (nameMatch) {
        return nameMatch[1].trim();
      }
      return 'Consumable';
    }
    
    // Item use: similar pattern
    if (upperType.startsWith('ITEM_USE_')) {
      const nameMatch = description.match(/^(?:Used\s+)?([^:.]+)/i);
      if (nameMatch) {
        return nameMatch[1].trim();
      }
      return 'Item Use';
    }
    
    // Spell cast: "Fireball: ..." or "Cast Fireball..."
    if (upperType.startsWith('SPELL_') || upperType.includes('SPELL')) {
      const nameMatch = description.match(/^(?:Cast\s+)?([^:]+):/i) || description.match(/^([^:.]+)/i);
      if (nameMatch) {
        return nameMatch[1].trim();
      }
      return 'Spell';
    }
    
    // Fallback: try to extract first meaningful words from description
    const fallbackMatch = description.match(/^([^:]+):/);
    if (fallbackMatch) {
      return fallbackMatch[1].trim();
    }
    
    return 'Roll';
  }

  private capitalize(str: string): string {
    return str.charAt(0).toUpperCase() + str.slice(1);
  }

  toggleRollSpoiler(rollId: string): void {
    // Only allow expansion if roll visibility is 'show-all'
    if (!this.rollVisibility.isExpandable()) {
      return;
    }
    this.expandedRollIds.update(ids => {
      const newSet = new Set(ids);
      if (newSet.has(rollId)) {
        newSet.delete(rollId);
      } else {
        newSet.add(rollId);
      }
      return newSet;
    });
  }

  clearPendingRolls(): void {
    this.pendingRolls.set([]);
    this.expandedRollIds.set(new Set());
  }

  setDiceRollResult(rollEvent: { type?: string; description?: string; [key: string]: any }): void {
    const type = rollEvent.type || 'ROLL';
    const description = rollEvent.description || '';
    const label = this.extractRollLabel(type, description);
    
    const roll: PendingRoll = {
      id: this.generateId(),
      type,
      label,
      description
    };
    
    this.pendingRolls.update(rolls => [...rolls, roll]);

    // Scroll chat to bottom to show the pending roll message
    this.scrollToBottom();
  }

  handleSpellCast(rollEvent: { type?: string; description?: string; [key: string]: any }): void {
    console.log('[DndChat][handleSpellCast]', rollEvent);
    this.setDiceRollResult(rollEvent);
  }

  handleSpellAdded(newSpell: Spell): void {
    const currentCard = this.playerCardStateService.playerCard$();
    if (!currentCard) return;
    const currentSpells = Array.isArray(currentCard.spells) ? currentCard.spells : [];
    const exists = currentSpells.some(s => s.id_suggestion === newSpell.id_suggestion);
    if (exists) {
      return;
    }
    const updatedSpells = [...currentSpells, newSpell];
    this.playerCardStateService.updatePlayerCard({ ...currentCard, spells: updatedSpells });
  }

  onNotesChange(value: string): void {
    this.playerNotesService.setNotes(value);
  }

  clearNotes(): void {
    this.playerNotesService.clear();
  }

  onPrefTabChange(value: string | number): void {
    this.preferencesTabsSelected.set(String(value));
  }

  revealSynopsis(): void {
    this.synopsisRevealed.set(true);
  }

  openPreferencesModal(): void {
    const ref = this.dialogService.open(PreferencesEditorComponent, {
      header: 'Edit Player Preferences',
      width: '70vw',
      maximizable: true,
      data: {
        preferences: this.preferencesService.getPreferences(),
        synopsis: this.synopsisService.getSynopsis(),
        defaultTemplate: this.preferencesService.getDefaultTemplate()
      }
    });

    ref.onClose.subscribe((result: { wasSaved: boolean; preferences?: string; synopsis?: string } | undefined) => {
      if (result && result.wasSaved) {
        if (result.preferences !== undefined) {
          this.preferencesService.setPreferences(result.preferences);
        }
        if (result.synopsis !== undefined) {
          this.synopsisService.setSynopsis(result.synopsis);
        }
      }
    });
  }

  // === New UI Roll Handlers ===
  
  onSkillClick(skillKey: string): void {
    this.rollBus.requestSkill(skillKey, 'NORMAL');
  }

  onSkillRightClick(skillKey: string, event: MouseEvent): void {
    event.preventDefault();
    this.pendingRollRequest = { kind: 'skill', key: skillKey };
    this.openRollModePopup(event);
  }

  onSaveClick(saveKey: 'str' | 'dex' | 'con' | 'int' | 'wis' | 'cha'): void {
    this.rollBus.requestSavingThrow(saveKey, 'NORMAL');
  }

  onSaveRightClick(saveKey: 'str' | 'dex' | 'con' | 'int' | 'wis' | 'cha', event: MouseEvent): void {
    event.preventDefault();
    this.pendingRollRequest = { kind: 'save', key: saveKey };
    this.openRollModePopup(event);
  }

  onAbilityClick(abilityKey: string): void {
    this.rollBus.requestAbility(abilityKey, 'NORMAL');
  }

  onAbilityRightClick(abilityKey: string, event: MouseEvent): void {
    event.preventDefault();
    this.pendingRollRequest = { kind: 'ability', key: abilityKey };
    this.openRollModePopup(event);
  }

  private openRollModePopup(event: MouseEvent): void {
    // Position popup near the cursor but ensure it stays on screen
    const offsetX = 10;
    const offsetY = 10;
    const popupWidth = 180;
    const popupHeight = 150;
    
    let x = event.clientX + offsetX;
    let y = event.clientY + offsetY;
    
    // Keep popup on screen
    if (x + popupWidth > window.innerWidth) {
      x = event.clientX - popupWidth - offsetX;
    }
    if (y + popupHeight > window.innerHeight) {
      y = event.clientY - popupHeight - offsetY;
    }
    
    this.rollModePopupX = Math.max(0, x);
    this.rollModePopupY = Math.max(0, y);
    this.rollModePopupVisible = true;
  }

  closeRollModePopup(): void {
    this.rollModePopupVisible = false;
    this.pendingRollRequest = null;
  }

  onRollModeSelected(mode: UiRollMode): void {
    if (!this.pendingRollRequest) {
      this.closeRollModePopup();
      return;
    }

    const request = this.pendingRollRequest;
    
    switch (request.kind) {
      case 'skill':
        this.rollBus.requestSkill(request.key, mode);
        break;
      case 'save':
        this.rollBus.requestSavingThrow(request.key as 'str' | 'dex' | 'con' | 'int' | 'wis' | 'cha', mode);
        break;
      case 'ability':
        this.rollBus.requestAbility(request.key, mode);
        break;
      case 'attack':
        if (this.inventoryActions) {
          this.inventoryActions.rollAttackAndDamage(request.item, mode as any);
        }
        break;
      case 'use':
        if (this.inventoryActions) {
          if (request.item.type === 'CONSUMABLE') {
            this.inventoryActions.useConsumable(request.item);
          } else if (this.hasToolsEffect(request.item)) {
            this.inventoryActions.useItemGeneric(request.item, mode as any);
          }
        }
        break;
      case 'initiative':
        this.rollBus.requestInitiative(mode);
        break;
    }

    this.closeRollModePopup();
  }

  // === Initiative handlers ===
  onInitiativeClick(): void {
    this.rollBus.requestInitiative('NORMAL');
  }

  onInitiativeRightClick(event: MouseEvent): void {
    event.preventDefault();
    // Check if there are initiative toggles - if so, use old popup via player-card
    if (this.playerCardRef && this.hasInitiativeToggles()) {
      this.playerCardRef.callInitiativeModeDialog(event);
    } else {
      // Use new simple popup
      this.pendingRollRequest = { kind: 'initiative', key: 'initiative' };
      this.openRollModePopup(event);
    }
  }

  private hasInitiativeToggles(): boolean {
    // Check for CHECK_BONUS effects that apply to initiative
    const card = this.playerCardStateService.playerCard$();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];
    
    for (const item of items) {
      const effects = item?.properties?.effects || [];
      for (const e of effects) {
        if (e?.type === 'CHECK_BONUS') {
          const raw = e?.properties?.appliesTo;
          const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
          if (list.includes('initiative')) return true;
        }
      }
    }
    for (const spell of spells) {
      const effects = (spell as any)?.effects || [];
      for (const e of effects) {
        if (e?.type === 'CHECK_BONUS') {
          const raw = e?.properties?.appliesTo;
          const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
          if (list.includes('initiative')) return true;
        }
      }
    }
    return false;
  }

  // === Edit mode handlers ===
  toggleEditMode(): void {
    // Toggle the overlay modal directly (don't trigger old player-card edit mode)
    this.editModeActive.set(!this.editModeActive());
  }

  saveCharacterEdit(): void {
    if (this.playerCardRef) {
      this.playerCardRef.saveChanges();
    }
    this.editModeActive.set(false);
  }

  cancelCharacterEdit(): void {
    // Revert form changes by re-patching from current playerCard state
    if (this.playerCardRef) {
      // The player-card has logic to reset form on cancel, we just close the modal
      // Form wasn't saved so playerCardStateService still has original values
    }
    this.editModeActive.set(false);
  }

  // === Rest handlers ===
  handleShortRest(): void {
    if (this.playerCardRef) {
      this.playerCardRef.handleShortRest();
    }
  }

  handleLongRest(): void {
    if (this.playerCardRef) {
      this.playerCardRef.handleLongRest();
    }
  }

  // === Onboarding helpers ===
  onboardingCompleted(): boolean {
    return this.onboardingCompleteState();
  }

  private isMinimalComplete(): boolean {
    const c = this.playerCard();
    if (!c) return false;
    const hasReq = !!c.name && !!c.race && !!(c as any).class && typeof c.level === 'number' && c.level >= 1;
    const ab = (c as any).abilities || {};
    const abOk = ['str','dex','con','int','wis','cha'].every(k => Number.isFinite((ab as any)[k]));
    const bonus = !!(c as any).hp || Array.isArray((c as any).loot) && (c as any).loot.length > 0 || Array.isArray((c as any).spells) && (c as any).spells.length > 0 || this.hasAnySkillProficiency(c);
    return hasReq && abOk && !!bonus;
  }

  private hasAnySkillProficiency(c: any): boolean {
    const sk = c?.skills || {};
    return Object.values(sk).some((v: any) => !!v?.proficient);
  }

  canCommitCharacter(): boolean {
    return this.isMinimalComplete();
  }

  onCommitCharacter(): void {
    if (!this.isMinimalComplete()) {
      // do nothing; UI keeps button disabled
      return;
    }
    const sure = confirm('Are you sure you want to keep this character and start the campaign? This will clear setup chat.');
    if (!sure) return;
    const name = String(this.playerCard()?.name || '').trim() || 'Unnamed';
    this.commitCharacterWithName(name, false);
  }

  private commitCharacterWithName(rawName: string, overwrite: boolean): void {
    const name = String(rawName || '').trim() || 'Unnamed';
    this.chatService.commitOnboarding(name, overwrite)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: res => this.handleCommitResponse(res, name),
        error: err => this.handleCommitError(err, name)
      });
  }

  private handleCommitResponse(res: any, attemptedName: string): void {
    if ((res as any)?.reason === 'name_exists') {
      this.promptNameConflictResolution(attemptedName);
      return;
    }
    this.afterCommitSuccess(res);
  }

  private handleCommitError(error: HttpErrorResponse, attemptedName: string): void {
    const reason = error?.error?.reason || error?.error;
    if (error?.status === 409 && reason === 'name_exists') {
      this.promptNameConflictResolution(attemptedName);
      return;
    }
    console.error('[Commit] Failed to keep character', error);
    alert('Unable to keep the character right now. Please try again in a moment.');
  }

  private promptNameConflictResolution(conflictName: string): void {
    const overwrite = confirm(`Character '${conflictName}' already exists in your library. Overwrite it? Click Cancel to choose a new name.`);
    if (overwrite) {
      this.commitCharacterWithName(conflictName, true);
      return;
    }
    const suggested = conflictName ? `${conflictName}-1` : 'Unnamed Hero';
    const newName = (prompt('Enter a new character name:', suggested) || '').trim();
    if (!newName) {
      return;
    }
    this.applyPlayerNameChange(newName);
    this.commitCharacterWithName(newName, false);
  }

  private applyPlayerNameChange(newName: string): void {
    const current = this.playerCard();
    if (!current) return;
    this.playerCardStateService.updatePlayerCard({ ...current, name: newName } as PlayerCard);
  }

  private afterCommitSuccess(res: any): void {
    if (!(res && (res.success === true))) return;
    this.phaseTracker.setPhase('quiz');
    // Persist playerCardId if backend returned it
    try {
      const returnedId = (res as any)?.playerCardId;
      if (typeof returnedId === 'number' && Number.isFinite(returnedId)) {
        this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.PLAYER_CARD_ID, String(returnedId));
        try { console.log('[Commit] Stored PLAYER_CARD_ID from commit response:', returnedId); } catch {}
      } else {
        try { console.warn('[Commit] No playerCardId in response; will rely on subsequent save/read flow.'); } catch {}
      }
    } catch {}
    // Mark onboarding complete locally
    this.onboardingCompleteState.set(true);
    // Clear message history locally
    this.messages = [];
    this.saveMessageToHistory(JSON.stringify(this.messages));
    // Navigate to Session 0 Quiz next
    void this.router.navigate([RouteNames.sessionZeroQuiz]);
  }

  // === Session 0 helpers ===
  sessionZeroActive(): boolean { return this.sessionZeroMode(); }

  /**
   * Try to bind save ID for Session Zero using backend-authoritative CampaignBindingService.
   * 
   * NOTE: No longer uses heuristic fallback (slug + playerCardId).
   * Session ID is the ONLY key for campaign binding - backend is authoritative.
   */
  private async tryBindSaveIdForSessionZero(reason: string = 'manual', ensureRefresh: boolean = false): Promise<void> {
    const active = this.saves.activeSaveId();
    if (active) {
      try { console.log('[Session0] Save id already present, skip bind', { reason, active }); } catch {}
      this.logSaveDebug('session0_bind_skip', { reason, active });
      return;
    }

    const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      console.warn('[Session0] No session ID available for binding');
      this.logSaveDebug('session0_bind_no_session', { reason });
      return;
    }

    try { 
      console.log('[Session0] Bind attempt using CampaignBindingService', { reason, sessionId }); 
    } catch {}
    this.logSaveDebug('session0_bind_attempt', { reason, sessionId, method: 'backend-authoritative' });

    // Use backend-authoritative CampaignBindingService
    try {
      const binding = await this.campaignBindingService.resolveCampaignBinding(sessionId, ensureRefresh);
      
      if (binding?.campaignId) {
        console.log('[Session0] Backend binding found:', binding.campaignId);
        this.saves.setActiveSaveId(binding.campaignId);
        this.logSaveDebug('session0_bind_success', { reason, campaignId: binding.campaignId });
        return;
      }
      
      // No binding found - this is expected for new campaigns
      console.log('[Session0] No campaign found for session (expected for new campaigns):', sessionId);
      this.logSaveDebug('session0_bind_no_match', { reason, sessionId });
    } catch (err) {
      console.warn('[Session0] Backend binding lookup failed:', err);
      this.logSaveDebug('session0_bind_error', { reason, sessionId, error: String(err) });
    }
  }

  startGameFromSessionZero(): void {
    if (this.blockIfChainActive('Finish Session 0')) {
      return;
    }
    if (this.sessionZeroFinishPending) {
      return;
    }
    const sure = confirm('Start the game now? Session 0 chat will remain visible and we will switch to the normal game.');
    if (!sure) {
      return;
    }
    this.sessionZeroFinishPending = true;

    const pc = this.playerCard();
    const isPremade = !!(pc as any)?._premade;
    const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);

    console.log('[StartGame] Session 0 finish initiated', {
      sessionId,
      isPremade,
      playerCardName: pc?.name,
      playerCardId: (pc as any)?.id
    });

    if (!isPremade && sessionId) {
      console.log('[StartGame] Custom character detected, checking shadow count...');
      this.chatService.getShadowCount().subscribe({
        next: (res) => {
          console.log('[StartGame] Shadow count check successful', { count: res.count });
          if (res.count >= 5) {
            const proceed = confirm('You have reached the limit of 5 saved characters.\n\nClick OK to delete the oldest character and save this one.\nClick Cancel to return.');
            if (proceed) {
              console.log('[StartGame] User confirmed deletion of oldest, proceeding with shadow copy (replaceOldest=true)');
              this.executeShadowCopy(sessionId, true);
            } else {
              console.log('[StartGame] User cancelled, skipping shadow copy');
              this.finishSessionZero();
            }
          } else {
            console.log('[StartGame] Shadow count below limit, proceeding with shadow copy (replaceOldest=false)');
            this.executeShadowCopy(sessionId, false);
          }
        },
        error: (err) => {
          console.error('[StartGame] Failed to check shadow count', {
            error: err,
            status: err?.status,
            message: err?.message,
            url: err?.url
          });
          this.finishSessionZero();
        }
      });
    } else {
      if (isPremade) {
        console.log('[StartGame] Premade character detected, skipping shadow copy');
      } else {
        console.warn('[StartGame] No sessionId available, skipping shadow copy', { sessionId });
      }
      this.finishSessionZero();
    }
  }

  private executeShadowCopy(sessionId: string, replaceOldest: boolean): void {
    console.log('[StartGame] Executing shadow copy', { sessionId, replaceOldest });
    this.chatService.createShadowCopy(sessionId, replaceOldest, false).subscribe({
      next: (res) => {
        console.log('[StartGame] Shadow copy successful', { response: res });
        this.finishSessionZero();
      },
      error: (err) => {
        console.error('[StartGame] Shadow copy failed', {
          error: err,
          status: err?.status,
          statusText: err?.statusText,
          message: err?.message,
          errorBody: err?.error,
          url: err?.url
        });
        // Proceed anyway? Or warn user? 
        // Plan implies "we store it...". Failure means data loss of the "template".
        // But the game still starts.
        this.finishSessionZero();
      }
    });
  }

  onManualShadowSaveClick(): void {
    if (this.blockIfChainActive('Save to library')) {
      return;
    }
    const confirmed = confirm('Save a snapshot of this character to Your Characters? This creates a copy you can reuse later.');
    if (!confirmed) {
      return;
    }
    this.saveSnapshotToShadowCampaign();
  }

  private saveSnapshotToShadowCampaign(): void {
    const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      this.messageService.add({ severity: 'warn', summary: 'Unavailable', detail: 'Session expired. Please refresh and try again.' });
      return;
    }

    this.manualShadowSaveInProgress = true;
    this.chatService.getShadowCount().pipe(
      take(1),
      switchMap((res) => {
        let replaceOldest = false;
        if ((res?.count ?? 0) >= 5) {
          const proceed = confirm('You already have 5 saved characters.\n\nClick OK to delete the oldest and save this one.\nClick Cancel to keep your current library.');
          if (!proceed) {
            this.messageService.add({ severity: 'info', summary: 'Cancelled', detail: 'Character was not saved.' });
            return of(null);
          }
          replaceOldest = true;
        }

        return this.chatService.createShadowCopy(sessionId, replaceOldest, true).pipe(
          take(1),
          map((response) => ({ response, replaceOldest }))
        );
      }),
      finalize(() => {
        this.manualShadowSaveInProgress = false;
      })
    ).subscribe({
      next: (result) => {
        if (!result) {
          return;
        }
        const { response, replaceOldest } = result;
        if (response?.skipped) {
          this.messageService.add({ severity: 'info', summary: 'No changes', detail: 'Character already existed in Your Characters.' });
          return;
        }
        this.messageService.add({
          severity: 'success',
          summary: 'Character saved',
          detail: replaceOldest ? 'Oldest entry replaced in Your Characters.' : 'Snapshot saved to Your Characters.'
        });
      },
      error: (err: HttpErrorResponse) => {
        const detail = err?.error?.error || err?.message || 'Unexpected error.';
        this.messageService.add({ severity: 'error', summary: 'Save failed', detail });
      }
    });
  }

  private finishSessionZero(): void {
    console.log('[SESSION0_DEBUG] 🚀 finishSessionZero() called, current messages count:', this.messages?.length);
    this.chatService.completeSessionZero()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res: any) => {
          console.log('[SESSION0_DEBUG] ✅ completeSessionZero API success, response:', res);
          // Persist playerCardId if backend returned it (premade flow)
          try {
            const returnedId = res?.playerCardId;
            if (typeof returnedId === 'number' && Number.isFinite(returnedId)) {
              this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.PLAYER_CARD_ID, String(returnedId));
              try { console.log('[StartGame] Stored PLAYER_CARD_ID from session0/complete response:', returnedId); } catch {}
            } else {
              try { console.warn('[StartGame] No playerCardId in session0/complete response; will rely on subsequent save/read flow.'); } catch {}
            }
          } catch {}
          // Reflect onboarding completed immediately in UI
          this.onboardingCompleteState.set(true);
          // Switch to normal campaign mode (Narrative + Editor agents)
          this.sessionZeroMode.set(false);
          this.chatHistoryService.setSessionZeroMode(false);
          this.phaseTracker.setPhase('play');
          console.log('[SESSION0_DEBUG] Mode switched to play, sessionZeroMode=false');

          // Persist current transcript into campaign history without erasing Session 0 history
          this.saveMessageToHistory(JSON.stringify(this.messages));
          console.log('[SESSION0_DEBUG] Saved message history, messages count:', this.messages?.length);
          // Do NOT create a new save here. Campaign is already created on /session0/chat
          // and saving is handled by backend + autosave snapshot on turns.
          // Append a visible kickoff message and send a normal turn to the Narrative agent
          const kickoff = "Session 0 is complete. Let's start the game now. Please begin the opening scene.";
          this.pushMessage({ role: 'user', content: kickoff });
          console.log('[SESSION0_DEBUG] Pushed user kickoff message, messages count:', this.messages?.length);
          this.saveMessageToHistory(JSON.stringify(this.messages));
          this.autoSaveSnapshot();
          console.log('[SESSION0_DEBUG] 📤 Calling sendKickoffAfterSessionZero...');
          this.sendKickoffAfterSessionZero(kickoff);
        },
        error: (err) => {
          console.error('[StartGame] Session0 completion failed', err);
          this.sessionZeroFinishPending = false;
          this.messageService.add({
            severity: 'error',
            summary: 'Unable to start game',
            detail: 'Session 0 completion failed. Please try again.'
          });
        }
      });
  }

  private currentAdventureSlug(): string {
    try { return sessionStorage.getItem(sessionStorageKeys.ADVENTURE_SLUG as any) || ''; } catch { return ''; }
  }

  /**
   * @deprecated No longer needed - heuristic slug fallback has been removed.
   * Campaign binding now uses backend-authoritative CampaignBindingService
   * with session ID as the only key.
   */
  private shouldBlockSlugFallback(sessionId?: string | null): boolean {
    // No longer needed - keeping for backward compatibility during transition
    return false;
  }

  private buildSaveName(): string {
    const slug = this.currentAdventureSlug();
    const who = String(this.playerCard()?.name || '').trim() || 'Unnamed';
    const dt = new Date();
    const stamp = `${dt.getFullYear()}-${String(dt.getMonth()+1).padStart(2,'0')}-${String(dt.getDate()).padStart(2,'0')}`;
    return `${slug || 'Campaign'} — ${who} — ${stamp}`;
  }

  private snapshotState(): { preferences: string; synopsis: string; playerNotes: string; storyNotes: string; playerCardJson: string; adventureSummary: any; messages: any[] } {
    const prefs = (this.preferencesService.getPreferences() || '');
    const synopsis = (this.synopsisService.getSynopsis() || '');
    const playerNotes = (this.playerNotesService.getNotes() || '');
    const storyNotes = (this.storyNotesService.getStoryNotes() || '');
    const currentCard = this.playerCard();
    const phase = this.phaseTracker.getPhase();

    // Validate player card before saving
    let playerCardJson = '{}';
    if (currentCard && typeof currentCard === 'object' && (currentCard.name || currentCard.class || currentCard.level)) {
      // Normalize spells: mirror tags into properties.tags to preserve on backend
      const normalizeCard = (card: any) => {
        const out: any = { ...(card || {}) };
        const spells: any[] = Array.isArray(out.spells) ? out.spells : [];
        out.spells = spells.map((s: any) => {
          const tagsTop: string[] = Array.isArray(s?.tags) ? s.tags : [];
          const tagsProps: string[] = Array.isArray(s?.properties?.tags) ? s.properties.tags : [];
          const merged = Array.from(new Set([...(tagsTop || []), ...(tagsProps || [])]));
          return { ...s, tags: merged, properties: { ...(s?.properties || {}), tags: merged } };
        });
        if (phase) {
          out._phase = phase;
        }
        return out;
      };
      playerCardJson = JSON.stringify(normalizeCard(currentCard));
    } else {
      console.warn('[Save] Player card is invalid, using empty object');
    }

    const summary = this.campaignSummary();
    const preferencesWithPhase = this.embedPhaseMetadata(prefs, phase);
    return { preferences: preferencesWithPhase, synopsis, playerNotes, storyNotes, playerCardJson, adventureSummary: summary, messages: this.messages.map(m => ({ role: m.role, content: m.content })) };
  }

  private createInitialSave(): void {
    const existing = this.resolveExistingSaveIdForContext();
    if (existing) {
      console.log('[InitialSave] Found existing save id, rebinding instead of creating', existing);
      try { console.log('[InitialSave] Existing save id reused', existing); } catch {}
      this.logSaveDebug('initial_save_reuse', { existing });
      this.saves.setActiveSaveId(existing);
      this.autoSaveSnapshot();
      return;
    }
    const id = this.saves.activeSaveId() || '';
    const name = this.buildSaveName();
    const now = Date.now();
    const slug = this.currentAdventureSlug();
    try { console.log('[InitialSave] Creating new save payload', { id, name, slug, sessionId: this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) }); } catch {}
    this.logSaveDebug('initial_save_create', { id, name, slug });
    const snap = this.snapshotState();
    this.saves.createOrUpdate({ id, name, adventureSlug: slug, createdAt: now, lastPlayed: now, ...snap }).subscribe({
      next: saved => {
        try {
          const newId = (saved && (saved as any).id) ? String((saved as any).id) : '';
          if (newId) {
            this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID, newId);
            this.saves.setActiveSaveId(newId);
          } else {
            console.warn('[InitialSave] Server returned no id for created campaign');
            this.logSaveDebug('initial_save_missing_id', { name, slug });
          }
        } catch {}
        this.saves.refresh();
      },
      error: (err) => {
        try { console.error('[InitialSave] createOrUpdate failed', err); } catch {}
        this.logSaveDebug('initial_save_error', { error: String(err) });
        this._initialSaveAttempted = false;
      }
    });
  }

  private autoSaveSnapshot(): void {
    console.log('[DELETE_DEBUG] autoSaveSnapshot called');
    let id = this.saves.activeSaveId();
    console.log('[DELETE_DEBUG] Initial activeSaveId:', id);
    if (!id) {
      id = this.resolveExistingSaveIdForContext();
      if (id) {
        console.log('[AutoSave] Recovered save id for autosave', id);
        this.logSaveDebug('autosave_recovered_id', { id });
        this.saves.setActiveSaveId(id);
      } else {
        try {
          this.saves.refresh();
        } catch {}
        console.warn('[DELETE_DEBUG] ⚠️ NO SAVE ID - AUTOSAVE SKIPPED! This is likely the bug.');
        console.warn('[AutoSave] No active save id and no matching save found. Skipping autosave.');
        this.logSaveDebug('autosave_no_id', {});
        return;
      }
    }
    const now = Date.now();
    const name = this.buildSaveName();
    const slug = this.currentAdventureSlug();
    const snap = this.snapshotState();
    console.log('[DELETE_DEBUG] Sending to backend - messages count:', snap.messages?.length);
    console.log('[AutoSave] Upserting save', { id, name, slug, messages: snap.messages?.length, pcLen: snap.playerCardJson?.length, prefsLen: snap.preferences?.length, synopsisLen: snap.synopsis?.length });
    this.saves.createOrUpdate({ id, name, adventureSlug: slug, lastPlayed: now, ...snap }).subscribe({ next: () => {
      console.log('[DELETE_DEBUG] ✅ Backend save SUCCESS - messages persisted');
      console.log('[AutoSave] Upsert OK, refreshing list');
      this.saves.refresh();
    }, error: (e) => {
      console.error('[DELETE_DEBUG] ❌ Backend save FAILED:', e);
      console.error('[AutoSave] Upsert failed:', e);
      this._initialSaveAttempted = false;
    } });
  }

  /**
   * Save snapshot and execute callback after successful save.
   * Used when we need to ensure save completes before navigation.
   */
  private autoSaveSnapshotThen(onSuccess: () => void): void {
    console.log('[SESSION0_DEBUG] 💾 autoSaveSnapshotThen called');
    console.log('[SESSION0_DEBUG] Current this.messages count:', this.messages?.length);
    console.log('[SESSION0_DEBUG] Last message:', this.messages?.[this.messages.length - 1]?.role, this.messages?.[this.messages.length - 1]?.content?.substring(0, 50));
    let id = this.saves.activeSaveId();
    console.log('[SESSION0_DEBUG] activeSaveId:', id);
    if (!id) {
      id = this.resolveExistingSaveIdForContext();
      if (id) {
        console.log('[SESSION0_DEBUG] Recovered save id:', id);
        this.saves.setActiveSaveId(id);
      } else {
        try {
          this.saves.refresh();
        } catch {}
        console.warn('[SESSION0_DEBUG] ⚠️ No active save id. Executing callback anyway.');
        onSuccess();
        return;
      }
    }
    const now = Date.now();
    const name = this.buildSaveName();
    const slug = this.currentAdventureSlug();
    const snap = this.snapshotState();
    console.log('[SESSION0_DEBUG] 📦 Snapshot prepared:', { 
      id, 
      name, 
      slug, 
      messagesCount: snap.messages?.length,
      lastMsgRole: snap.messages?.[snap.messages.length - 1]?.role,
      lastMsgPreview: snap.messages?.[snap.messages.length - 1]?.content?.substring(0, 50)
    });
    
    // First, force the ChatHistoryService to save messages immediately (bypasses 1500ms debounce)
    console.log('[SESSION0_DEBUG] 🔄 Forcing ChatHistoryService save before upsert...');
    this.chatHistoryService.forceSaveToBackend().then(chatSaved => {
      console.log('[SESSION0_DEBUG] ChatHistoryService force save result:', chatSaved);
      
      // Now do the upsert save
      this.saves.createOrUpdate({ id, name, adventureSlug: slug, lastPlayed: now, ...snap }).subscribe({
        next: () => {
          console.log('[SESSION0_DEBUG] ✅ Upsert SUCCESS - executing callback');
          this.saves.refresh();
          onSuccess();
        },
        error: (e) => {
          console.error('[AutoSave] ❌ Save FAILED:', e);
          this._initialSaveAttempted = false;
          // Still execute callback on error to prevent user from being stuck
          onSuccess();
        }
      });
    }).catch(err => {
      console.error('[SESSION0_DEBUG] ❌ ChatHistoryService force save error:', err);
      // Still try the upsert and callback even if force save failed
      this.saves.createOrUpdate({ id, name, adventureSlug: slug, lastPlayed: now, ...snap }).subscribe({
        next: () => {
          this.saves.refresh();
          onSuccess();
        },
        error: () => onSuccess()
      });
    });
  }

  /**
   * Resolve existing save/campaign ID for the current context.
   * Uses backend-authoritative CampaignBindingService - no heuristic fallback.
   * 
   * NOTE: This is now a synchronous check of cached binding only.
   * For async resolution, use campaignBindingService.resolveCampaignBinding() directly.
   */
  private resolveExistingSaveIdForContext(): string | null {
    const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    
    // Use CampaignBindingService (backend-authoritative)
    const binding = this.campaignBindingService.getBinding();
    
    // Only return if binding matches current session
    if (binding && binding.sessionId === sessionId) {
      console.log('[SaveIdResolve] Using CampaignBindingService:', { sessionId, campaignId: binding.campaignId });
      this.logSaveDebug('saveid_resolve_binding', { sessionId, campaignId: binding.campaignId });
      return binding.campaignId;
    }
    
    // No cached binding - caller should trigger async resolution if needed
    console.log('[SaveIdResolve] No cached binding for session:', sessionId);
    this.logSaveDebug('saveid_resolve_none', { sessionId });
    return null;
  }

  private _initialSaveAttempted = false;
  private triggerInitialSaveIfMissing(): void {
    if (this._initialSaveAttempted) return;
    this._initialSaveAttempted = true;
    try {
      console.log('[InitialSave] trigger called', {
        sessionZero: this.sessionZeroMode(),
        activeId: this.saves.activeSaveId(),
        sessionId: this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID)
      });
    } catch {}
    if (!this.saves.activeSaveId() && this.resolverData?.mode === 'load' && this.resolverData.campaignId) {
      this.saves.setActiveSaveId(this.resolverData.campaignId);
    }
    const hasId = !!this.saves.activeSaveId();
    if (!hasId) {
      this.createInitialSave();
    } else {
      this.autoSaveSnapshot();
    }
  }

  // Bug report dialog state
  bugDialogOpen = false;
  bugMessage = '';
  bugError: string | null = null;
  bugSending = false;
  private _lastBugReportAt = 0;
  bugThanksTick = 0;

  openBugReportDialog(): void {
    this.bugError = null;
    try { console.log('[BugReport] dialog opened'); } catch {}
    this.bugMessage = '';
    this.bugDialogOpen = true;
  }

  closeBugReportDialog(): void {
    try { console.log('[BugReport] dialog closed'); } catch {}
    this.bugDialogOpen = false;
  }

  private collectHeroJson(): any {
    try {
      const raw = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);
      return raw ? JSON.parse(raw) : null;
    } catch { return null; }
  }

  private collectAdventureSnapshotAsync(): Promise<any> {
    return new Promise((resolve) => {
      const id = this.saves.activeSaveId();
      if (!id) {
        const name = this.buildSaveName();
        const slug = this.currentAdventureSlug();
        const snap = this.snapshotState();
        const now = Date.now();
        resolve({ id: '', name, adventureSlug: slug, lastPlayed: now, ...snap });
        return;
      }
      this.saves.read(id).subscribe({
        next: (save) => resolve(save),
        error: () => {
          const name = this.buildSaveName();
          const slug = this.currentAdventureSlug();
          const snap = this.snapshotState();
          const now = Date.now();
          resolve({ id, name, adventureSlug: slug, lastPlayed: now, ...snap });
        }
      });
    });
  }

  async sendBugReport(): Promise<void> {
    if (this.bugSending) return;
    const now = Date.now();
    if (now - this._lastBugReportAt < 15000) {
      this.bugError = 'Please wait a few seconds before sending another report.';
      return;
    }
    const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      this.bugError = "Seems like you're not logged in";
      return;
    }
    this.bugSending = true;
    this.bugError = null;
    try {
      const adventure = await this.collectAdventureSnapshotAsync();
      const hero = this.collectHeroJson();
      try {
        const dbg = {
          msgLen: (this.bugMessage || '').length,
          hasHero: !!hero,
          hasAdventure: !!adventure,
          advSize: adventure ? JSON.stringify(adventure).length : 0,
          heroSize: hero ? JSON.stringify(hero).length : 0
        };
        console.log('[BugReport] payload prep', dbg);
      } catch {}
      const client: any = {
        url: typeof location !== 'undefined' ? location.href : null,
        userAgent: typeof navigator !== 'undefined' ? navigator.userAgent : null,
        screen: (typeof screen !== 'undefined' && screen) ? `${screen.width}x${screen.height}` : null
      };
      const payload = { message: this.bugMessage || '', sessionId, hero, adventure, client };
      try { console.log('[BugReport] sending POST /api/bug-report'); } catch {}
      this.bugReportService.send(payload).subscribe({
        next: () => {
          try { console.log('[BugReport] send OK'); } catch {}
          this._lastBugReportAt = Date.now();
          this.bugSending = false;
          this.bugDialogOpen = false;
          this.bugThanksTick = Date.now();
        },
        error: () => {
          try { console.error('[BugReport] send failed'); } catch {}
          this.bugSending = false;
          this.bugError = 'Failed to send. Are you logged in?';
        }
      });
    } catch (e) {
      try { console.error('[BugReport] unexpected error', e); } catch {}
      this.bugSending = false;
      this.bugError = 'Unexpected error';
    }
  }

  private randomId(): string {
    try {
      if (typeof crypto !== 'undefined' && (crypto as any).randomUUID) {
        return (crypto as any).randomUUID();
      }
      if (typeof crypto !== 'undefined' && (crypto as any).getRandomValues) {
        const arr = new Uint32Array(4);
        (crypto as any).getRandomValues(arr);
        return Array.from(arr).map(n => n.toString(16).padStart(8, '0')).join('-');
      }
    } catch {}
    return 'id-' + Math.random().toString(36).slice(2) + Date.now().toString(36);
  }

  exportCurrentSave(): void {
    
    const id = this.saves.activeSaveId();
    if (!id) {
      // Legacy session without a save: create one from current snapshot, then export
      const newId = this.randomId();
      const name = this.buildSaveName();
      const now = Date.now();
      const slug = this.currentAdventureSlug();
      const snap = this.snapshotState();
      this.saves.createOrUpdate({ id: newId, name, adventureSlug: slug, createdAt: now, lastPlayed: now, ...snap }).subscribe({
        next: save => {
        try { this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.ACTIVE_SAVE_ID, newId); } catch {}
        this.saves.setActiveSaveId(newId);
        this.saves.refresh();
        this.downloadSaveAsJson(save);
        },
        error: () => {
          const save = { id: newId, name, adventureSlug: slug, createdAt: now, lastPlayed: now, ...snap } as any;
          this.downloadSaveAsJson(save);
        }
      });
      return;
    }
    this.saves.read(id).subscribe({
      next: save => {
        this.downloadSaveAsJson(save);
      },
      error: () => {
        const now = Date.now();
        const name = this.buildSaveName();
        const slug = this.currentAdventureSlug();
        const snap = this.snapshotState();
        const save = { id, name, adventureSlug: slug, lastPlayed: now, ...snap } as any;
        this.downloadSaveAsJson(save);
      }
    });
  }

  private downloadSaveAsJson(save: any): void {
    const blob = new Blob([JSON.stringify([save], null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    const name = (save?.name || 'adventure') + '.json';
    a.download = name.replace(/\s+/g, '_');
    a.click();
    URL.revokeObjectURL(url);
  }

  exportHeroToText(): void {
    try {
      const raw = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);
      const pretty = raw ? JSON.stringify(JSON.parse(raw), null, 2) : 'null';
      const blob = new Blob([pretty], { type: 'text/plain;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      const who = String(this.playerCard()?.name || 'HERO').trim() || 'HERO';
      a.download = `${who}_HERO.txt`.replace(/\s+/g, '_');
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      const blob = new Blob(['<error reading HERO from session storage>'], { type: 'text/plain;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = 'HERO.txt';
      a.click();
      URL.revokeObjectURL(url);
    }
  }

  private hydrateFromSave(save: any, source: string = '[Restore]'): void {
    console.log('[SESSION0_DEBUG] 🔄 hydrateFromSave called, source:', source);
    console.log('[SESSION0_DEBUG] Incoming save messages count:', save?.messages?.length);
    console.log('[SESSION0_DEBUG] Current this.messages count BEFORE hydrate:', this.messages?.length);
    console.log('[SESSION0_DEBUG] Incoming last message:', save?.messages?.[save?.messages?.length - 1]?.role, save?.messages?.[save?.messages?.length - 1]?.content?.substring(0, 50));
    if (!save) {
      console.warn(`${source} Missing save payload for hydrate`);
      return;
    }
    try {
      if (save?.id || save?.sessionId) {
        this.saves.syncFromRoute(save?.id ? String(save.id) : null, save?.sessionId ? String(save.sessionId) : null);
      }
      if (save.sessionId) {
        this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.SESSION_ID, String(save.sessionId));
        console.log(`${source} Applied sessionId from save:`, save.sessionId);
      } else {
         console.warn(`${source} Save has no sessionId!`);
      }
      if (typeof save.adventureSlug === 'string' && save.adventureSlug.trim()) {
        this.sessionStorageService.saveItemToSessionStorage(sessionStorageKeys.ADVENTURE_SLUG, save.adventureSlug.trim());
        console.log(`${source} Applied adventureSlug from save:`, save.adventureSlug);
      }

      // BACKEND-AUTHORITATIVE: Always use server messages as source of truth
      const serverMessages = Array.isArray(save.messages) 
        ? save.messages.map((m: any) => ({ role: m.role, content: m.content }))
        : [];
      
      console.log('[CHAT_HISTORY_DEBUG] hydrateFromSave - using backend messages as source of truth');
      console.log('[CHAT_HISTORY_DEBUG] Server message count:', serverMessages.length);
      
      // Hydrate ChatHistoryService from backend (this sets local state + cache, without triggering save)
      this.chatHistoryService.hydrateFromBackend(serverMessages);
      this.messages = serverMessages;
      console.log(`${source} Restored messages from backend:`, this.messages.length);

      if (typeof save.playerCardJson === 'string' && save.playerCardJson.length > 0) {
        try {
          // Backend-authoritative: use hydrateFromBackend (backend ALWAYS wins)
          console.log('[PLAYER_CARD_DEBUG] hydrateFromSave - using backend playerCardJson as source of truth, len:', save.playerCardJson?.length);
          this.playerCardStateService.hydrateFromBackend(save.playerCardJson);
        } catch (e) {
          console.error('[PLAYER_CARD_DEBUG] Failed to hydrate player card from backend:', e);
          this.loadFromSessionAndSaveToDatabase();
        }
      } else {
        console.warn('[PLAYER_CARD_DEBUG] No playerCardJson in save data, using session storage fallback');
        this.loadFromSessionAndSaveToDatabase();
      }
      if (typeof save.adventureSummary === 'string' && save.adventureSummary.length > 0) {
        try {
          this.playerCardStateService.parseAndSaveSummary(JSON.stringify({ summary: JSON.parse(save.adventureSummary) }));
        } catch {}
      } else if (save?.adventureSummary && typeof save.adventureSummary === 'object') {
        try {
          this.playerCardStateService.parseAndSaveSummary(JSON.stringify({ summary: save.adventureSummary }));
        } catch {}
      }
      // Hydrate settings from backend (these are now backend-authoritative)
      if (typeof save.preferences === 'string') {
        console.log('[PREFS_DEBUG] hydrateFromSave - save.preferences exists, len:', save.preferences?.length);
        const parsed = this.stripPhaseMetadata(save.preferences);
        console.log('[PREFS_DEBUG] hydrateFromSave - parsed phase:', parsed.phase, 'valueLen:', parsed.value?.length);
        if (parsed.phase) {
          this.phaseTracker.setPhase(parsed.phase);
        }
        try { this.preferencesService.hydrateFromBackend(parsed.value); } catch (e) { console.error('[PREFS_DEBUG] hydrateFromBackend threw:', e); }
      } else {
        console.log('[PREFS_DEBUG] hydrateFromSave - NO preferences in save data!');
      }
      if (typeof save.synopsis === 'string') {
        console.log('[SYNOPSIS_TRACE] 🔟 dnd-chat hydrateFromSave - save.synopsis exists, len:', save.synopsis?.length);
        console.log('[SYNOPSIS_TRACE] 🔟 dnd-chat hydrateFromSave - synopsis preview:', save.synopsis?.substring(0, 100));
        console.log('[SYNOPSIS_DEBUG] hydrateFromSave - save.synopsis exists, len:', save.synopsis?.length);
        try { this.synopsisService.hydrateFromBackend(save.synopsis); } catch (e) { console.error('[SYNOPSIS_DEBUG] hydrateFromBackend threw:', e); }
      } else {
        console.log('[SYNOPSIS_TRACE] 🔟 dnd-chat hydrateFromSave - NO synopsis in save data!');
        console.log('[SYNOPSIS_DEBUG] hydrateFromSave - NO synopsis in save data');
      }
      if (typeof save.playerNotes === 'string') {
        console.log('[NOTES_DEBUG] hydrateFromSave - save.playerNotes exists, len:', save.playerNotes?.length);
        try { this.playerNotesService.hydrateFromBackend(save.playerNotes); } catch (e) { console.error('[NOTES_DEBUG] hydrateFromBackend threw:', e); }
      } else {
        console.log('[NOTES_DEBUG] hydrateFromSave - NO playerNotes in save data');
      }
      if (typeof save.storyNotes === 'string') {
        console.log('[STORYNOTES_DEBUG] hydrateFromSave - save.storyNotes exists, len:', save.storyNotes?.length);
        try { this.storyNotesService.hydrateFromBackend(save.storyNotes); } catch (e) { console.error('[STORYNOTES_DEBUG] hydrateFromBackend threw:', e); }
      } else {
        console.log('[STORYNOTES_DEBUG] hydrateFromSave - NO storyNotes in save data');
      }

      const phase = this.phaseTracker.getPhase();
      if (phase === 'session0') {
        this.sessionZeroMode.set(true);
        this.chatHistoryService.setSessionZeroMode(true);
        this.onboardingCompleteState.set(true);
      } else if (phase === 'quiz' || phase === 'create') {
        this.sessionZeroMode.set(false);
        this.chatHistoryService.setSessionZeroMode(false);
        this.onboardingCompleteState.set(false);
      } else {
        this.sessionZeroMode.set(false);
        this.chatHistoryService.setSessionZeroMode(false);
        this.onboardingCompleteState.set(true);
      }
      this.restoredFromSave = true;
      if (!this.sessionZeroMode()) {
        this.navigateToCampaignRoute(true);
      }
    } catch (err) {
      console.error(`${source} Failed to hydrate save`, err);
    }
  }

  private tryRestoreActiveSave(): void {
    console.log('[SESSION0_DEBUG] 📂 tryRestoreActiveSave called');
    let id: string | null = null;
    try {
      id = this.saves.activeSaveId();
      console.log('[SESSION0_DEBUG] activeSaveId:', id);
      if (!id) {
        console.log('[SESSION0_DEBUG] No activeSaveId, returning');
        return;
      }
    } catch (e) {
      console.error('[INVENTORY_DEBUG] Error in tryRestoreActiveSave:', e);
    }
    if (!id) {
      return;
    }
    console.log('[SESSION0_DEBUG] 🌐 Fetching save from backend, id:', id);
    this.saves.read(id).subscribe({
      next: (save) => {
        console.log('[SESSION0_DEBUG] 📥 Backend returned save, messages count:', save?.messages?.length);
        this.hydrateFromSave(save);
      },
      error: (err) => console.error('[Restore] Failed to read save', err)
    });
  }

  private navigateToCampaignRoute(replaceUrl: boolean = false): void {
    const activeId = this.saves.activeSaveId();
    const commands = activeId ? ['/', RouteNames.campaign, activeId] : ['/', RouteNames.campaign];
    console.log('[SESSION0_DEBUG] 🧭 navigateToCampaignRoute - commands:', commands, 'replaceUrl:', replaceUrl);
    console.log('[SESSION0_DEBUG] Current this.messages count at navigation:', this.messages?.length);
    try {
      void this.router.navigate(commands, { replaceUrl });
    } catch (err) {
      console.warn('[Navigate] Failed to navigate to campaign route', err);
    }
  }

  private navigateToSessionZeroRoute(replaceUrl: boolean = false): void {
    const activeId = this.saves.activeSaveId();
    const commands = activeId ? ['/session-zero/play', activeId] : [RouteNames.sessionZeroChat];
    try {
      void this.router.navigate(commands, { replaceUrl });
    } catch (err) {
      console.warn('[Navigate] Failed to navigate to session zero route', err);
    }
  }

  private ensurePlayerCardInitialized(): void {
    const currentCard = this.playerCard();

    // If player card is already initialized, do nothing
    if (currentCard && typeof currentCard === 'object' && (currentCard.name || currentCard.class || currentCard.level)) {
      return;
    }

    console.log('[Delta] Player card not initialized, attempting to initialize from session storage');

    // Try to load from session storage
    const sessionCardJson = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);

    if (sessionCardJson && sessionCardJson !== 'null' && sessionCardJson !== '{}') {
      try {
        const sessionCard = JSON.parse(sessionCardJson);

        // Validate it's a proper player card
        if (sessionCard && typeof sessionCard === 'object' && (sessionCard.name || sessionCard.class || sessionCard.level)) {
          console.log('[Delta] Initializing player card from session storage');
          this.playerCardStateService.updatePlayerCard(sessionCard);
          return;
        }
      } catch (e) {
        console.error('[Delta] Failed to parse session player card:', e);
      }
    }

    // If no valid player card available, log warning but don't create default
    console.warn('[Delta] No valid player card found - delta application may fail');
  }

  private loadFromSessionAndSaveToDatabase(): void {
    // Load player card from session storage
    const sessionCardJson = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);

    if (sessionCardJson && sessionCardJson !== 'null' && sessionCardJson !== '{}') {
      try {
        const sessionCard = JSON.parse(sessionCardJson);

        // Validate it's a proper player card
        if (sessionCard && typeof sessionCard === 'object' && (sessionCard.name || sessionCard.class || sessionCard.level)) {

          // Update local state
          this.playerCardStateService.updatePlayerCard(sessionCard);

          // Update the current save with the valid player card
          const currentSaveId = this.saves.activeSaveId();
          if (currentSaveId) {
            const now = Date.now();
            const name = this.buildSaveName();
            const slug = this.currentAdventureSlug();
            const phase = this.phaseTracker.getPhase();
            const sanitizedCard = this.playerCardStateService.getSanitizedPlayerCardForBackend(sessionCard);
            if (phase) {
              (sanitizedCard as any)._phase = phase;
            }
            const sanitizedJson = JSON.stringify(sanitizedCard);
            const preferencesWithPhase = this.embedPhaseMetadata(this.preferencesService.getPreferences() || '', phase);
            this.saves.createOrUpdate({
              id: currentSaveId,
              name,
              adventureSlug: slug,
              lastPlayed: now,
              playerCardJson: sanitizedJson,
              preferences: preferencesWithPhase,
              synopsis: this.synopsisService.getSynopsis() || '',
              adventureSummary: this.campaignSummary(),
              messages: this.messages.map(m => ({ role: m.role, content: m.content }))
            }).subscribe({
              next: () => {},
              error: (err) => console.error('[INVENTORY_DEBUG] Failed to update save:', err)
            });
          }
        } else {
          console.warn('[INVENTORY_DEBUG] Session storage has invalid player card, cannot restore');
        }
      } catch (e) {
        console.error('[INVENTORY_DEBUG] Failed to parse session player card:', e);
      }
    } else {
      console.warn('[INVENTORY_DEBUG] No valid player card in session storage');
    }
  }
  /**
   * If incoming snapshot lacks relational content (loot/spells), preserve local HERO content.
   */
  private mergeWithLocalIfThin(incoming: any): any {
    try {
      const current = this.playerCard();
      if (!incoming || typeof incoming !== 'object') return incoming;
      const out: any = { ...incoming };
      const incomingLoot = Array.isArray(incoming.loot) ? incoming.loot : [];
      const incomingSpells = Array.isArray(incoming.spells) ? incoming.spells : [];
      const currentLoot = Array.isArray((current as any)?.loot) ? (current as any).loot : [];
      const currentSpells = Array.isArray((current as any)?.spells) ? (current as any).spells : [];
      // Preserve HERO.loot if snapshot has none
      if (incomingLoot.length === 0 && currentLoot.length > 0) {
        out.loot = currentLoot;
      }
      // Preserve HERO.spells if snapshot has none
      if (incomingSpells.length === 0 && currentSpells.length > 0) {
        out.spells = currentSpells;
      }
      return out;
    } catch {
      return incoming;
    }
  }

  private startProgressPolling(jobId: string): void {
    if (this.progressPollSub) return;
    this.progressPollSub = interval(1000)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        switchMap(() => this.chatService.getChatProgress()),
        catchError(() => of(null))
      )
      .subscribe(resp => this.handleProgressResponse(resp));
  }

  private handleProgressResponse(resp: ChatProgressResponse | null): void {
    if (!resp || !this.currentJobId) {
      return;
    }
    if (resp.jobId && resp.jobId !== this.currentJobId) {
      return;
    }
    if (resp.stage && resp.stage !== this.chainProgressStage()) {
      this.chainProgressStage.set(resp.stage as any);
      if (resp.stage === 'itemcreator') {
        this.startWatchdog('itemcreator');
      } else if (resp.stage === 'editor') {
        this.startWatchdog('editor');
      }
    }
    if (resp.result) {
      this.applyProgressResult(resp.result);
    }
    if (resp.done) {
      if (resp.error) {
        this.chainError.set(resp.error);
      }
      this.finishChain(resp.error);
    }
  }

  private applyProgressResult(result: AssistantPayload): void {
    try {
      const signature = JSON.stringify(result);
      if (signature === this.lastProgressResultSignature) {
        return;
      }
      this.lastProgressResultSignature = signature;
    } catch {
      this.lastProgressResultSignature = null;
    }
    const syntheticTurn: ChatTurnResponse = {
      raw: { role: 'assistant', content: result.message ?? '' },
      payload: result
    };
    this.handleAssistantTurn(syntheticTurn, { pushMessage: false, skipStateUpdate: true });
  }

  private finishChain(error?: string | null, preserveSnapshot = false): void {
    this.stopProgressPolling();
    this.clearWatchdog();
    this.lastProgressResultSignature = null;
    this.isChainInFlight.set(false);
    this.chainProgressStage.set(null);
    this.currentJobId = null;
    if (error && error !== 'cancelled' && error !== 'retrying') {
      this.messageService.add({ severity: 'warn', summary: 'Chain incomplete', detail: error });
    }
    if (!preserveSnapshot) {
      this.lastUserRequestSnapshot = null;
    }
    if (!error || error === 'cancelled' || error === 'retrying') {
      this.chainError.set(null);
    }
  }

  private shouldCancelForNavigation(evt: NavigationStart): boolean {
    if (!this.currentJobId || !evt?.url) {
      return false;
    }
    const leavingChat = !evt.url.startsWith(`/${RouteNames.campaign}`) && !evt.url.startsWith('/session-zero');
    return leavingChat && this.isChainInFlight();
  }

  private stopProgressPolling(): void {
    if (this.progressPollSub) {
      try { this.progressPollSub.unsubscribe(); } catch {}
      this.progressPollSub = null;
    }
  }

  // --- WebSocket Integration ---

  private setupWebSocketSubscriptions(): void {
    // Editor result - apply immediately when editor finishes
    this.wsService.editorResult$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ jobId, data }) => {
        if (this.currentJobId && jobId !== this.currentJobId) {
          console.debug('[WS] Ignoring editorResult for different job:', jobId);
          return;
        }
        console.log('[WS] Received editorResult for job:', jobId);
        this.applyWebSocketResult(data, 'editor');
      });

    // Creator result - merge badges with existing editor badges
    this.wsService.creatorResult$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ jobId, data }) => {
        if (this.currentJobId && jobId !== this.currentJobId) {
          console.debug('[WS] Ignoring creatorResult for different job:', jobId);
          return;
        }
        console.log('[WS] Received creatorResult for job:', jobId);
        this.applyWebSocketResult(data, 'creator');
      });

    // Stage failed - show retry dialog
    this.wsService.stageFailed$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((event) => {
        if (this.currentJobId && event.jobId !== this.currentJobId) {
          return;
        }
        console.warn('[WS] Stage failed:', event.stage, event.error);
        this.handleWebSocketStageFailed(event);
      });

    // Job cancelled
    this.wsService.jobCancelled$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((jobId) => {
        if (this.currentJobId && jobId !== this.currentJobId) {
          return;
        }
        console.log('[WS] Job cancelled:', jobId);
        this.finishChain('cancelled');
      });

    // --- Multiplayer notifications ---

    // Player joined
    this.wsService.playerJoined$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((event) => {
        if (this.multiplayerState.isMultiplayer()) {
          this.messageService.add({
            severity: 'info',
            summary: 'Player Joined',
            detail: `${event.playerName}${event.characterName ? ` (${event.characterName})` : ''} joined the game`,
            life: 4000
          });
        }
      });

    // Player left
    this.wsService.playerLeft$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((event) => {
        if (this.multiplayerState.isMultiplayer()) {
          this.messageService.add({
            severity: 'warn',
            summary: 'Player Left',
            detail: `${event.playerName} left the game`,
            life: 4000
          });
        }
      });

    // Host disconnected
    this.wsService.hostDisconnected$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((event) => {
        if (this.multiplayerState.isMultiplayer() && !this.multiplayerState.isHost()) {
          this.messageService.add({
            severity: 'warn',
            summary: 'Host Disconnected',
            detail: `${event.playerName} (host) has disconnected. Waiting for reconnection...`,
            life: 6000
          });
        }
      });

    // Host reconnected
    this.wsService.hostReconnected$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((event) => {
        if (this.multiplayerState.isMultiplayer() && !this.multiplayerState.isHost()) {
          this.messageService.add({
            severity: 'success',
            summary: 'Host Reconnected',
            detail: `${event.playerName} (host) is back online`,
            life: 4000
          });
        }
      });

    // Player disconnected
    this.wsService.playerDisconnected$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((event) => {
        if (this.multiplayerState.isMultiplayer()) {
          this.messageService.add({
            severity: 'info',
            summary: 'Player Disconnected',
            detail: `${event.playerName} lost connection`,
            life: 4000
          });
        }
      });

    // Player reconnected
    this.wsService.playerReconnected$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((event) => {
        if (this.multiplayerState.isMultiplayer()) {
          this.messageService.add({
            severity: 'success',
            summary: 'Player Reconnected',
            detail: `${event.playerName} is back online`,
            life: 4000
          });
        }
      });

    // WebSocket reconnection status
    this.wsService.reconnecting$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((reconnecting) => {
        this.wsReconnecting.set(reconnecting);
      });

    this.wsService.reconnectAttempt$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((attempt) => {
        this.wsReconnectAttempt.set(attempt);
      });

    // WebSocket error
    this.wsService.error$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((error) => {
        if (error) {
          this.messageService.add({
            severity: 'error',
            summary: 'Connection Error',
            detail: error,
            life: 8000
          });
        }
      });
  }

  /**
   * Apply result from WebSocket (editor or creator).
   * Merges badges when receiving creator result after editor.
   */
  private applyWebSocketResult(result: AssistantPayload, source: 'editor' | 'creator'): void {
    // Get existing attachments from last assistant message - DEEP CLONE to avoid mutation
    const lastMsg = this.messages[this.messages.length - 1];
    const existingChanges = (lastMsg?.role === 'assistant' && lastMsg.attachments?.changes)
      ? JSON.parse(JSON.stringify(lastMsg.attachments.changes))
      : null;

    console.log(`[WS] applyWebSocketResult source=${source}, existingChanges=`, existingChanges);

    // Create synthetic turn for processing
    const syntheticTurn: ChatTurnResponse = {
      raw: { role: 'assistant', content: result.message ?? '' },
      payload: result
    };

    // Apply the result (this updates player card and creates new attachments)
    this.handleAssistantTurn(syntheticTurn, { pushMessage: false, skipStateUpdate: true });

    const newChanges = lastMsg?.attachments?.changes;
    console.log(`[WS] After handleAssistantTurn, newChanges=`, newChanges);

    // If this is creator result, merge badges with existing editor badges
    if (source === 'creator' && existingChanges && newChanges) {
      const merged = this.mergeAttachmentChanges(existingChanges, newChanges);
      console.log(`[WS] Merged changes=`, merged);
      lastMsg.attachments!.changes = merged;
    }

    // Update stage display
    if (source === 'editor') {
      this.chainProgressStage.set('itemcreator');
      this.clearWatchdog();
      this.startWatchdog('itemcreator');
    } else if (source === 'creator') {
      // Creator done means chain is complete
      this.finishChain(null);
    }
  }

  /**
   * Merge attachment changes: append new changes and deduplicate by (kind, op, name).
   */
  private mergeAttachmentChanges(
    existing: Array<{ kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; count?: number; oldQty?: number; newQty?: number }>,
    incoming: Array<{ kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; count?: number; oldQty?: number; newQty?: number }>
  ): Array<{ kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; count?: number; oldQty?: number; newQty?: number }> {
    const key = (c: { kind: string; op: string; name: string }) => `${c.kind}__${c.op}__${c.name.toLowerCase()}`;
    const map = new Map<string, { kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; count: number; oldQty?: number; newQty?: number }>();

    // Add existing changes
    for (const c of existing) {
      const k = key(c);
      map.set(k, { ...c, count: c.count ?? 1 });
    }

    // Merge incoming changes (add counts if duplicate)
    for (const c of incoming) {
      const k = key(c);
      const prev = map.get(k);
      if (prev) {
        prev.count += (c.count ?? 1);
      } else {
        map.set(k, { ...c, count: c.count ?? 1 });
      }
    }

    return Array.from(map.values());
  }

  /**
   * Handle stage failure from WebSocket - show retry dialog.
   */
  private handleWebSocketStageFailed(event: StageFailedEvent): void {
    this.clearWatchdog();
    
    const isCreator = event.stage === 'creator';
    const stageLabel = isCreator ? 'Forging items' : 'Editing character sheet';
    
    this.chainError.set(`${stageLabel} failed: ${event.error}`);
    
    this.confirmationService.confirm({
      key: 'deleteMessageDialog',
      header: isCreator ? 'Item creation failed' : 'Editor failed',
      message: `${stageLabel} encountered an error. ${event.canRetry && isCreator ? 'Would you like to retry just item creation, or retry the whole message?' : 'Would you like to retry?'}`,
      acceptLabel: event.canRetry && isCreator ? 'Retry Items' : 'Retry All',
      rejectLabel: 'Cancel',
      accept: () => {
        if (event.canRetry && isCreator) {
          // Retry just creator via WebSocket
          this.wsService.retryStage(event.jobId, 'creator');
          this.chainError.set(null);
          this.startWatchdog('itemcreator');
        } else {
          // Retry entire message
          this.retryCurrentChain();
        }
      },
      reject: () => this.cancelCurrentChain()
    });
  }
}

