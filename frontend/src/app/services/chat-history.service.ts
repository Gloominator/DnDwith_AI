import { Injectable, signal, WritableSignal, inject, Injector } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { Subject, Observable } from 'rxjs';
import { debounceTime, switchMap, filter } from 'rxjs/operators';
import { ChatMessage } from '../api/chat.service';

/**
 * ChatHistoryService - Backend-authoritative chat history management
 * 
 * This service manages chat messages with backend as the source of truth.
 * - Auto-saves to backend with debouncing when messages change
 * - Uses hydrateFromBackend() when loading campaign data (prevents save-on-load loops)
 * - Keeps localStorage only as cache/fallback for offline resilience
 * - Backend is ALWAYS the source of truth; frontend never overrides backend data
 */
@Injectable({ providedIn: 'root' })
export class ChatHistoryService {
	private readonly STORAGE_KEY = sessionStorageKeys.MESSAGES_HISTORY;
	private readonly SESSION0_KEY = sessionStorageKeys.SESSION0_HISTORY;
	private readonly DEBOUNCE_MS = 1500; // debounce backend saves

	// Reactive state for messages
	private readonly messagesState: WritableSignal<ChatMessage[]> = signal<ChatMessage[]>([]);
	
	// Flag to track if we're in session-zero mode
	private sessionZeroMode = false;
	
	// Backend sync
	private injector = inject(Injector);
	private saveSubject = new Subject<{ messages: ChatMessage[]; sessionId: string }>();
	private isHydrated = false;
	private isHydrating = false; // Prevents saves during hydration
	
	// Event emitter for when backend save completes successfully
	// Components can subscribe to trigger post-save actions (like summarization)
	private backendSaveCompleteSubject = new Subject<{ messageCount: number; sessionId: string }>();

	constructor(private session: SessionStorageService) {
		// Initialize from localStorage if available (cache/fallback)
		this.loadFromLocalCache();
		
		// Setup debounced backend save
		this.setupBackendSync();
	}

	private loadFromLocalCache(): void {
		try {
			const key = this.getCurrentStorageKey();
			const cached = typeof localStorage !== 'undefined' ? localStorage.getItem(key) : null;
			if (cached) {
				const parsed = JSON.parse(cached);
				if (Array.isArray(parsed)) {
					this.messagesState.set(parsed);
					console.log('[CHAT_HISTORY_DEBUG] Loaded', parsed.length, 'messages from localStorage cache');
				}
			}
		} catch (e) {
			console.warn('[CHAT_HISTORY_DEBUG] Failed to load from localStorage:', e);
		}
	}

	private setupBackendSync(): void {
		this.saveSubject.pipe(
			debounceTime(this.DEBOUNCE_MS),
			filter(({ sessionId }) => {
				if (this.isHydrating) {
					console.log('[CHAT_HISTORY_DEBUG] ⏭️ Skipping backend save - currently hydrating');
					return false;
				}
				const currentSessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID);
				const isValid = !!sessionId && sessionId.length > 0;
				const isSameSession = sessionId === currentSessionId;
				console.log('[CHAT_HISTORY_DEBUG] Backend sync filter - capturedSessionId:', sessionId, 'currentSessionId:', currentSessionId, 'isSameSession:', isSameSession);
				if (!isValid) {
					console.warn('[CHAT_HISTORY_DEBUG] ⚠️ Skipping backend save - no valid session captured');
					return false;
				}
				if (!isSameSession) {
					console.warn('[CHAT_HISTORY_DEBUG] ⚠️ Skipping backend save - session changed (would save to wrong campaign)');
					return false;
				}
				return true;
			}),
			switchMap(async ({ messages, sessionId }) => {
				console.log('[CHAT_HISTORY_DEBUG] 🔄 Attempting backend save, messageCount:', messages?.length, 'sessionId:', sessionId);
				try {
					const { ChatService } = await import('../api/chat.service');
					const chatService = this.injector.get(ChatService);
					const result = await chatService.updateChatHistoryForSession(messages, sessionId).toPromise();
					console.log('[CHAT_HISTORY_DEBUG] Backend save result:', result);
					return result;
				} catch (e: any) {
					// Handle 404 specifically - this means campaign doesn't exist yet (expected during new campaign flow)
					const status = e?.status || e?.error?.status;
					if (status === 404) {
						console.warn('[CHAT_HISTORY_DEBUG] ⚠️ Backend save got 404 - campaign does not exist yet (this is normal during new campaign creation)');
						return { success: false, error: 'Campaign not yet created', is404: true };
					}
					console.error('[CHAT_HISTORY_DEBUG] ❌ Failed to save chat history to backend:', e);
					return null;
				}
			})
		).subscribe({
			next: (result: any) => {
				if (result?.success) {
					console.log('[CHAT_HISTORY_DEBUG] ✅ Chat history saved to backend successfully');
					// Emit save complete event so components can trigger post-save actions
					const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
					const messageCount = result?.messageCount ?? this.messagesState().length;
					console.log('[CHAT_HISTORY_DEBUG] 📢 Emitting backendSaveComplete event, messageCount:', messageCount);
					this.backendSaveCompleteSubject.next({ messageCount, sessionId });
				} else if (result) {
					console.warn('[CHAT_HISTORY_DEBUG] ⚠️ Backend save returned non-success:', result);
				}
			},
			error: (err) => console.error('[CHAT_HISTORY_DEBUG] ❌ Backend sync subscription error:', err)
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

	private getCurrentStorageKey(): string {
		return this.sessionZeroMode ? this.SESSION0_KEY : this.STORAGE_KEY;
	}

	// ==================== Public API ====================

	/**
	 * Get reactive signal for messages
	 */
	messages$() {
		return this.messagesState;
	}

	/**
	 * Observable that emits when a backend save completes successfully.
	 * Components can subscribe to trigger post-save actions (e.g., summarization).
	 */
	onBackendSaveComplete(): Observable<{ messageCount: number; sessionId: string }> {
		return this.backendSaveCompleteSubject.asObservable();
	}

	/**
	 * Get current messages array
	 */
	getMessages(): ChatMessage[] {
		return this.messagesState();
	}

	/**
	 * Set session-zero mode (affects which storage key is used)
	 */
	setSessionZeroMode(enabled: boolean): void {
		if (this.sessionZeroMode !== enabled) {
			this.sessionZeroMode = enabled;
			this.loadFromLocalCache(); // Reload from appropriate cache
			console.log('[CHAT_HISTORY_DEBUG] Session zero mode set to:', enabled);
		}
	}

	/**
	 * Add a single message to history.
	 * Updates local state, localStorage cache, and triggers backend save.
	 */
	addMessage(message: ChatMessage): void {
		const current = [...this.messagesState()];
		current.push({ role: message.role, content: message.content });
		this.setMessages(current, false);
	}

	/**
	 * Set all messages.
	 * @param messages The new messages array
	 * @param fromBackend If true, skip backend save (used during hydration)
	 */
	setMessages(messages: ChatMessage[], fromBackend: boolean = false): void {
		// Normalize messages to only include role and content
		const normalized = (messages || []).map(m => ({ role: m.role, content: m.content }));
		const sessionId = this.session.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID) || '';
		
		console.log('[CHAT_HISTORY_DEBUG] setMessages called - fromBackend:', fromBackend, 'count:', normalized.length, 'sessionId:', sessionId);
		
		this.messagesState.set(normalized);
		this.persistToLocalCache(normalized);
		
		if (!fromBackend && !this.isHydrating) {
			console.log('[CHAT_HISTORY_DEBUG] 📤 Queueing backend save (user/app edit) with captured sessionId:', sessionId);
			this.saveSubject.next({ messages: normalized, sessionId });
		} else {
			console.log('[CHAT_HISTORY_DEBUG] ⏭️ Skipping backend save (fromBackend=true or isHydrating)');
		}
	}

	/**
	 * Hydrate messages from backend campaign data.
	 * Called when loading a campaign - backend is ALWAYS the source of truth.
	 */
	hydrateFromBackend(messages: ChatMessage[] | null | undefined): void {
		this.isHydrating = true;
		const normalized = Array.isArray(messages) 
			? messages.map(m => ({ role: m.role, content: m.content }))
			: [];
		
		console.log('[CHAT_HISTORY_DEBUG] 📥 hydrateFromBackend called - received count:', messages?.length ?? 'null/undefined');
		
		// Backend is ALWAYS the source of truth - override local state
		this.messagesState.set(normalized);
		this.persistToLocalCache(normalized);
		
		this.isHydrated = true;
		this.isHydrating = false;
		console.log('[CHAT_HISTORY_DEBUG] ✅ Hydration complete, messageCount:', normalized.length);
	}

	/**
	 * Check if messages have been hydrated from backend.
	 */
	hasHydrated(): boolean {
		return this.isHydrated;
	}

	/**
	 * Reset hydration state (call when starting a new campaign).
	 */
	resetHydration(): void {
		this.isHydrated = false;
		this.isHydrating = false;
	}

	/**
	 * Force an immediate save to backend (bypasses debounce).
	 */
	async forceSaveToBackend(): Promise<boolean> {
		if (!this.hasValidSession()) {
			console.warn('[CHAT_HISTORY_DEBUG] Cannot force save - no valid session');
			return false;
		}
		try {
			const { ChatService } = await import('../api/chat.service');
			const chatService = this.injector.get(ChatService);
			const result = await chatService.updateChatHistory(this.messagesState()).toPromise();
			if (result?.success) {
				console.log('[CHAT_HISTORY_DEBUG] Force save successful');
				return true;
			}
			return false;
		} catch (e) {
			console.error('[CHAT_HISTORY_DEBUG] Force save error:', e);
			return false;
		}
	}

	/**
	 * Clear all messages.
	 */
	clear(): void {
		this.messagesState.set([]);
		this.persistToLocalCache([]);
		// Don't trigger backend save on clear - this is usually called
		// when starting a new campaign, and new campaign will get a fresh save
	}

	/**
	 * Clear messages for a new campaign (resets hydration state too).
	 */
	clearForNewCampaign(): void {
		this.messagesState.set([]);
		this.persistToLocalCache([]);
		this.isHydrated = false;
		this.isHydrating = false;
		console.log('[CHAT_HISTORY_DEBUG] Cleared for new campaign');
	}

	/**
	 * Delete a message at a specific index.
	 */
	deleteMessageAt(index: number): void {
		const current = [...this.messagesState()];
		if (index >= 0 && index < current.length) {
			current.splice(index, 1);
			this.setMessages(current, false);
		}
	}

	/**
	 * Delete all messages from a specific index onwards.
	 */
	deleteMessagesFrom(fromIndex: number): void {
		const current = [...this.messagesState()];
		if (fromIndex >= 0 && fromIndex < current.length) {
			const remaining = current.slice(0, fromIndex);
			this.setMessages(remaining, false);
		}
	}

	/**
	 * Update a message at a specific index.
	 */
	updateMessageAt(index: number, content: string): void {
		const current = [...this.messagesState()];
		if (index >= 0 && index < current.length) {
			current[index] = { ...current[index], content };
			this.setMessages(current, false);
		}
	}

	// ==================== Private Helpers ====================

	private persistToLocalCache(messages: ChatMessage[]): void {
		try {
			if (typeof localStorage !== 'undefined') {
				const key = this.getCurrentStorageKey();
				localStorage.setItem(key, JSON.stringify(messages));
			}
		} catch (e) {
			console.warn('[CHAT_HISTORY_DEBUG] Failed to persist to localStorage:', e);
		}
	}
}

