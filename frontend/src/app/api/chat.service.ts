import { Injectable, Injector, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, Subject, of, TimeoutError } from 'rxjs';
import { catchError, map, tap, timeout } from 'rxjs/operators';
import { environment } from '../../environment/environment';
import { SessionStorageService } from '../services/session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { PlayerCardStateService } from '../services/player-card-state.service';
import { extractFirstJsonObject, stripMarkdownJson } from '../shared/utils/json-utils';

export interface ChatMessage {
  role: string;
  content: string;
  hero?: any;
  id?: string;
  isEditing?: boolean;
  // Optional UI attachments rendered under this message in chat
  attachments?: {
    pending?: {
      hp?: { old: { current: number; maximum: number; tempHP?: number }; next: { current: number; maximum: number; tempHP?: number }; logLine?: string };
      exp?: { old: number; next: number; logLine?: string };
      currency?: { old: number; next: number; logLine?: string };
      quantity?: Array<{ itemId: string; name: string; oldQty: number; newQty: number; description?: string }>;
    };
    logs?: string[]; // informational lines like latest charges/consumables entries
    // Summarized entity changes from editor/itemcreator agents
    changes?: Array<{ kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; count?: number; oldQty?: number; newQty?: number; description?: string }>;
  };
}

export interface AssistantPayload {
  message: string;
  narrativeMessage?: string;
  jobId?: string | null;
  playerCard?: any;
  playerCardDelta?: any;
  [key: string]: any;
}

export interface ChatTurnResponse {
  raw: ChatMessage;
  payload: AssistantPayload;
}

export interface ChatProgressResponse {
  jobId: string | null;
  stage: 'narrative' | 'editor' | 'itemcreator' | 'done' | null;
  done: boolean;
  result?: AssistantPayload | null;
  error?: string | null;
}

export interface ShadowCloneResponse {
  success: boolean;
  campaignId?: number;
  sessionId?: string;
  activePlayerCardId?: number;
  name?: string;
}

@Injectable({
  providedIn: 'root',
})
export class ChatService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;
  private sessionService = inject(SessionStorageService);
  private injector = inject(Injector);

  // Client-side timeout for chat requests (2 minutes - less than backend's 3min × 3 retries)
  private readonly CHAT_TIMEOUT_MS = 2 * 60 * 1000;
  // Timeout for transcription requests (30 seconds should be plenty for audio transcription)
  private readonly TRANSCRIPTION_TIMEOUT_MS = 30 * 1000;

  // Local UI message bus for out-of-band notifications (e.g., editor/inventory changes)
  private localUiMessageSubject = new Subject<ChatMessage>();
  public readonly localUiMessage$ = this.localUiMessageSubject.asObservable();

  // Emit a local assistant message with attachments.changes (no pending/accept)
  emitLocalInventoryChanges(changes: Array<{ kind: 'item' | 'spell'; op: 'add' | 'delete' | 'quantity'; name: string; count?: number; oldQty?: number; newQty?: number }>, label?: string): void {
    try {
      const safeChanges = Array.isArray(changes) ? changes.filter(c => !!c && !!c.name && !!c.kind && !!c.op) : [];
      if (!safeChanges.length) return;
      const msg: ChatMessage = {
        role: 'assistant',
        content: (label || 'Inventory updated').trim(),
        attachments: { changes: safeChanges }
      };
      this.localUiMessageSubject.next(msg);
    } catch {}
  }

  sendMessage(messages: ChatMessage[], options?: { preferencesUpdated?: boolean; preferences?: string; synopsisUpdated?: boolean; synopsis?: string; storyNotesUpdated?: boolean; storyNotes?: string }): Observable<ChatTurnResponse> {
    const body: any = {
      messages,
      sessionId: this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID)
    };
    // Include client source-of-truth playerCard snapshot for editor agent
    const playerState = this.injector.get(PlayerCardStateService, null);
    const currentCard = playerState?.playerCard$();
    if (currentCard) {
      try {
        body.currentPlayerCard = JSON.stringify(currentCard);
      } catch {}
    }
    if (options?.preferencesUpdated === true) {
      body.preferencesUpdated = true;
      body.preferences = options.preferences ?? '';
    }
    if (options?.synopsisUpdated === true) {
      body.synopsisUpdated = true;
      body.synopsis = options.synopsis ?? '';
    }
    if (options?.storyNotesUpdated === true) {
      body.storyNotesUpdated = true;
      body.storyNotes = options.storyNotes ?? '';
    }
    return this.http.post<ChatMessage>(`${this.apiUrl}/chat`, body).pipe(
      timeout(this.CHAT_TIMEOUT_MS),
      map(response => this.toChatTurnResponse(response)),
      catchError((error) => this.handleError(error))
    );
  }

  // Session 0 chat API
  sendSessionZero(messages: ChatMessage[], options?: { preferencesUpdated?: boolean; preferences?: string; synopsisUpdated?: boolean; synopsis?: string; storyNotesUpdated?: boolean; storyNotes?: string }): Observable<ChatTurnResponse> {
    const body: any = {
      messages,
      sessionId: this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID)
    };
    const playerState = this.injector.get(PlayerCardStateService, null);
    const currentCard = playerState?.playerCard$();
    if (currentCard) {
      try { body.currentPlayerCard = JSON.stringify(currentCard); } catch {}
    }
    if (options?.preferencesUpdated === true) {
      body.preferencesUpdated = true;
      body.preferences = options.preferences ?? '';
    }
    if (options?.synopsisUpdated === true) {
      body.synopsisUpdated = true;
      body.synopsis = options.synopsis ?? '';
    }
    if (options?.storyNotesUpdated === true) {
      body.storyNotesUpdated = true;
      body.storyNotes = options.storyNotes ?? '';
    }
    return this.http.post<ChatMessage>(`${this.apiUrl}/session0/chat`, body).pipe(
      timeout(this.CHAT_TIMEOUT_MS),
      map(response => this.toChatTurnResponse(response)),
      catchError((error) => this.handleError(error))
    );
  }

  completeSessionZero(): Observable<{ success?: boolean }>{
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    return this.http.post<{ success?: boolean }>(`${this.apiUrl}/session0/complete`, { sessionId }).pipe(
      catchError((error) => {
        console.error('[Session State] completeSessionZero API failed:', error);
        return of({ success: false });
      })
    );
  }

  getSummarize(messages: ChatMessage[]): Observable<ChatMessage> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    console.log('[Summarize API] Calling summarize endpoint with', messages.length, 'messages for session:', sessionId);
    console.log('[Summarize API] API URL:', `${this.apiUrl}/summarize`);
    console.log('[Summarize API] Request payload:', { messages, sessionId });

    return this.http.post<ChatMessage>(`${this.apiUrl}/summarize`, { messages, sessionId }).pipe(
      tap(response => {
        console.log('[Summarize API] Summarize response received, content length:', response.content?.length || 0);
        console.log('[Summarize API] Response status:', 'success');
        console.log('[Summarize API] Full response:', response);
      }),
      map(response => {
        if (!response.role) {
          return { ...response, role: 'assistant' };
        }
        return response;
      }),
      catchError((error) => {
        console.error('[Summarize API] Summarize request failed:', error);
        console.error('[Summarize API] Error type:', error.constructor.name);
        console.error('[Summarize API] Error message:', error.message);
        console.error('[Summarize API] Error status:', error.status);
        console.error('[Summarize API] Error status text:', error.statusText);
        console.error('[Summarize API] Error URL:', error.url);
        console.error('[Summarize API] Full error object:', error);
        return of({
          role: 'assistant',
          content: `⚠️ Sorry, an error occurred while summarizing: ${error?.message ?? 'unknown error'}`
        });
      })
    );
  }

  getUsage(): Observable<{ tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    return this.http.get<{ tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; }>(`${this.apiUrl}/usage`, { params: { sessionId } });
  }

  getUsageMeta(): Observable<{ ttlSeconds: number; inputUsdPerMillion: number; outputUsdPerMillion: number; explicitCacheIngestUsdPerMillion: number; explicitCacheStorageUsdPerMillionPerHour: number; }> {
    return this.http.get<{ ttlSeconds: number; inputUsdPerMillion: number; outputUsdPerMillion: number; explicitCacheIngestUsdPerMillion: number; explicitCacheStorageUsdPerMillionPerHour: number; }>(`${this.apiUrl}/usage/meta`);
  }

  // Persistent (per-user/period) usage summary
  getPersistentUsage(): Observable<{ periodKey: string; totals: any; byAgent: Record<string, any>; rates: any; ttlSeconds: number; }> {
    return this.http.get<{ periodKey: string; totals: any; byAgent: Record<string, any>; rates: any; ttlSeconds: number; }>(`${this.apiUrl}/usage/persistent`);
  }

  // Chat progress polling (agent stage)
  getChatProgress(): Observable<ChatProgressResponse> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    return this.http.get<ChatProgressResponse>(`${this.apiUrl}/chat/progress`, { params: { sessionId } }).pipe(
      map(resp => ({
        jobId: resp?.jobId ?? null,
        stage: resp?.stage ?? null,
        done: Boolean(resp?.done),
        result: resp?.result ?? null,
        error: resp?.error ?? null
      }))
    );
  }

  cancelChatJob(jobId?: string | null): Observable<{ cancelled: boolean }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      return of({ cancelled: false });
    }
    const payload: any = { sessionId };
    if (jobId) {
      payload.jobId = jobId;
    }
    return this.http.post<{ cancelled: boolean }>(`${this.apiUrl}/chat/cancel`, payload).pipe(
      catchError(() => of({ cancelled: false }))
    );
  }

  cancelChatJobBeacon(jobId?: string | null): void {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      return;
    }
    const payload: any = { sessionId };
    if (jobId) {
      payload.jobId = jobId;
    }
    try {
      if (typeof navigator !== 'undefined' && typeof navigator.sendBeacon === 'function') {
        const blob = new Blob([JSON.stringify(payload)], { type: 'application/json' });
        navigator.sendBeacon(`${this.apiUrl}/chat/cancel`, blob);
        return;
      }
    } catch (err) {
      console.warn('[ChatService] sendBeacon cancel failed', err);
    }
    try {
      if (typeof fetch === 'function') {
        fetch(`${this.apiUrl}/chat/cancel`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(payload),
          keepalive: true,
          mode: 'cors',
          credentials: 'include'
        }).catch(() => {});
      }
    } catch (err) {
      console.warn('[ChatService] keepalive cancel failed', err);
    }
  }

  // Characters API (JWT auth provides user context)
  listCharacters(): Observable<{ items: Array<{ id: string; name: string; cls: string; lvl: number; updatedAt: string; campaignId?: string }> }> {
    return this.http.get<{ items: Array<{ id: string; name: string; cls: string; lvl: number; updatedAt: string; campaignId?: string }> }>(`${this.apiUrl}/characters`);
  }

  listAllCharacters(): Observable<{ items: Array<{ id: string; name: string; cls: string; lvl: number; updatedAt: string; campaignId?: string }> }> {
    return this.http.get<{ items: Array<{ id: string; name: string; cls: string; lvl: number; updatedAt: string; campaignId?: string }> }>(`${this.apiUrl}/characters/all`);
  }

  readCharacter(id: string): Observable<{ id: string; playerCard: string }> {
    return this.http.get<{ id: string; playerCard: string }>(`${this.apiUrl}/characters/read`, { params: { id } });
  }

  resetUsage(): Observable<void> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    return this.http.post<void>(`${this.apiUrl}/usage/reset`, null, { params: { sessionId } });
  }

  // Onboarding status: returns { onboarding: boolean } where true means character creation is completed
  getOnboardingStatus(): Observable<{ onboarding: boolean }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    return this.http.get<{ onboarding: boolean }>(`${this.apiUrl}/onboarding`, { params: { sessionId } });
  }

  // Commit onboarding: persist character by name and flip onboarding flag
  commitOnboarding(characterName: string, overwrite: boolean = false): Observable<{ success?: boolean; missing?: string[]; reason?: string; error?: string; } > {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    const playerState = this.injector.get(PlayerCardStateService, null);
    const rawCard = playerState?.playerCard$();
    const sanitizedCard = rawCard ? playerState?.getSanitizedPlayerCardForBackend(rawCard) : null;
    const body: any = { sessionId, characterName, overwrite, playerCard: rawCard ?? sanitizedCard };
    try {
      const isPremade = !!(rawCard as any)?._premade;
      if (isPremade) {
        body.skipSave = true;
        body.playerCard = sanitizedCard;
      } else {
        body.playerCard = rawCard;
        if (!body.playerCard && sanitizedCard) {
          body.playerCard = sanitizedCard;
        }
      }
    } catch {}
    return this.http.post<{ success?: boolean; missing?: string[]; reason?: string; error?: string; }>(`${this.apiUrl}/onboarding/commit`, body);
  }

  // Set active character for the current session
  setActiveCharacter(playerCardId: number): Observable<{ success?: boolean; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    // Persist playerCardId for downstream DB lookups
    try { this.sessionService.saveItemToSessionStorage(sessionStorageKeys.PLAYER_CARD_ID, String(playerCardId)); } catch {}
    return this.http.post<{ success?: boolean; error?: string }>(`${this.apiUrl}/set-active-character`, { sessionId, playerCardId });
  }

  // Log a turn: persist display messages and optional character snapshot
  logTurn(userText: string, assistantText: string | null, playerCardSnapshot?: any): Observable<{ success?: boolean; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    const payload: any = { sessionId, userText, assistantText };
    if (playerCardSnapshot) {
      try { payload.playerCardJson = JSON.stringify(playerCardSnapshot); } catch {}
    }
    return this.http.post<{ success?: boolean; error?: string }>(`${this.apiUrl}/log-turn`, payload);
  }

  // Shadow Campaign methods
  getShadowCount(): Observable<{ count: number }> {
    return this.http.get<{ count: number }>(`${this.apiUrl}/campaigns/shadow-count`);
  }

  createShadowCopy(sessionId: string, replaceOldest: boolean, ignoreNameLimit = false): Observable<{ success: boolean; id?: number; skipped?: boolean }> {
    return this.http.post<{ success: boolean; id?: number; skipped?: boolean }>(`${this.apiUrl}/campaigns/shadow-copy`, { sessionId, replaceOldest, ignoreNameLimit });
  }

  deleteShadow(id: number): Observable<void> {
    return this.http.delete<void>(`${this.apiUrl}/campaigns/shadow/${id}`);
  }

  cloneShadowToSession(shadowId: number, targetSessionId: string): Observable<ShadowCloneResponse> {
    return this.http.post<ShadowCloneResponse>(`${this.apiUrl}/campaigns/shadow-clone`, { shadowId, targetSessionId });
  }

  // Get campaign by session ID to retrieve active player card ID
  getCampaignBySessionId(sessionId: string): Observable<{ id: number; sessionId?: string; activePlayerCardId?: number; preferences?: string; synopsis?: string; playerNotes?: string; storyNotes?: string }> {
    return this.http.get<{ id: number; sessionId?: string; activePlayerCardId?: number; preferences?: string; synopsis?: string; playerNotes?: string; storyNotes?: string }>(`${this.apiUrl}/campaigns/by-session/${sessionId}`);
  }

  // ==== Campaign Settings API (backend-authoritative) ====

  // Update preferences for the current session's campaign
  updatePreferences(preferences: string): Observable<{ success: boolean; preferences?: string; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      console.warn('[PREFS_DEBUG] ❌ updatePreferences called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    return this.updatePreferencesForSession(preferences, sessionId);
  }

  // Update preferences for a specific session (used to prevent cross-campaign spillover)
  updatePreferencesForSession(preferences: string, sessionId: string): Observable<{ success: boolean; preferences?: string; error?: string }> {
    if (!sessionId) {
      console.warn('[PREFS_DEBUG] ❌ updatePreferencesForSession called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    const url = `${this.apiUrl}/campaigns/by-session/${sessionId}/preferences`;
    console.log('[PREFS_DEBUG] 🌐 PATCH', url, 'prefsLen:', preferences?.length);
    return this.http.patch<{ success: boolean; preferences?: string; error?: string }>(
      url,
      { preferences }
    ).pipe(
      tap(res => console.log('[PREFS_DEBUG] ✅ HTTP response:', res)),
      catchError((error) => {
        console.error('[PREFS_DEBUG] ❌ HTTP error:', error?.status, error?.statusText, error?.error);
        return of({ success: false, error: error?.error?.error || error?.message || 'Failed to update preferences' });
      })
    );
  }

  // Update synopsis for the current session's campaign
  updateSynopsis(synopsis: string): Observable<{ success: boolean; synopsis?: string; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      console.warn('[ChatService] updateSynopsis called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    return this.updateSynopsisForSession(synopsis, sessionId);
  }

  // Update synopsis for a specific session (used to prevent cross-campaign spillover)
  updateSynopsisForSession(synopsis: string, sessionId: string): Observable<{ success: boolean; synopsis?: string; error?: string }> {
    if (!sessionId) {
      console.warn('[ChatService] updateSynopsisForSession called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    console.log('[ChatService] updateSynopsisForSession - sessionId:', sessionId, 'synopsisLen:', synopsis?.length);
    return this.http.patch<{ success: boolean; synopsis?: string; error?: string }>(
      `${this.apiUrl}/campaigns/by-session/${sessionId}/synopsis`,
      { synopsis }
    ).pipe(
      tap(res => console.log('[ChatService] updateSynopsisForSession response:', res)),
      catchError((error) => {
        console.error('[ChatService] updateSynopsisForSession error:', error);
        return of({ success: false, error: error?.message || 'Failed to update synopsis' });
      })
    );
  }

  // Update player notes for the current session's campaign
  updatePlayerNotes(playerNotes: string): Observable<{ success: boolean; playerNotes?: string; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      console.warn('[ChatService] updatePlayerNotes called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    return this.updatePlayerNotesForSession(playerNotes, sessionId);
  }

  // Update player notes for a specific session (used to prevent cross-campaign spillover)
  updatePlayerNotesForSession(playerNotes: string, sessionId: string): Observable<{ success: boolean; playerNotes?: string; error?: string }> {
    if (!sessionId) {
      console.warn('[ChatService] updatePlayerNotesForSession called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    console.log('[ChatService] updatePlayerNotesForSession - sessionId:', sessionId, 'notesLen:', playerNotes?.length);
    return this.http.patch<{ success: boolean; playerNotes?: string; error?: string }>(
      `${this.apiUrl}/campaigns/by-session/${sessionId}/player-notes`,
      { playerNotes }
    ).pipe(
      tap(res => console.log('[ChatService] updatePlayerNotesForSession response:', res)),
      catchError((error) => {
        console.error('[ChatService] updatePlayerNotesForSession error:', error);
        return of({ success: false, error: error?.message || 'Failed to update player notes' });
      })
    );
  }

  // Update story notes for the current session's campaign
  updateStoryNotes(storyNotes: string): Observable<{ success: boolean; storyNotes?: string; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sessionId) {
      console.warn('[ChatService] updateStoryNotes called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    return this.updateStoryNotesForSession(storyNotes, sessionId);
  }

  // Update story notes for a specific session (used to prevent cross-campaign spillover)
  updateStoryNotesForSession(storyNotes: string, sessionId: string): Observable<{ success: boolean; storyNotes?: string; error?: string }> {
    if (!sessionId) {
      console.warn('[ChatService] updateStoryNotesForSession called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    console.log('[ChatService] updateStoryNotesForSession - sessionId:', sessionId, 'notesLen:', storyNotes?.length);
    return this.http.patch<{ success: boolean; storyNotes?: string; error?: string }>(
      `${this.apiUrl}/campaigns/by-session/${sessionId}/story-notes`,
      { storyNotes }
    ).pipe(
      tap(res => console.log('[ChatService] updateStoryNotes response:', res)),
      catchError((error) => {
        console.error('[ChatService] updateStoryNotes error:', error);
        return of({ success: false, error: error?.message || 'Failed to update story notes' });
      })
    );
  }

  // Fetch campaign settings (preferences, synopsis, notes) from backend
  fetchCampaignSettings(sessionId?: string): Observable<{ preferences?: string; synopsis?: string; playerNotes?: string; storyNotes?: string } | null> {
    const sid = sessionId || this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    if (!sid) {
      console.warn('[ChatService] fetchCampaignSettings called without session ID');
      return of(null);
    }
    return this.getCampaignBySessionId(sid).pipe(
      map(campaign => ({
        preferences: campaign.preferences,
        synopsis: campaign.synopsis,
        playerNotes: campaign.playerNotes,
        storyNotes: campaign.storyNotes
      })),
      catchError((error) => {
        console.warn('[ChatService] fetchCampaignSettings error:', error);
        return of(null);
      })
    );
  }

  // Update chat history for the current session's campaign (backend-authoritative)
  updateChatHistory(messages: ChatMessage[]): Observable<{ success: boolean; messageCount?: number; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    console.log('[CHAT_HISTORY_DEBUG] ChatService.updateChatHistory - sessionId:', sessionId, 'messageCount:', messages?.length);
    if (!sessionId) {
      console.warn('[CHAT_HISTORY_DEBUG] ❌ updateChatHistory called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    return this.updateChatHistoryForSession(messages, sessionId);
  }

  // Update chat history for a specific session (used to prevent cross-campaign spillover)
  updateChatHistoryForSession(messages: ChatMessage[], sessionId: string): Observable<{ success: boolean; messageCount?: number; error?: string }> {
    if (!sessionId) {
      console.warn('[CHAT_HISTORY_DEBUG] ❌ updateChatHistoryForSession called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    // Normalize messages to only include role and content
    const normalized = (messages || []).map(m => ({ role: m.role, content: m.content }));
    const url = `${this.apiUrl}/campaigns/by-session/${sessionId}/messages`;
    console.log('[CHAT_HISTORY_DEBUG] 🌐 PATCH', url, 'with', normalized.length, 'messages for sessionId:', sessionId);
    return this.http.patch<{ success: boolean; messageCount?: number; error?: string }>(
      url,
      { messages: normalized }
    ).pipe(
      tap(res => console.log('[CHAT_HISTORY_DEBUG] ✅ HTTP response:', res)),
      catchError((error) => {
        console.error('[CHAT_HISTORY_DEBUG] ❌ HTTP error:', error?.status, error?.statusText, error?.error);
        return of({ success: false, error: error?.error?.error || error?.message || 'Failed to update chat history' });
      })
    );
  }

  // Update player card for the current session's campaign (backend-authoritative)
  updatePlayerCard(playerCardJson: string): Observable<{ success: boolean; playerCardId?: number; error?: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    console.log('[PLAYER_CARD_DEBUG] ChatService.updatePlayerCard - sessionId:', sessionId, 'jsonLen:', playerCardJson?.length);
    if (!sessionId) {
      console.warn('[PLAYER_CARD_DEBUG] ❌ updatePlayerCard called without session ID');
      return of({ success: false, error: 'No session ID' });
    }
    if (!playerCardJson || playerCardJson.trim() === '') {
      console.warn('[PLAYER_CARD_DEBUG] ❌ updatePlayerCard called with empty playerCardJson');
      return of({ success: false, error: 'playerCardJson is required' });
    }
    const url = `${this.apiUrl}/campaigns/by-session/${sessionId}/player-card`;
    console.log('[PLAYER_CARD_DEBUG] 🌐 PATCH', url);
    return this.http.patch<{ success: boolean; playerCardId?: number; error?: string }>(
      url,
      { playerCardJson }
    ).pipe(
      tap(res => console.log('[PLAYER_CARD_DEBUG] ✅ HTTP response:', res)),
      catchError((error) => {
        console.error('[PLAYER_CARD_DEBUG] ❌ HTTP error:', error?.status, error?.statusText, error?.error);
        return of({ success: false, error: error?.error?.error || error?.message || 'Failed to update player card' });
      })
    );
  }

  private handleError(error: HttpErrorResponse | TimeoutError | Error): Observable<ChatTurnResponse> {
    let errorMessage = 'An unknown error occurred!';
    
    // Handle timeout errors specifically
    if (error instanceof TimeoutError) {
      console.error('[ChatService] Request timed out after', this.CHAT_TIMEOUT_MS / 1000, 'seconds');
      return of(this.createErrorTurn('⚠️ The AI is taking too long to respond. Please try again or check your connection.'));
    }
    
    // Handle HTTP errors
    if (error instanceof HttpErrorResponse) {
      if (error.error instanceof ErrorEvent) {
        errorMessage = `Error: ${error.error.message}`;
      } else {
        errorMessage = `Error Code: ${error.status}\nMessage: ${error.error?.error || error.message}`;
      }
    } else if (error instanceof Error) {
      errorMessage = error.message;
    }
    
    console.error('[ChatService] Error:', errorMessage);
    return of(this.createErrorTurn(`⚠️ Sorry, an error occurred: ${errorMessage}`));
  }

  private toChatTurnResponse(response: ChatMessage): ChatTurnResponse {
    const normalized = response.role ? response : { ...response, role: 'assistant' };
    const payload = this.parseAssistantPayload(normalized.content);
    return {
      raw: normalized,
      payload
    };
  }

  private parseAssistantPayload(content?: string | null): AssistantPayload {
    if (!content) {
      return { message: '' };
    }
    try {
      const unwrapped = stripMarkdownJson(content);
      const candidate = extractFirstJsonObject(unwrapped) ?? unwrapped;
      const parsed = JSON.parse(candidate);
      if (parsed && typeof parsed === 'object') {
        return parsed as AssistantPayload;
      }
      return { message: content };
    } catch (error) {
      console.warn('[ChatService] Failed to parse assistant payload', error);
      return { message: content };
    }
  }

  private createErrorTurn(message: string): ChatTurnResponse {
    const raw: ChatMessage = { role: 'assistant', content: message };
    return { raw, payload: { message } };
  }

  // Speech-to-text transcription
  transcribeAudio(audioBase64: string, mimeType: string): Observable<{ text: string }> {
    const sessionId = this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
    return this.http.post<{ text: string }>(`${this.apiUrl}/transcribe`, {
      audioBase64,
      mimeType,
      sessionId: sessionId || undefined  // For tariff cost tracking
    }).pipe(
      timeout(this.TRANSCRIPTION_TIMEOUT_MS),
      catchError((error) => {
        console.error('[ChatService] Transcription error:', error);
        if (error instanceof TimeoutError) {
          throw new Error('Transcription timed out. Please try again.');
        }
        if (error instanceof HttpErrorResponse) {
          const message = error.error?.error || error.message || 'Transcription failed';
          throw new Error(message);
        }
        throw new Error('Transcription failed. Please try again.');
      })
    );
  }

  /**
   * Delete a specific chat message from the backend database.
   * @param campaignId The campaign ID
   * @param messageIndex The 0-based index of the message to delete
   */
  deleteMessage(campaignId: string, messageIndex: number): Observable<{ success: boolean; deletedIndex: number; remainingCount: number }> {
    console.log('[ChatService] Deleting message at index', messageIndex, 'from campaign', campaignId);
    return this.http.delete<{ success: boolean; deletedIndex: number; remainingCount: number }>(
      `${this.apiUrl}/saves/${campaignId}/messages/${messageIndex}`
    ).pipe(
      tap(res => console.log('[ChatService] Delete message response:', res)),
      catchError((error) => {
        console.error('[ChatService] Delete message error:', error);
        throw error;
      })
    );
  }

  /**
   * Delete all messages from a specific index onwards (for regeneration).
   * @param campaignId The campaign ID
   * @param fromIndex The starting index (inclusive) to delete from
   */
  deleteMessagesFromIndex(campaignId: string, fromIndex: number): Observable<{ success: boolean; deletedCount: number; remainingCount: number }> {
    console.log('[ChatService] Deleting messages from index', fromIndex, 'in campaign', campaignId);
    return this.http.delete<{ success: boolean; deletedCount: number; remainingCount: number }>(
      `${this.apiUrl}/saves/${campaignId}/messages`,
      { params: { fromIndex: fromIndex.toString() } }
    ).pipe(
      tap(res => console.log('[ChatService] Delete messages response:', res)),
      catchError((error) => {
        console.error('[ChatService] Delete messages error:', error);
        throw error;
      })
    );
  }
}
