import { Component, OnInit, inject, Signal, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, Router } from '@angular/router';
import { ButtonDirective, ButtonLabel, ButtonIcon } from 'primeng/button';
import { TooltipModule } from 'primeng/tooltip';
import { ChatService } from '../../api/chat.service';
import { SessionStorageService } from '../../services/session-storage.service';
import { sessionStorageKeys } from '../../shared/const/session-storage-keys';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { RouteNames } from '../../shared/const/route-names';
import { PhaseTrackerService } from '../../services/phase-tracker.service';
import { SavedGamesService } from '../../services/saved-games.service';
import { SessionIdService } from '../../services/session-id.service';
import { CampaignBindingService } from '../../services/campaign-binding.service';
import { PlayerPreferencesService } from '../../services/player-preferences.service';
import { AdventureSynopsisService } from '../../services/adventure-synopsis.service';
import { PlayerNotesService } from '../../services/player-notes.service';
import { PlayerStoryNotesService } from '../../services/player-story-notes.service';
import { ChatHistoryService } from '../../services/chat-history.service';
import { CustomScriptsService } from '../../services/custom-scripts.service';

type CharacterMeta = { id: string; name: string; cls: string; lvl: number; updatedAt: string; campaignId?: string };

@Component({
  selector: 'app-select-character',
  standalone: true,
  imports: [CommonModule, ButtonDirective, ButtonLabel, TooltipModule],
  templateUrl: './select-character.component.html',
  styleUrls: ['./select-character.component.scss']
})
export class SelectCharacterComponent implements OnInit {
  private router = inject(Router);
  private route = inject(ActivatedRoute);
  private chat = inject(ChatService);
  private session = inject(SessionStorageService);
  private playerState = inject(PlayerCardStateService);
  private phaseTracker = inject(PhaseTrackerService);
  private savedGames = inject(SavedGamesService);
  private sessionIdService = inject(SessionIdService);
  private campaignBindingService = inject(CampaignBindingService);
  private prefs = inject(PlayerPreferencesService);
  private synopsis = inject(AdventureSynopsisService);
  private playerNotes = inject(PlayerNotesService);
  private storyNotes = inject(PlayerStoryNotesService);
  private chatHistory = inject(ChatHistoryService);
  private customScripts = inject(CustomScriptsService);

  loading: WritableSignal<boolean> = signal(false);
  items: WritableSignal<CharacterMeta[]> = signal([]);
  premades: WritableSignal<any[]> = signal([]);
  selectedId: WritableSignal<string | null> = signal(null);
  // Store full selected meta to access campaignId
  selectedMeta: WritableSignal<CharacterMeta | null> = signal(null);
  
  preview: WritableSignal<any | null> = signal(null);
  adventureSlug: string | null = null;

  ngOnInit(): void {
    // Ensure session ID exists (backend-authoritative)
    this.sessionIdService.ensureSessionId().then(sessionId => {
      console.log('[SelectCharacter] Session ID ensured:', sessionId);
      this.route.queryParamMap.subscribe(params => {
        this.adventureSlug = (params.get('adventure') || '').trim() || null;
        try { if (this.adventureSlug) this.session.saveItemToSessionStorage(sessionStorageKeys.ADVENTURE_SLUG, this.adventureSlug); } catch {}
        this.load(sessionId);
        this.loadPremades();
      });
    }).catch(err => {
      console.error('[SelectCharacter] Failed to ensure session ID:', err);
    });
  }

  private load(sessionId: string): void {
    this.loading.set(true);
    // Load shadow characters (Your Characters library)
    this.chat.listCharacters().subscribe({
      next: res => {
        const sorted = (res?.items || []).slice().sort((a, b) => (new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime()));
        this.items.set(sorted);
        this.loading.set(false);
      },
      error: () => this.loading.set(false)
    });
  }

  private loadPremades(): void {
    this.premades.set([]);
    const slug = this.adventureSlug;
    if (!slug) return;
    const path = encodeURI(`assets/adventures/${slug}/characters/index.json`);
    fetch(path)
      .then(r => r.ok ? r.json() : Promise.reject())
      .then((data: any) => {
        const list = Array.isArray((data as any)?.premades) ? (data as any).premades : [];
        this.premades.set(list);
      })
      .catch((e) => { console.warn('[SelectCharacter] premades failed to load', e); this.premades.set([]); });
  }

  onSelectPremade(p: any): void {
    const slug = this.adventureSlug;
    if (!slug) return;
    const file = (p?.file || '').trim();
    if (!file) return;
    const path = encodeURI(`assets/adventures/${slug}/characters/${file}`);
    this.selectedId.set(`premade:${slug}:${p.id || file}`);
    this.selectedMeta.set(null);
    fetch(path)
      .then(r => r.ok ? r.json() : Promise.reject())
      .then((card: any) => {
        this.preview.set(this.buildPreview(card as any));
        // Temporarily stash full card for keepCharacter
        try { (window as any).__premadeCard = card; } catch {}
      })
      .catch((e) => { console.warn('[SelectCharacter] premade card failed', e); this.preview.set(null); });
  }

  onSelect(meta: CharacterMeta): void {
    this.selectedId.set(meta.id);
    this.selectedMeta.set(meta);
    this.chat.readCharacter(meta.id).subscribe({
      next: res => {
        try {
          const parsed = JSON.parse(res.playerCard || '{}');
          this.preview.set(this.buildPreview(parsed));
        } catch {
          this.preview.set(null);
        }
      },
      error: () => this.preview.set(null)
    });
  }

  deleteCharacter(e: Event, meta: CharacterMeta): void {
    e.stopPropagation();
    if (!meta.campaignId) return;
    if (!confirm(`Delete character "${meta.name}"? This cannot be undone.`)) return;
    
    const shadowId = parseInt(meta.campaignId, 10);
    if (isNaN(shadowId)) return;

    this.loading.set(true);
    this.chat.deleteShadow(shadowId).subscribe({
      next: () => {
        this.items.update(list => list.filter(x => x.campaignId !== meta.campaignId));
        if (this.selectedId() === meta.id) {
          this.selectedId.set(null);
          this.selectedMeta.set(null);
          this.preview.set(null);
        }
        this.loading.set(false);
      },
      error: () => this.loading.set(false)
    });
  }

  private buildPreview(card: any): any {
    const inv = Array.isArray(card?.loot) ? card.loot.map((i: any) => i?.name || i?.id_suggestion || 'Unknown').slice(0, 5) : [];
    const spells = Array.isArray(card?.spells) ? card.spells.map((s: any) => s?.name || s?.id_suggestion || 'Unknown').slice(0, 5) : [];
    return {
      name: card?.name || '-',
      race: card?.race || '-',
      class: card?.class || '-',
      level: card?.level || 1,
      inventory: inv,
      spells
    };
  }

  async keepCharacter(): Promise<void> {
    const id = this.selectedId();
    if (!id) return;

    const startSessionZeroFlow = () => {
      this.phaseTracker.setPhase('quiz');
      this.loading.set(false);
      void this.router.navigate([RouteNames.sessionZeroQuiz]);
    };

    // Clean up previous session data - clear ALL service states for new campaign
    // This is CRITICAL to prevent data from previous campaigns spilling over
    try {
      this.savedGames.setActiveSaveId(null);
      this.playerState.clearSummaryForNewSession();
      this.playerState.clearForNewCampaign();
      this.prefs.clearForNewCampaign();
      this.synopsis.clearForNewCampaign();
      this.playerNotes.clearForNewCampaign();
      this.storyNotes.clearForNewCampaign();
      this.chatHistory.clearForNewCampaign();
      console.log('[SelectCharacter] Cleared all service states for new campaign (keepCharacter)');
      
      // IMPORTANT: Restore custom script synopsis if we're in a custom script flow
      // The synopsis was set in startCustomScript but clearing above wiped it
      this.restoreCustomScriptSynopsisIfNeeded();
      
      sessionStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
    } catch (e) { console.error('[SelectCharacter] Error clearing state for new campaign:', e); }

    if (id.startsWith('premade:')) {
      const card = (window as any).__premadeCard;
      if (card) {
        try {
          (card as any)._premade = true;
          this.playerState.updatePlayerCard(card);
        } catch {}
      }
      this.ensureNewCampaignContext();
      startSessionZeroFlow();
      return;
    }
    
    // Shadow Character Selection
    const meta = this.selectedMeta();
    if (!meta || !meta.campaignId) {
      // Fallback for legacy non-shadow or error case (shouldn't happen with new list)
      console.warn('Selected character has no shadow campaign ID');
      return; 
    }

    const shadowId = parseInt(meta.campaignId, 10);
    if (isNaN(shadowId)) return;

    this.loading.set(true);
    // Get current session ID (backend-authoritative)
    const currentSessionId = await this.sessionIdService.ensureSessionId();

    const hydrateShadowCardAndStartQuiz = (activeCardId?: string | null) => {
      if (!activeCardId) {
        startSessionZeroFlow();
        return;
      }
      this.chat.readCharacter(activeCardId).subscribe({
        next: (res) => {
          try {
            const parsed = JSON.parse(res.playerCard || '{}');
            (parsed as any)._premade = true;
            this.playerState.updatePlayerCard(parsed);
          } catch {}
          try {
            this.session.saveItemToSessionStorage(sessionStorageKeys.PLAYER_CARD_ID, activeCardId);
          } catch {}
          startSessionZeroFlow();
        },
        error: () => startSessionZeroFlow()
      });
    };

    const legacyFetchAndNavigate = () => {
      this.chat.getCampaignBySessionId(currentSessionId).subscribe({
        next: (campaign) => {
          if (!campaign?.id) {
            startSessionZeroFlow();
            return;
          }
          const campaignId = String(campaign.id);
          this.savedGames.syncFromRoute(campaignId, campaign.sessionId ? String(campaign.sessionId) : undefined);
          hydrateShadowCardAndStartQuiz(campaign.activePlayerCardId ? String(campaign.activePlayerCardId) : null);
        },
        error: () => startSessionZeroFlow()
      });
    };

    // Clone shadow into current session and consume response metadata directly
    this.chat.cloneShadowToSession(shadowId, currentSessionId).subscribe({
      next: (response) => {
        const campaignId = response?.campaignId ? String(response.campaignId) : null;
        const sessionIdFromResponse = response?.sessionId ? String(response.sessionId) : currentSessionId;
        const activeCardId = response?.activePlayerCardId ? String(response.activePlayerCardId) : null;

        if (!campaignId) {
          legacyFetchAndNavigate();
          return;
        }

        this.savedGames.syncFromRoute(campaignId, sessionIdFromResponse);
        hydrateShadowCardAndStartQuiz(activeCardId);
      },
      error: () => this.loading.set(false)
    });
  }

  async createNew(): Promise<void> {
    // Begin New Game hygiene and request kickoff on chat screen
    // Clear ALL service states for new campaign FIRST before setting new values
    // This is CRITICAL to prevent data from previous campaigns spilling over
    try {
      // Clear any active save to avoid restore
      this.savedGames.setActiveSaveId(null);
      this.playerState.clearSummaryForNewSession();
      // Clear ALL service states for new campaign (resets in-memory state and hydration flags)
      this.playerState.clearForNewCampaign();
      this.prefs.clearForNewCampaign();
      this.synopsis.clearForNewCampaign();
      this.playerNotes.clearForNewCampaign();
      this.storyNotes.clearForNewCampaign();
      this.chatHistory.clearForNewCampaign();
      console.log('[SelectCharacter] Cleared all service states for new campaign (createNew)');
      
      // IMPORTANT: Restore custom script synopsis if we're in a custom script flow
      // The synopsis was set in startCustomScript but clearing above wiped it
      this.restoreCustomScriptSynopsisIfNeeded();
      
      // Clear histories and Session 0 artifacts from storage
      sessionStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
      sessionStorage.removeItem(sessionStorageKeys.SESSION0_QUIZ_BLOCK as any);
      // Clear hero and summary snapshots
      sessionStorage.removeItem(sessionStorageKeys.HERO as any);
      sessionStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
      sessionStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      // Mirror cleanup in localStorage if present
      if (typeof localStorage !== 'undefined') {
        localStorage.removeItem(sessionStorageKeys.MESSAGES_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.SESSION0_HISTORY as any);
        localStorage.removeItem(sessionStorageKeys.HERO as any);
        localStorage.removeItem(sessionStorageKeys.HERO_SCOPE as any);
        localStorage.removeItem(sessionStorageKeys.PLAYER_CARD_ID as any);
      }
    } catch (e) { console.error('[SelectCharacter] Error clearing state for new campaign:', e); }

    // Now set up the blank player card for new character creation
    this.playerState.updatePlayerCard({
      name: '', race: '', class: '', background: '', level: 1, exp: 0,
      hp: { current: 8, maximum: 8 }, hpLog: '', currency: 0, currencyLog: '', chargesLog: '', consumablesLog: '',
      abilities: { str: 8, dex: 8, con: 8, int: 8, wis: 8, cha: 8 },
      skills: {}, loot: [], spells: [], expLog: '', isUpdated: false
    } as any);

    // Generate a fresh session ID from backend (backend-authoritative)
    try {
      const newSessionId = await this.sessionIdService.createNewSessionId();
      console.log('[SelectCharacter] Created new session ID for createNew:', newSessionId);
      // Flag the chat screen to auto-kickoff the conversation
      sessionStorage.setItem('NEW_CAMPAIGN_KICKOFF', '1');
    } catch (err) {
      console.error('[SelectCharacter] Failed to create session ID:', err);
    }

    this.phaseTracker.setPhase('create');
    void this.router.navigate([RouteNames.newCharacter]);
  }

  /**
   * @deprecated No longer needed - CampaignBindingService is backend-authoritative.
   * A new session ID with no campaign binding is the signal to create a new campaign.
   * Kept for backward compatibility during migration.
   */
  private ensureNewCampaignContext(): void {
    // Clear campaign binding to ensure a new campaign will be created
    // CampaignBindingService will return null for the new session until a campaign is created
    this.campaignBindingService.clearBinding();
    console.log('[SelectCharacter] Cleared campaign binding for new campaign intent');
    
    // Clean up legacy storage if present
    try {
      this.session.removeItem(sessionStorageKeys.NEW_CAMPAIGN_CONTEXT);
    } catch {}
  }

  /**
   * Restores the synopsis for custom scripts after clearForNewCampaign() wipes all state.
   * This is needed because custom scripts store their synopsis in CustomScriptsService (localStorage),
   * and we need to reload it into AdventureSynopsisService after the clear.
   */
  private restoreCustomScriptSynopsisIfNeeded(): void {
    try {
      // Check if we're in a custom script flow by looking at the adventure slug
      const adventureSlug = this.session.getItemFromSessionStorage(sessionStorageKeys.ADVENTURE_SLUG);
      if (!adventureSlug) {
        console.log('[SelectCharacter] No adventure slug found, skipping custom script synopsis restore');
        return;
      }

      // Check if this slug corresponds to a custom script (not a premade adventure)
      const customScript = this.customScripts.getBySlug(adventureSlug);
      if (!customScript) {
        console.log('[SelectCharacter] Adventure slug is not a custom script:', adventureSlug);
        return;
      }

      // Restore the synopsis from the custom script
      if (customScript.synopsis && customScript.synopsis.length > 0) {
        console.log('[SelectCharacter] Restoring custom script synopsis, len:', customScript.synopsis.length);
        this.synopsis.setSynopsis(customScript.synopsis, true);
        console.log('[SYNOPSIS_TRACE] 🔄 Restored custom script synopsis after clear, len:', customScript.synopsis.length);
      } else {
        console.log('[SelectCharacter] Custom script has no synopsis to restore');
      }
    } catch (e) {
      console.error('[SelectCharacter] Error restoring custom script synopsis:', e);
    }
  }
}
