import { Component, inject, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { RouteNames } from '../../shared/const/route-names';
import { PlayerPreferencesService } from '../../services/player-preferences.service';
import { PhaseTrackerService } from '../../services/phase-tracker.service';
import { SavedGamesService } from '../../services/saved-games.service';
import { SessionStorageService } from '../../services/session-storage.service';
import { sessionStorageKeys } from '../../shared/const/session-storage-keys';
import { Observable, of, from } from 'rxjs';
import { switchMap } from 'rxjs/operators';
import { RollVisibilityService, RollVisibility, RollVisibilityOption } from '../../services/roll-visibility.service';
import { CampaignBindingService } from '../../services/campaign-binding.service';
import { AdventureSynopsisService } from '../../services/adventure-synopsis.service';

type TriState = 'prefer' | 'okay' | 'avoid';
type Alignment = 'Lawful Good'|'Neutral Good'|'Chaotic Good'|'Lawful Neutral'|'True Neutral'|'Chaotic Neutral'|'Lawful Evil'|'Neutral Evil'|'Chaotic Evil';

@Component({
  selector: 'app-session-zero-quiz',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './session-zero-quiz.component.html',
  styleUrls: ['./session-zero-quiz.component.scss']
})
export class SessionZeroQuizComponent {
  private router = inject(Router);
  private prefs = inject(PlayerPreferencesService);
  private phaseTracker = inject(PhaseTrackerService);
  private savedGames = inject(SavedGamesService);
  private sessionStorageService = inject(SessionStorageService);
  private rollVisibilityService = inject(RollVisibilityService);
  private campaignBindingService = inject(CampaignBindingService);
  private synopsisService = inject(AdventureSynopsisService);
  private forceNewCampaignOnSubmit = false;

  // Budget sliders (must sum to 10)
  combat: WritableSignal<number> = signal(3);
  exploration: WritableSignal<number> = signal(3);
  social: WritableSignal<number> = signal(4);

  // Tone sliders 1..10
  seriousToLight: WritableSignal<number> = signal(5);
  grittyToHigh: WritableSignal<number> = signal(5);
  mysteryToAction: WritableSignal<number> = signal(5);

  // Content preferences tri-state
  readonly themes: string[] = [
    'Violence','Gore','Romance','Coercion/Mind Control','Drug/Alcohol Use','Slavery','Discrimination','Body Horror','Religion','Politics'
  ];
  content: WritableSignal<Record<string, TriState>> = signal({});
  customTheme: WritableSignal<string> = signal('');
  customState: WritableSignal<TriState> = signal<TriState>('okay');

  // Alignment
  alignment: WritableSignal<Alignment> = signal('True Neutral');
  skippedAlignment: WritableSignal<boolean> = signal(false);
  alignmentAnswers: WritableSignal<number[]> = signal([0,0,0,0,0, 0,0,0,0,0]);
  private readonly ETHICS_INDICES: number[] = [0, 2, 4, 5, 7]; // Lawful(-1) <-> Chaotic(+1)
  private readonly MORAL_INDICES: number[] = [1, 3, 6, 8, 9]; // Good(-1) <-> Evil(+1)

  // Difficulty 1..4 → Very Easy, Medium, Hard, Super Brutal
  difficulty: WritableSignal<number> = signal(2);

  // Roll visibility settings
  rollVisibilityOptions: RollVisibilityOption[] = this.rollVisibilityService.options;
  rollVisibility: WritableSignal<RollVisibility> = signal(this.rollVisibilityService.getVisibility());

  setRollVisibility(value: RollVisibility): void {
    this.rollVisibility.set(value);
    this.rollVisibilityService.setVisibility(value);
  }

  getRollVisibilityDescription(): string {
    const current = this.rollVisibility();
    const option = this.rollVisibilityOptions.find(o => o.value === current);
    return option?.description || '';
  }

  ngOnInit(): void {
    const init: Record<string, TriState> = {};
    for (const t of this.themes) init[t] = 'okay';
    this.content.set(init);
    this.phaseTracker.setPhase('quiz');
  }

  pointsRemaining(): number {
    return 10 - (this.combat() + this.exploration() + this.social());
  }

  private coerceInt(n: any): number {
    const v = Math.round(Number(n));
    return Number.isFinite(v) ? v : 0;
  }

  // Adjust other sliders to keep total at exactly 10; move the nearest, and clamp if needed
  onBudgetChange(changed: 'combat'|'exploration'|'social', value: number): void {
    const v = Math.max(0, Math.min(10, this.coerceInt(value)));

    // Current values
    let c = this.combat();
    let e = this.exploration();
    let s = this.social();

    // Apply changed value
    if (changed === 'combat') c = v;
    if (changed === 'exploration') e = v;
    if (changed === 'social') s = v;

    const sum = c + e + s;

    const order: Array<{ key: 'combat'|'exploration'|'social'; dist: number }>= [];
    const valOf = (k: 'combat'|'exploration'|'social') => (k==='combat'?c:(k==='exploration'?e:s));
    if (changed !== 'combat') order.push({ key: 'combat', dist: Math.abs(valOf('combat') - v) });
    if (changed !== 'exploration') order.push({ key: 'exploration', dist: Math.abs(valOf('exploration') - v) });
    if (changed !== 'social') order.push({ key: 'social', dist: Math.abs(valOf('social') - v) });
    order.sort((a,b) => a.dist - b.dist);

    const reduceKey = (k: 'combat'|'exploration'|'social', need: number) => {
      if (need <= 0) return 0;
      if (k==='combat') { const take = Math.min(need, c); c -= take; return take; }
      if (k==='exploration') { const take = Math.min(need, e); e -= take; return take; }
      if (k==='social') { const take = Math.min(need, s); s -= take; return take; }
      return 0;
    };
    const increaseKey = (k: 'combat'|'exploration'|'social', need: number) => {
      if (need <= 0) return 0;
      if (k==='combat') { const cap = 10 - c; const add = Math.min(need, cap); c += add; return add; }
      if (k==='exploration') { const cap = 10 - e; const add = Math.min(need, cap); e += add; return add; }
      if (k==='social') { const cap = 10 - s; const add = Math.min(need, cap); s += add; return add; }
      return 0;
    };

    if (sum > 10) {
      let need = sum - 10;
      for (const o of order) {
        if (need <= 0) break;
        need -= reduceKey(o.key, need);
      }
      if (need > 0) {
        // Reduce the changed slider as a last resort
        if (changed==='combat') { const take = Math.min(need, c); c -= take; }
        if (changed==='exploration') { const take = Math.min(need, e); e -= take; }
        if (changed==='social') { const take = Math.min(need, s); s -= take; }
      }
    } else if (sum < 10) {
      let need = 10 - sum;
      for (const o of order) {
        if (need <= 0) break;
        need -= increaseKey(o.key, need);
      }
      if (need > 0) {
        // Increase the changed slider as a last resort
        if (changed==='combat') { const add = Math.min(need, 10 - c); c += add; }
        if (changed==='exploration') { const add = Math.min(need, 10 - e); e += add; }
        if (changed==='social') { const add = Math.min(need, 10 - s); s += add; }
      }
    }

    // Commit final values
    this.combat.set(c); this.exploration.set(e); this.social.set(s);
  }

  resetBudget(): void {
    this.combat.set(3); this.exploration.set(3); this.social.set(4);
  }
  randomizeBudget(): void {
    // Generate 3 non-negative integers summing to 10
    const a = Math.floor(Math.random()*11);
    const b = Math.floor(Math.random()*(11 - a));
    const c = 10 - a - b;
    // Bias toward starting point around 3-3-4 by swapping to nearest
    const vals = [a,b,c];
    this.combat.set(vals[0]); this.exploration.set(vals[1]); this.social.set(vals[2]);
  }

  setContent(key: string, state: TriState): void {
    const next = { ...(this.content() || {}) } as Record<string, TriState>;
    next[key] = state;
    this.content.set(next);
  }

  setTone(kind: 'seriousToLight'|'grittyToHigh'|'mysteryToAction', value: number): void {
    const v = Math.max(1, Math.min(10, this.coerceInt(value)));
    if (kind==='seriousToLight') this.seriousToLight.set(v);
    if (kind==='grittyToHigh') this.grittyToHigh.set(v);
    if (kind==='mysteryToAction') this.mysteryToAction.set(v);
  }

  setCustomTheme(value: string): void { this.customTheme.set(value ?? ''); }

  setDifficulty(value: number): void {
    const v = Math.max(1, Math.min(4, this.coerceInt(value)));
    this.difficulty.set(v);
  }

  setAlignmentManual(value: string): void {
    const allowed: Alignment[] = ['Lawful Good','Neutral Good','Chaotic Good','Lawful Neutral','True Neutral','Chaotic Neutral','Lawful Evil','Neutral Evil','Chaotic Evil'];
    const v = (value || '').trim() as Alignment;
    if (allowed.includes(v)) {
      console.log('[SessionZeroQuiz] setAlignmentManual', v);
      this.alignment.set(v);
    }
  }

  setAnswer(index: number, value: number): void {
    const arr = [...this.alignmentAnswers()];
    const coerced = Math.max(-1, Math.min(1, this.coerceInt(value)));
    arr[index] = coerced;
    this.alignmentAnswers.set(arr);
    // Auto-compute if not skipped
    if (!this.skippedAlignment()) {
      const computed = this.computeAlignmentFromAnswers(arr);
      console.log('[SessionZeroQuiz] setAnswer', { index, raw: value, coerced, arr, computed });
      this.alignment.set(computed);
    }
  }

  // Alignment quiz calculation across 10 questions: 5 ethics (law/chaos) and 5 moral (good/evil)
  computeAlignmentFromAnswers(answers: number[]): Alignment {
    // answers values: -1, 0, +1
    const sumBy = (idx: number[]) => idx.reduce((acc, i) => acc + (answers[i] || 0), 0);
    const eAxis = sumBy(this.ETHICS_INDICES); // lawful vs chaotic
    const mAxis = sumBy(this.MORAL_INDICES);  // good vs evil
    const ethics = eAxis > 1 ? 'Chaotic' : (eAxis < -1 ? 'Lawful' : 'Neutral');
    const moral = mAxis > 1 ? 'Evil' : (mAxis < -1 ? 'Good' : 'Neutral');
    const out = `${ethics} ${moral}`;
    const normalized = out === 'Neutral Neutral' ? 'True Neutral' : out;
    console.log('[SessionZeroQuiz] computeAlignment', { answers, eAxis, mAxis, ethics, moral, normalized });
    return normalized as Alignment;
  }

  // Build preferences block and save, then navigate
  submitQuiz(): void {
    const block = this.buildPreferencesBlock();
    const current = this.prefs.getPreferences() || '';
    const updated = this.replaceOrAppendBlock(current, block);
    this.prefs.setPreferences(updated);
    try { sessionStorage.setItem('SESSION0_QUIZ_BLOCK', block); } catch {}
    console.log('[SessionZeroQuiz] submitQuiz triggered');
    this.persistQuizAndNavigate(block);
  }

  skipAll(): void {
    // Save minimal block with defaults
    const block = this.buildPreferencesBlock(true);
    const current = this.prefs.getPreferences() || '';
    const updated = this.replaceOrAppendBlock(current, block);
    this.prefs.setPreferences(updated);
    try { sessionStorage.setItem('SESSION0_QUIZ_BLOCK', block); } catch {}
    this.persistQuizAndNavigate(block);
  }

  /**
   * Persist quiz preferences to backend.
   * Uses backend-authoritative CampaignBindingService to determine if we need a new campaign.
   * 
   * Logic:
   * - If CampaignBindingService has no binding for this session → create new campaign (id: '')
   * - If CampaignBindingService has a binding → update existing campaign
   */
  private persistQuizToBackend(block: string): Observable<any> {
    const slug = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.ADVENTURE_SLUG) || '';
    const sessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
    
    console.log('[SessionZeroQuiz] persistQuizToBackend starting - sessionId from storage:', sessionId);
    
    if (!sessionId) {
      console.warn('[SessionZeroQuiz] No session ID available');
      return of(null);
    }

    // Use CampaignBindingService to determine if campaign exists (backend-authoritative)
    return from(this.campaignBindingService.resolveCampaignBinding(sessionId)).pipe(
      switchMap(binding => {
        const embedded = this.embedPhaseMetadata(block, 'session0');
        const now = Date.now();
        
        // If no binding exists, this is a new campaign
        const isNewCampaign = !binding;
        const campaignId = binding?.campaignId || '';
        
        if (isNewCampaign) {
          // Clear active save ID to ensure new campaign creation
          try { this.savedGames.setActiveSaveId(null); } catch {}
          this.campaignBindingService.clearBinding();
        }
        
        console.log('[SessionZeroQuiz] Persist payload decision (backend-authoritative)', {
          sessionId,
          existingCampaignId: campaignId,
          isNewCampaign,
          method: 'CampaignBindingService'
        });
        
        this.forceNewCampaignOnSubmit = isNewCampaign;
        const heroSnapshot = this.getStoredHeroSnapshot();
        const idForPayload = isNewCampaign ? '' : campaignId;
        
        // Include synopsis for custom scripts (it's already set in AdventureSynopsisService)
        const currentSynopsis = this.synopsisService.getSynopsis();
        console.log('[SYNOPSIS_TRACE] 9️⃣ SessionZeroQuiz - getSynopsis() returned length:', currentSynopsis?.length ?? 0);
        console.log('[SYNOPSIS_TRACE] 9️⃣ SessionZeroQuiz - synopsis preview:', currentSynopsis?.substring(0, 100) ?? 'EMPTY');
        console.log('[SessionZeroQuiz] Including synopsis in payload, len:', currentSynopsis?.length ?? 0);
        
        const payload = {
          id: idForPayload,
          sessionId: sessionId,  // CRITICAL: Include session ID so backend creates NEW campaign for this session
          name: this.buildPendingSaveName(slug),
          adventureSlug: slug,
          createdAt: now,
          lastPlayed: now,
          preferences: embedded,
          synopsis: currentSynopsis,  // Include synopsis for custom scripts
          playerCardJson: heroSnapshot,
          messages: []
        };
        
        console.log('[SessionZeroQuiz] persistQuizToBackend payload', { ...payload, sessionId, isNewCampaign });
        return this.savedGames.createOrUpdate(payload);
      })
    );
  }

  private persistQuizAndNavigate(block: string): void {
    console.log('[SessionZeroQuiz] persistQuizAndNavigate start');
    this.persistQuizToBackend(block).subscribe({
      next: (save) => {
        console.log('[SessionZeroQuiz] persistQuizAndNavigate success', { save });
        this.handleQuizPersistResult(save);
      },
      error: (err) => {
        console.warn('[SessionZeroQuiz] Failed to persist preferences', err);
        this.handleQuizPersistResult(null);
      }
    });
  }

  private handleQuizPersistResult(save: any): void {
    console.log('[SessionZeroQuiz] handleQuizPersistResult', { save, forcedNew: this.forceNewCampaignOnSubmit });
    const wasNewCampaign = this.forceNewCampaignOnSubmit;
    this.forceNewCampaignOnSubmit = false;
    this.phaseTracker.setPhase('session0');
    const campaignId = this.extractCampaignId(save);
    
    if (campaignId) {
      // IMPORTANT: For new campaigns, prefer the session ID we sent over what backend returns.
      // This prevents the bug where backend returns an old campaign with its old session ID.
      const currentSessionId = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || undefined;
      const responseSessionId = save?.sessionId ? String(save.sessionId) : undefined;
      
      // Use current session ID for new campaigns, or response session ID for existing campaigns
      const sessionId = wasNewCampaign ? (currentSessionId || responseSessionId) : (responseSessionId || currentSessionId);
      
      console.log('[SessionZeroQuiz] Syncing route and updating CampaignBindingService', { 
        campaignId, 
        sessionId, 
        wasNewCampaign,
        currentSessionId,
        responseSessionId
      });
      
      // Sanity check: if backend returned a different session ID for a NEW campaign, log a warning
      if (wasNewCampaign && responseSessionId && currentSessionId && responseSessionId !== currentSessionId) {
        console.warn('[SessionZeroQuiz] ⚠️ Backend returned different sessionId than what we sent!', {
          sent: currentSessionId,
          returned: responseSessionId,
          campaignId
        });
      }
      
      // Update SavedGamesService (for backward compatibility)
      this.savedGames.syncFromRoute(campaignId, sessionId);
      
      // Update CampaignBindingService (backend-authoritative)
      if (sessionId) {
        this.campaignBindingService.setBinding({
          campaignId,
          sessionId,
          adventureSlug: save?.adventureSlug
        });
      }
      
      this.navigateToSessionZeroRoute(campaignId);
    } else {
      this.navigateToSessionZeroRoute();
    }
  }

  private extractCampaignId(save: any): string | null {
    if (!save) return null;
    if (save?.id) {
      return String(save.id);
    }
    if (!save) return null;
    const raw = save.id ?? save.campaignId;
    return raw ? String(raw) : null;
  }

  private navigateToSessionZeroRoute(campaignId?: string | null): void {
    if (campaignId) {
      console.log('[SessionZeroQuiz] Navigating to session-zero/play route with id', campaignId);
      void this.router.navigate(['/session-zero/play', campaignId]);
      return;
    }
    console.log('[SessionZeroQuiz] Navigating to legacy session-zero/chat route');
    void this.router.navigate([RouteNames.sessionZeroChat]);
  }

  private buildPendingSaveName(slug: string): string {
    const dt = new Date();
    const stamp = `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`;
    return `${slug || 'Adventure'} — Session 0 Setup — ${stamp}`;
  }

  private embedPhaseMetadata(text: string, phase: 'create'|'quiz'|'session0'|'play'): string {
    const marker = `<!--phase:${phase}-->`;
    const withoutMarker = (text || '').replace(/<!--phase:(create|quiz|session0|play)-->\s*/i, '').trimStart();
    return withoutMarker ? `${marker}\n${withoutMarker}` : marker;
  }

  private buildPreferencesBlock(skip: boolean = false): string {
    const toPct = (v: number) => Math.round((v / 10) * 100);
    const focus = `The game should be about ${toPct(this.combat())}% combat, ${toPct(this.exploration())}% exploration, ${toPct(this.social())}% social.`;

    const toneChoice = (value: number, left: string, right: string): string => {
      const v = Math.max(1, Math.min(10, value));
      if (v === 5) return '';
      if (v <= 5) return (v === 1 ? `very ${left}` : `${left}`);
      return (v === 10 ? `very ${right}` : `${right}`);
    };
    const toneParts = [
      toneChoice(this.seriousToLight(), 'Serious', 'Lighthearted'),
      toneChoice(this.grittyToHigh(), 'Gritty Realism', 'High Fantasy'),
      toneChoice(this.mysteryToAction(), 'Mystery/Intrigue', 'Action/Adventure')
    ].filter(Boolean);
    const tone = toneParts.length ? `My adventure tone preferences: ${toneParts.join('; ')}.` : '';
    const contentPairs: string[] = [];
    const entries = this.content();
    for (const k of this.themes) {
      const state = (entries?.[k] || 'okay') as TriState;
      if (state === 'okay') continue;
      if (state === 'prefer') contentPairs.push(`Prefer ${k}`);
      else if (state === 'avoid') contentPairs.push(`Avoid ${k}`);
    }
    const custom = (this.customTheme() || '').trim();
    if (custom) {
      const cs = this.customState();
      if (cs !== 'okay') contentPairs.push(`${cs === 'prefer' ? 'Prefer' : 'Avoid'} ${custom}`);
    }
    const content = contentPairs.length ? `Content preferences: ${contentPairs.join('; ')}.` : '';
    const align = this.skippedAlignment() ? 'True Neutral' : this.alignment();
    const alignLine = `My character is ${align}.`;
    const difficultyLine = `I'd like the adventure difficulty to be ${this.difficultyLabel(this.difficulty())}.`;
    return [
      'Preferences for the tone and generated content:',
      focus,
      tone,
      content,
      alignLine,
      difficultyLine
    ].filter(Boolean).join('\n');
  }

  private replaceOrAppendBlock(current: string, block: string): string {
    const start = 'Preferences for the tone and generated content:';
    const end = '=== End Session 0 Quiz ===';
    if (!current) return block;
    const startIdx = current.indexOf(start);
    const headerExists = current.toLowerCase().includes(start.toLowerCase());
    // If legacy markers exist, replace that block; otherwise replace by the header line when present
    let endIdx = current.indexOf(end);
    if (startIdx < 0) {
      // Try legacy start marker
      const legacyStart = '=== Session 0 Quiz (auto-generated) ===';
      const legacyEnd = '=== End Session 0 Quiz ===';
      const ls = current.indexOf(legacyStart);
      const le = current.indexOf(legacyEnd);
      if (ls >= 0 && le > ls) {
        const before = current.slice(0, ls).trimEnd();
        const after = current.slice(le + legacyEnd.length).trimStart();
        return [before, block, after].filter(Boolean).join('\n\n');
      }
    }
    if (startIdx >= 0) {
      const before = current.slice(0, startIdx).trimEnd();
      const after = endIdx > startIdx ? current.slice(endIdx + end.length).trimStart() : current.slice(startIdx + start.length).trimStart();
      const joined = [before, block, after].filter(Boolean).join('\n\n');
      return joined;
    }
    if (headerExists) {
      return current;
    }
    return (current + (current.endsWith('\n') ? '' : '\n') + '\n' + block).slice(0, 30000);
  }

  private difficultyLabel(v: number): string {
    switch (v) {
      case 1: return 'very easy';
      case 2: return 'medium';
      case 3: return 'hard';
      default: return 'super brutal';
    }
  }

  private getStoredHeroSnapshot(): string {
    try {
      const raw = this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO);
      if (raw && raw.trim().length > 0) {
        console.log('[SessionZeroQuiz] Loaded hero snapshot from storage', { length: raw.length });
        return raw;
      }
    } catch {}
    console.warn('[SessionZeroQuiz] HERO snapshot missing, defaulting to empty object');
    return '{}';
  }

  /**
   * @deprecated Use CampaignBindingService instead.
   * NEW_CAMPAIGN_CONTEXT is no longer needed - CampaignBindingService determines
   * if a campaign exists for the session (backend-authoritative).
   */
  private getNewCampaignContext(): { sessionId?: string; adventureSlug?: string } | null {
    // No longer used - keeping for backward compatibility during migration
    return null;
  }

  /**
   * @deprecated No longer needed - CampaignBindingService manages campaign state.
   */
  private clearNewCampaignContext(): void {
    // Clean up legacy storage if present
    try {
      this.sessionStorageService.removeItem(sessionStorageKeys.NEW_CAMPAIGN_CONTEXT);
    } catch {}
  }
}


