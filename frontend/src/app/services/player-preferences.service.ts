import { Injectable, signal, WritableSignal, inject, Injector } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { Subject } from 'rxjs';
import { debounceTime, switchMap, filter } from 'rxjs/operators';

@Injectable({ providedIn: 'root' })
export class PlayerPreferencesService {
	private readonly STORAGE_KEY = 'PLAYER_PREFERENCES';
	private readonly MAX_LEN = 30000; // shared cap with synopsis at UI level
	private readonly DEBOUNCE_MS = 1500; // debounce backend saves

	private readonly defaultTemplate = [
		'Create a header in the format: [Current location]',
		'',
		'Example:',
		'[Neverwinter Docks, Drunken Monkey Inn]',
		'Message text goes here.',
		'',
		'DICE / SKILL-CHECK FLOW (PAUSE THE GAME):',
		'- When the player attempts any action with an uncertain outcome (attacks, saves, checks, contested actions, risky exploration), ask for the exact roll needed and END YOUR MESSAGE with that roll request.',
		'- DO NOT resolve the outcome until the player provides the roll result. Wait for their reply, then narrate consequences.',
		'- If DC isn\'t known, omit it. If the relevant ability/skill is ambiguous, ask a clarifying question.',
		'',
		'- If the player engages in combat, start a proper DND 5e combat, mentioning combatant CR. Monitor player level and make sure his opponents aren\'t pushovers, look at player\'s preferred adventure difficulty to determine combat difficulty.',
		'End story-related messages with 2 options what to do and 3) "your own idea"',
		'Example:',
		'1) ...',
		'2) ...',
		'3) Your own idea',
	].join('\n');

	private readonly preferencesState: WritableSignal<string> = signal<string>('');
	
	// Legacy dirty flag for piggybacking on chat (kept for backward compatibility during transition)
	private isDirty: boolean = false;
	
	// Backend sync
	private injector = inject(Injector);
	private saveSubject = new Subject<{ preferences: string; sessionId: string }>();
	private isHydrated = false;

	constructor(private session: SessionStorageService) {
		// Load initial value from localStorage (cache/fallback)
		const nsKey = this.getStorageKey();
		const readLocal = (key: string) => (typeof localStorage !== 'undefined') ? (localStorage.getItem(key) || '') : '';
		let initial = readLocal(nsKey);
		if (!initial) {
			// Migrate from legacy global key if present
			const legacy = readLocal(this.STORAGE_KEY);
			initial = legacy && legacy.length > 0 ? legacy : this.defaultTemplate;
		}
		const clamped = this.clamp(initial);
		this.preferencesState.set(clamped);
		this.persistLocal();
		// Do not mark dirty on init; we only send preferences when the user changes them
		this.isDirty = false;

		// Setup debounced backend save
		this.setupBackendSync();
	}

	private setupBackendSync(): void {
		this.saveSubject.pipe(
			debounceTime(this.DEBOUNCE_MS),
			filter(({ sessionId }) => {
				const currentSessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
				const isValid = !!sessionId && sessionId.length > 0;
				const isSameSession = sessionId === currentSessionId;
				console.log('[PREFS_DEBUG] Backend sync filter - capturedSessionId:', sessionId, 'currentSessionId:', currentSessionId, 'isSameSession:', isSameSession);
				if (!isValid) {
					console.warn('[PREFS_DEBUG] ⚠️ Skipping backend save - no valid session captured');
					return false;
				}
				if (!isSameSession) {
					console.warn('[PREFS_DEBUG] ⚠️ Skipping backend save - session changed (would save to wrong campaign)');
					return false;
				}
				return true;
			}),
			switchMap(async ({ preferences, sessionId }) => {
				console.log('[PREFS_DEBUG] 🔄 Attempting backend save, prefsLen:', preferences?.length, 'sessionId:', sessionId);
				try {
					// Lazy-load ChatService to avoid circular dependency
					const { ChatService } = await import('../api/chat.service');
					const chatService = this.injector.get(ChatService);
					const result = await chatService.updatePreferencesForSession(preferences, sessionId).toPromise();
					console.log('[PREFS_DEBUG] Backend save result:', result);
					return result;
				} catch (e: any) {
					// Handle 404 specifically - this means campaign doesn't exist yet (expected during new campaign flow)
					const status = e?.status || e?.error?.status;
					if (status === 404) {
						console.warn('[PREFS_DEBUG] ⚠️ Backend save got 404 - campaign does not exist yet (this is normal during new campaign creation)');
						return { success: false, error: 'Campaign not yet created', is404: true };
					}
					console.error('[PREFS_DEBUG] ❌ Failed to save preferences to backend:', e);
					return null;
				}
			})
		).subscribe({
			next: (result) => {
				if (result?.success) {
					console.log('[PREFS_DEBUG] ✅ Preferences saved to backend successfully');
				} else if (result) {
					console.warn('[PREFS_DEBUG] ⚠️ Backend save returned non-success:', result);
				}
			},
			error: (err) => console.error('[PREFS_DEBUG] ❌ Backend sync subscription error:', err)
		});
	}

	private hasValidSession(): boolean {
		try {
			const sid = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
			return !!sid && sid.length > 0;
		} catch {
			return false;
		}
	}

	preferences$() {
		return this.preferencesState;
	}

	getPreferences(): string {
		return this.preferencesState();
	}

	/**
	 * Set preferences - updates local state, localStorage cache, and triggers backend save.
	 * @param next The new preferences string
	 * @param fromBackend If true, skip backend save (used during hydration)
	 */
	setPreferences(next: string, fromBackend: boolean = false): void {
		const clamped = this.clamp(next || '');
		const changed = clamped !== this.preferencesState();
		const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
		console.log('[PREFS_DEBUG] setPreferences called - fromBackend:', fromBackend, 'changed:', changed, 'len:', clamped?.length, 'sessionId:', sessionId);
		
		// Only process when the value actually changes
		if (changed) {
			this.preferencesState.set(clamped);
			this.persistLocal();
			
			if (!fromBackend) {
				// User edit - mark dirty for legacy piggyback and trigger backend save
				this.isDirty = true;
				console.log('[PREFS_DEBUG] 📤 Queueing backend save (user edit) with captured sessionId:', sessionId);
				this.saveSubject.next({ preferences: clamped, sessionId });
			} else {
				console.log('[PREFS_DEBUG] ⏭️ Skipping backend save (fromBackend=true)');
			}
		}
	}

	/**
	 * Hydrate preferences from backend campaign data.
	 * Called when loading a campaign or switching sessions.
	 */
	hydrateFromBackend(preferences: string | null | undefined): void {
		const value = preferences ?? this.defaultTemplate;
		console.log('[PREFS_DEBUG] 📥 hydrateFromBackend called - received len:', preferences?.length ?? 'null/undefined', '-> using len:', value.length);
		console.log('[PREFS_DEBUG] hydrateFromBackend preview:', value?.substring(0, 100) + '...');
		this.setPreferences(value, true);
		this.isHydrated = true;
		this.isDirty = false;
		console.log('[PREFS_DEBUG] ✅ Hydration complete, isHydrated:', this.isHydrated);
	}

	/**
	 * Check if preferences have been hydrated from backend.
	 */
	hasHydrated(): boolean {
		return this.isHydrated;
	}

	/**
	 * Reset hydration state (e.g., when starting a new campaign).
	 */
	resetHydration(): void {
		this.isHydrated = false;
	}

	/**
	 * Legacy: Consume dirty payload for piggybacking on chat messages.
	 * @deprecated Use backend sync instead; kept for backward compatibility during transition.
	 */
	consumeDirtyPayload(): { preferencesUpdated: boolean; preferences: string } | null {
		if (!this.isDirty) return null;
		this.isDirty = false;
		return { preferencesUpdated: true, preferences: this.preferencesState() };
	}

	/**
	 * Force save to backend immediately (bypassing debounce).
	 * Useful for explicit "save" button clicks.
	 */
	async forceSaveToBackend(): Promise<boolean> {
		if (!this.hasValidSession()) {
			console.warn('[PlayerPreferencesService] Cannot force save - no valid session');
			return false;
		}
		try {
			const { ChatService } = await import('../api/chat.service');
			const chatService = this.injector.get(ChatService);
			const result = await chatService.updatePreferences(this.preferencesState()).toPromise();
			if (result?.success) {
				console.log('[PlayerPreferencesService] Force save successful');
				this.isDirty = false;
				return true;
			}
			console.warn('[PlayerPreferencesService] Force save failed:', result?.error);
			return false;
		} catch (e) {
			console.error('[PlayerPreferencesService] Force save error:', e);
			return false;
		}
	}

	private clamp(text: string): string {
		if (!text) return '';
		return text.length > this.MAX_LEN ? text.slice(0, this.MAX_LEN) : text;
	}

	private persistLocal(): void {
		try {
			if (typeof localStorage !== 'undefined') {
				localStorage.setItem(this.getStorageKey(), this.preferencesState());
			}
		} catch {}
	}

	private getStorageKey(): string {
		try {
			const sid = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
			return sid ? `${this.STORAGE_KEY}::${sid}` : this.STORAGE_KEY;
		} catch {
			return this.STORAGE_KEY;
		}
	}

	// Reset preferences to default template for current session namespace
	resetToDefault(): void {
		const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
		const clamped = this.clamp(this.defaultTemplate);
		this.preferencesState.set(clamped);
		this.persistLocal();
		this.isDirty = true;
		this.saveSubject.next({ preferences: clamped, sessionId });
	}

	getDefaultTemplate(): string {
		return this.defaultTemplate;
	}

	/**
	 * Clear local state (for new campaign start).
	 */
	clearForNewCampaign(): void {
		this.preferencesState.set(this.defaultTemplate);
		this.persistLocal();
		this.isDirty = false;
		this.isHydrated = false;
	}
}
