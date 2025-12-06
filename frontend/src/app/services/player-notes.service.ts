import { Injectable, signal, WritableSignal, inject, Injector } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { Subject } from 'rxjs';
import { debounceTime, switchMap, filter } from 'rxjs/operators';

@Injectable({ providedIn: 'root' })
export class PlayerNotesService {
	private readonly STORAGE_KEY = 'PLAYER_NOTES';
	private readonly MAX_LEN = 10000;
	private readonly DEBOUNCE_MS = 1500; // debounce backend saves

	private readonly notesState: WritableSignal<string> = signal<string>('');
	
	// Legacy dirty flag for piggybacking on chat (kept for backward compatibility)
	private isDirty: boolean = false;
	
	// Backend sync
	private injector = inject(Injector);
	private saveSubject = new Subject<{ notes: string; sessionId: string }>();
	private isHydrated = false;

	constructor(private session: SessionStorageService) {
		// Prefer namespaced key for this session; fallback to legacy global key for migration
		const nsKey = this.getStorageKey();
		const readLocal = (key: string) => (typeof localStorage !== 'undefined') ? (localStorage.getItem(key) || '') : '';
		let initial = readLocal(nsKey);
		if (!initial) {
			// Migrate from legacy global key if present
			const legacy = readLocal(this.STORAGE_KEY);
			initial = legacy && legacy.length > 0 ? legacy : '';
		}
		const clamped = this.clamp(initial);
		this.notesState.set(clamped);
		this.persistLocal();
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
				console.log('[NOTES_DEBUG] Backend sync filter - capturedSessionId:', sessionId, 'currentSessionId:', currentSessionId, 'isSameSession:', isSameSession);
				if (!isValid) {
					console.warn('[NOTES_DEBUG] ⚠️ Skipping backend save - no valid session captured');
					return false;
				}
				if (!isSameSession) {
					console.warn('[NOTES_DEBUG] ⚠️ Skipping backend save - session changed (would save to wrong campaign)');
					return false;
				}
				return true;
			}),
			switchMap(async ({ notes, sessionId }) => {
				console.log('[NOTES_DEBUG] 🔄 Attempting backend save, notesLen:', notes?.length, 'sessionId:', sessionId);
				try {
					const { ChatService } = await import('../api/chat.service');
					const chatService = this.injector.get(ChatService);
					const result = await chatService.updatePlayerNotesForSession(notes, sessionId).toPromise();
					console.log('[NOTES_DEBUG] Backend save result:', result);
					return result;
				} catch (e: any) {
					// Handle 404 specifically - this means campaign doesn't exist yet (expected during new campaign flow)
					const status = e?.status || e?.error?.status;
					if (status === 404) {
						console.warn('[NOTES_DEBUG] ⚠️ Backend save got 404 - campaign does not exist yet (this is normal during new campaign creation)');
						return { success: false, error: 'Campaign not yet created', is404: true };
					}
					console.error('[NOTES_DEBUG] ❌ Failed to save player notes to backend:', e);
					return null;
				}
			})
		).subscribe({
			next: (result) => {
				if (result?.success) {
					console.log('[NOTES_DEBUG] ✅ Player notes saved to backend successfully');
				} else if (result) {
					console.warn('[NOTES_DEBUG] ⚠️ Backend save returned non-success:', result);
				}
			},
			error: (err) => console.error('[NOTES_DEBUG] ❌ Backend sync subscription error:', err)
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

	notes$() {
		return this.notesState;
	}

	getNotes(): string {
		return this.notesState();
	}

	/**
	 * Set notes - updates local state, localStorage cache, and triggers backend save.
	 * @param next The new notes string
	 * @param fromBackend If true, skip backend save (used during hydration)
	 */
	setNotes(next: string, fromBackend: boolean = false): void {
		const clamped = this.clamp(next || '');
		const changed = clamped !== this.notesState();
		const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
		console.log('[NOTES_DEBUG] setNotes called - fromBackend:', fromBackend, 'changed:', changed, 'len:', clamped?.length, 'sessionId:', sessionId);
		
		if (changed) {
			this.notesState.set(clamped);
			this.persistLocal();
			
			if (!fromBackend) {
				this.isDirty = true;
				console.log('[NOTES_DEBUG] 📤 Queueing backend save (user edit) with captured sessionId:', sessionId);
				this.saveSubject.next({ notes: clamped, sessionId });
			} else {
				console.log('[NOTES_DEBUG] ⏭️ Skipping backend save (fromBackend=true)');
			}
		}
	}

	/**
	 * Hydrate notes from backend campaign data.
	 */
	hydrateFromBackend(playerNotes: string | null | undefined): void {
		const value = playerNotes ?? '';
		console.log('[NOTES_DEBUG] 📥 hydrateFromBackend called - received len:', playerNotes?.length ?? 'null/undefined');
		this.setNotes(value, true);
		this.isHydrated = true;
		this.isDirty = false;
		console.log('[NOTES_DEBUG] ✅ Hydration complete');
	}

	hasHydrated(): boolean {
		return this.isHydrated;
	}

	resetHydration(): void {
		this.isHydrated = false;
	}

	/**
	 * Legacy: Consume dirty payload for piggybacking on chat messages.
	 * @deprecated Use backend sync instead
	 */
	consumeDirtyPayload(): { playerNotesUpdated: boolean; playerNotes: string } | null {
		if (!this.isDirty) return null;
		this.isDirty = false;
		return { playerNotesUpdated: true, playerNotes: this.notesState() };
	}

	async forceSaveToBackend(): Promise<boolean> {
		if (!this.hasValidSession()) {
			console.warn('[NOTES_DEBUG] Cannot force save - no valid session');
			return false;
		}
		try {
			const { ChatService } = await import('../api/chat.service');
			const chatService = this.injector.get(ChatService);
			const result = await chatService.updatePlayerNotes(this.notesState()).toPromise();
			if (result?.success) {
				console.log('[NOTES_DEBUG] Force save successful');
				this.isDirty = false;
				return true;
			}
			return false;
		} catch (e) {
			console.error('[NOTES_DEBUG] Force save error:', e);
			return false;
		}
	}

	clear(): void {
		const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
		this.notesState.set('');
		this.persistLocal();
		this.isDirty = true;
		this.saveSubject.next({ notes: '', sessionId });
	}

	private clamp(text: string): string {
		if (!text) return '';
		return text.length > this.MAX_LEN ? text.slice(0, this.MAX_LEN) : text;
	}

	private persistLocal(): void {
		try {
			if (typeof localStorage !== 'undefined') {
				localStorage.setItem(this.getStorageKey(), this.notesState());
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

	clearForNewCampaign(): void {
		this.notesState.set('');
		this.persistLocal();
		this.isDirty = false;
		this.isHydrated = false;
	}
}
