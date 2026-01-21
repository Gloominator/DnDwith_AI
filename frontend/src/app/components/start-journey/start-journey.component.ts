import { Component, inject, Signal, signal, WritableSignal, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ButtonDirective } from 'primeng/button';
import { Router } from '@angular/router';
import { RouteNames } from '../../shared/const/route-names';
import { SavedGamesService, SavedGame } from '../../services/saved-games.service';
import { AdventureSynopsisService } from '../../services/adventure-synopsis.service';
import { HttpClient } from '@angular/common/http';
import { SessionStorageService } from '../../services/session-storage.service';
import { sessionStorageKeys } from '../../shared/const/session-storage-keys';
import { PlayerPreferencesService } from '../../services/player-preferences.service';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { SessionIdService } from '../../services/session-id.service';
import { CampaignBindingService } from '../../services/campaign-binding.service';
import { PlayerNotesService } from '../../services/player-notes.service';
import { PlayerStoryNotesService } from '../../services/player-story-notes.service';
import { ChatHistoryService } from '../../services/chat-history.service';
import { CustomScriptsService, CustomScript } from '../../services/custom-scripts.service';

type NewCampaignContext = {
  sessionId: string;
  adventureSlug: string;
  createdAt: number;
};

@Component({
  selector: 'start-journey',
  imports: [
    CommonModule,
    ButtonDirective
  ],
  templateUrl: './start-journey.component.html',
  standalone: true,
})
export class StartJourneyComponent implements OnInit {
  private readonly router: Router = inject(Router);
  private readonly savedGames = inject(SavedGamesService);
  private readonly synopsis = inject(AdventureSynopsisService);
  private readonly http = inject(HttpClient);
  private readonly session = inject(SessionStorageService);
  private readonly prefs = inject(PlayerPreferencesService);
  private readonly playerState = inject(PlayerCardStateService);
  private readonly sessionIdService = inject(SessionIdService);
  private readonly campaignBindingService = inject(CampaignBindingService);
  private readonly playerNotes = inject(PlayerNotesService);
  private readonly storyNotes = inject(PlayerStoryNotesService);
  private readonly chatHistory = inject(ChatHistoryService);
  private readonly customScriptsService = inject(CustomScriptsService);
  private readonly defaultCharacterName = 'nameless wanderer';

  // UI state: 'saves' (Saved games) | 'new' (Choose premade)
  private readonly viewState: WritableSignal<'saves' | 'new'> = signal<'saves' | 'new'>('saves');
  loading: WritableSignal<boolean> = signal(false);

  // Saved games stream
  savedGamesList: Signal<SavedGame[]> = this.savedGames.list$();

  // Premade list (single for now)
  premades: { slug: string; title?: string; blurb: string }[] = [
    { slug: 'Wizard of Oz', title: 'Wizard of Oz', blurb: 'Follow the Yellow Brick Road into a wondrous land and uncover its mysteries.' }
  ];

  // Custom scripts (user-created adventure scripts) - from CustomScriptsService
  customScripts: Signal<CustomScript[]> = this.customScriptsService.list$();

  // View helpers
  showingSaves(): boolean { return this.viewState() === 'saves'; }
  showingNew(): boolean { return this.viewState() === 'new'; }
  hasCustomScripts(): boolean { return this.customScripts().length > 0; }

  // Saved list display helpers
  private premadeBySlug(slug?: string | null): { slug: string; title?: string; blurb: string } | null {
    if (!slug) return null;
    // Check premades first
    const premade = this.premades.find(p => (p.slug || '').toLowerCase() === String(slug).toLowerCase());
    if (premade) return premade;
    // Also check custom scripts
    const custom = this.customScripts().find(c => (c.slug || '').toLowerCase() === String(slug).toLowerCase());
    if (custom) return { slug: custom.slug, title: custom.title, blurb: custom.blurb };
    return null;
  }

  adventureTitle(g: SavedGame): string {
    const pm = this.premadeBySlug((g as any).adventureSlug);
    // Prefer explicit title from premade; fallback to slug; then legacy name
    return (pm?.title || (g as any).adventureSlug || g.name || 'Adventure').toString();
  }

  adventureBlurb(g: SavedGame): string {
    const slug = (g as any).adventureSlug;
    if (!slug) return '';
    // Only show blurb for premade adventures, not custom scripts
    const premade = this.premades.find(p => (p.slug || '').toLowerCase() === String(slug).toLowerCase());
    return premade?.blurb || '';
  }

  displayTitle(g: SavedGame): string {
    const title = this.adventureTitle(g);
    const phase = this.getPhase(g);
    if (phase === 'create' || phase === 'quiz') {
      return `${title} - Unfinished Character Creation`;
    }
    const hero = this.heroName(g);
    if (phase === 'session0') {
      return `${title} - ${hero} (session 0)`;
    }
    if (phase === 'play') {
      return `${title} - ${hero}`;
    }
    return `${title} - ${hero} (phase unknown)`;
  }

  gameStateLabel(g: SavedGame): string {
    const phase = this.getPhase(g);
    if (phase === 'create' || phase === 'quiz') {
      return 'Unfinished character creation';
    }
    const hero = this.heroName(g);
    if (phase === 'session0') {
      return `${hero} in session 0 phase`;
    }
    if (phase === 'play') {
      return `${hero} in campaign phase`;
    }
    return `${hero} in phase unknown`;
  }

  private heroName(g: SavedGame): string {
    const named = typeof (g as any)?.characterName === 'string' ? ((g as any).characterName as string).trim() : '';
    if (named) {
      return named;
    }
    const legacy = this.extractNameFromCampaignTitle(g?.name);
    if (legacy) {
      return legacy;
    }
    return this.defaultCharacterName;
  }

  private extractNameFromCampaignTitle(name?: string | null): string | null {
    if (!name || typeof name !== 'string') {
      return null;
    }
    const separators = ['—', '–', '-'];
    for (const sep of separators) {
      if (!name.includes(sep)) {
        continue;
      }
      const parts = name.split(sep).map(part => part.trim()).filter(Boolean);
      if (parts.length >= 2) {
        return parts[1];
      }
    }
    return null;
  }

  private getPhase(g: SavedGame): string | null {
    const phase = (g as any)?.phase;
    if (phase === 'create' || phase === 'quiz' || phase === 'session0' || phase === 'play') {
      return phase;
    }
    return null;
  }

  ngOnInit(): void {
    // Ensure a session id exists on the start screen to avoid backend calls with sessionId=null
    // Uses backend-authoritative session ID service
    this.sessionIdService.ensureSessionId()
      .then(sessionId => console.log('[StartJourney] Session ID ensured:', sessionId))
      .catch(err => console.warn('[StartJourney] Failed to ensure session ID:', err));

    // Refresh list when landing on this screen
    try { this.savedGames.refresh(); } catch {}
    
    // Refresh custom scripts from backend (if available)
    try { this.customScriptsService.refresh(); } catch {}
  }
  
  goToNew(): void { this.viewState.set('new'); }
  goBack(): void { this.viewState.set('saves'); }
  
  // Multiplayer navigation
  goToJoinGame(): void {
    void this.router.navigate([RouteNames.joinGame]);
  }
  
  goToMyCharacters(): void {
    void this.router.navigate([RouteNames.myCharacters]);
  }
  
  // Navigate to script creator
  goToCreateScript(): void {
    console.log('[StartJourney] Navigating to script creator');
    void this.router.navigate([RouteNames.createScript]);
  }
  
  // Start a custom script adventure (similar to startPremade)
  async startCustomScript(script: CustomScript): Promise<void> {
    if (this.loading()) return;
    this.loading.set(true);
    
    // Same cleanup as startPremade
    try {
      this.savedGames.setActiveSaveId(null);
      this.playerState.clearSummaryForNewSession();
      this.playerState.clearForNewCampaign();
      this.prefs.clearForNewCampaign();
      this.synopsis.clearForNewCampaign();
      this.playerNotes.clearForNewCampaign();
      this.storyNotes.clearForNewCampaign();
      this.chatHistory.clearForNewCampaign();
      console.log('[StartJourney] Cleared all service states for new custom script campaign');
      
      sessionStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_QUIZ_BLOCK as any);
      sessionStorage.removeItem(sessionStorageKeys.HERO as any);
      sessionStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
      sessionStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      if (typeof localStorage !== 'undefined') {
        localStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.HERO as any);
        localStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
        localStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      }
    } catch (e) { console.error('[StartJourney] Error clearing state for custom script:', e); }

    let newSessionId: string;
    try {
      newSessionId = await this.sessionIdService.createNewSessionId();
      console.log('[StartJourney] Created new session ID for custom script:', newSessionId);
    } catch (err) {
      console.error('[StartJourney] Failed to create session ID:', err);
      this.loading.set(false);
      return;
    }

    try {
      this.session.saveItemToSessionStorage(sessionStorageKeys.ADVENTURE_SLUG, script.slug);
    } catch {}
    
    this.campaignBindingService.clearBinding();
    
    // Use the custom script's synopsis directly
    console.log('[SYNOPSIS_TRACE] 7️⃣ startCustomScript - script object:', { 
      id: script.id, 
      slug: script.slug, 
      title: script.title,
      synopsisLength: script.synopsis?.length ?? 0,
      synopsisPreview: script.synopsis?.substring(0, 100) ?? 'EMPTY'
    });
    console.log('[StartJourney] Setting custom script synopsis, len:', script.synopsis?.length ?? 0);
    this.synopsis.setSynopsis(script.synopsis || '', true);
    const afterSet = this.synopsis.getSynopsis();
    console.log('[SYNOPSIS_TRACE] 8️⃣ After setSynopsis - AdventureSynopsisService now has length:', afterSet?.length ?? 0);
    this.loading.set(false);
    
    // Custom scripts go to character selection (premade section will be empty, but user characters may exist)
    void this.router.navigate([RouteNames.selectCharacter], { queryParams: { adventure: script.slug } });
  }
  
  // Delete a custom script
  deleteCustomScript(script: CustomScript): void {
    const sure = confirm(`Delete custom script "${script.title}"? This cannot be undone.`);
    if (!sure) return;
    
    console.log('[StartJourney] Delete custom script:', script.id);
    this.customScriptsService.delete(script.id).subscribe({
      next: (success) => {
        if (success) {
          console.log('[StartJourney] Custom script deleted successfully');
        }
      },
      error: (err) => console.error('[StartJourney] Failed to delete custom script:', err)
    });
  }

  continueGame(game: SavedGame): void {
    try { this.savedGames.touch(game.id); } catch {}
    try { this.savedGames.syncFromRoute(game.id, game.sessionId); } catch {}
    void this.router.navigate([RouteNames.campaign, game.id]);
  }

  deleteGame(game: SavedGame): void {
    const sure = confirm(`Delete save "${game.name}"? This cannot be undone.`);
    if (!sure) return;
    this.savedGames.delete(game.id).subscribe({
      next: () => {
        const active = this.savedGames.activeSaveId();
        if (active === game.id) {
          this.savedGames.setActiveSaveId(null);
          this.playerState.clearSummaryForNewSession();
        }
        this.savedGames.refresh();
      },
      error: () => this.savedGames.refresh()
    });
  }

  async startPremade(slug: string): Promise<void> {
    if (this.loading()) return;
    this.loading.set(true);
    
    // Begin New Game hygiene: clear any active save and prior run state
    try {
      // Clear active save so no restore happens on chat screen
      this.savedGames.setActiveSaveId(null);
      this.playerState.clearSummaryForNewSession();
      // Clear ALL service states for new campaign (resets in-memory state and hydration flags)
      // This is CRITICAL to prevent data from previous campaigns spilling over
      this.playerState.clearForNewCampaign();
      this.prefs.clearForNewCampaign();
      this.synopsis.clearForNewCampaign();
      this.playerNotes.clearForNewCampaign();
      this.storyNotes.clearForNewCampaign();
      this.chatHistory.clearForNewCampaign();
      console.log('[StartJourney] Cleared all service states for new campaign');
      
      // Clear histories and session 0 quiz block from storage
      sessionStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_QUIZ_BLOCK as any);
      // Clear hero and summary snapshots
      sessionStorage.removeItem(sessionStorageKeys.HERO as any);
      sessionStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
      sessionStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      // Also clear localStorage mirrors if present
      if (typeof localStorage !== 'undefined') {
        localStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.HERO as any);
        localStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
        localStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      }
    } catch (e) { console.error('[StartJourney] Error clearing state for new campaign:', e); }

    // Generate a fresh session ID from backend (backend-authoritative)
    let newSessionId: string;
    try {
      newSessionId = await this.sessionIdService.createNewSessionId();
      console.log('[StartJourney] Created new session ID from backend:', newSessionId);
    } catch (err) {
      console.error('[StartJourney] Failed to create session ID:', err);
      this.loading.set(false);
      return;
    }

    // Store adventure slug
    try {
      this.session.saveItemToSessionStorage(sessionStorageKeys.ADVENTURE_SLUG, slug);
    } catch {}
    
    // Clear campaign binding (new session = no campaign yet, backend-authoritative)
    // CampaignBindingService will return null for this session until a campaign is created
    this.campaignBindingService.clearBinding();
    console.log('[StartJourney] Cleared campaign binding for new session:', newSessionId);

    // Load markdown from assets and set as synopsis, then navigate
    const path = encodeURI(`assets/adventures/${slug}/synopsis.md`);
    this.http.get(path, { responseType: 'text' }).subscribe({
      next: (text: string) => {
        // Set synopsis as initial/pre-campaign data (fromBackend=true skips backend save)
        // Campaign doesn't exist yet, so we can't save to backend - synopsis will be
        // persisted when the campaign is actually created via quiz completion
        console.log('[StartJourney] Setting initial synopsis from markdown, len:', text?.length);
        this.synopsis.setSynopsis((text || '').trim(), true);
        this.loading.set(false);
        // Proceed to character selection step
        void this.router.navigate([RouteNames.selectCharacter], { queryParams: { adventure: slug } });
      },
      error: () => {
        // Even if loading fails, proceed with empty synopsis
        console.log('[StartJourney] Synopsis markdown load failed, setting empty');
        this.synopsis.setSynopsis('', true);
        this.loading.set(false);
        void this.router.navigate([RouteNames.selectCharacter], { queryParams: { adventure: slug } });
      }
    });
  }

  exportSaves(): void {
    this.savedGames.exportAll().subscribe(text => {
      const blob = new Blob([text || '[]'], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = 'saves.json';
      a.click();
      URL.revokeObjectURL(url);
    });
  }

  onImport(ev: Event): void {
    const input = ev.target as HTMLInputElement;
    const file = input?.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      let text = String(reader.result || '');
      // Normalize JSON: ensure array and coerce legacy fields
      try {
        const parsed = JSON.parse(text);
        if (!Array.isArray(parsed)) { throw new Error('File must contain an array of saves'); }
        // Coerce legacy adventureSummary: if string, try to parse to object
        for (const s of parsed) {
          if (s && typeof s.adventureSummary === 'string') {
            try { s.adventureSummary = JSON.parse(s.adventureSummary); } catch {}
          }
        }
        // Re-serialize to guarantee correct escaping
        text = JSON.stringify(parsed);
      } catch (e) {
        console.error('[Import] Invalid JSON file:', e);
        return;
      }
      this.savedGames.importAll(text).subscribe(() => this.savedGames.refresh());
    };
    reader.readAsText(file);
    input.value = '';
  }

  exportGame(g: SavedGame): void {
    if (!g?.id) return;
    this.savedGames.read(g.id).subscribe(save => this.downloadSaveAsJson(save));
  }

  private downloadSaveAsJson(save: any): void {
    try {
      const blob = new Blob([JSON.stringify([save], null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      const name = (save?.name || 'adventure') + '.json';
      a.download = name.replace(/\s+/g, '_');
      a.click();
      URL.revokeObjectURL(url);
    } catch {}
  }

  /**
   * @deprecated No longer needed - CampaignBindingService is backend-authoritative.
   * A new session ID with no campaign binding is the signal to create a new campaign.
   */
  private saveNewCampaignContext(ctx: NewCampaignContext): void {
    // No longer used - keeping for backward compatibility during migration
    // Clear legacy storage if present
    try {
      this.session.removeItem(sessionStorageKeys.NEW_CAMPAIGN_CONTEXT);
    } catch {}
  }
}
