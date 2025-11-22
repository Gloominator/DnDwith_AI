import { Injectable, signal, WritableSignal } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

@Injectable({ providedIn: 'root' })
export class PlayerPreferencesService {
	private readonly STORAGE_KEY = 'PLAYER_PREFERENCES';
    private readonly MAX_LEN = 60000; // shared cap with synopsis at UI level

	private readonly defaultTemplate = [
		'Make sure to make NPC names unique by giving them a name that fits their personality and the race of the NPC. Avoid names for new NPCs and using words that are already listed in my notes. ',
		'',
		'FORBIDDEN NPC NAMES:',
		'- Lyra',
		'- Lira',
		'- Elara',
		'- Kael',
		'- Kaelen',
		'- Pip',
		'- Borin',
		'',
		'Forbidden words:',
		'- ozone',
		
		'Create a header in the format: [Current location]',
		
		'Example:',
		'[Neverwinter Docks, Drunken Monkey Inn]',
		'Message text goes here.',
		'',			
		'DICE / SKILL-CHECK FLOW (PAUSE THE GAME):',
		'- When the player attempts any action with an uncertain outcome (attacks, saves, checks, contested actions, risky exploration), ask for the exact roll needed and END YOUR MESSAGE with that roll request.',
		'- DO NOT resolve the outcome until the player provides the roll result. Wait for their reply, then narrate consequences.',
		'- If DC isn’t known, omit it. If the relevant ability/skill is ambiguous, ask a clarifying question.',
		
		'- If the player engages in combat, start a proper DND 5e combat, mentioning combatant CR. Monitor player level and make sure his opponents aren\'t pushovers, look at player\'s preferred adventure difficulty to determine combat difficulty.',
		'End story-related messages with 3 options what to do and 4 "your own idea"',
		'Example:',
		'-  1: ...',
		'-  2: ...',
		'-  3: ...',
		'-  4: Your own idea',
		
	].join('\n');

	private readonly preferencesState: WritableSignal<string> = signal<string>('');
	private isDirty: boolean = false;

	constructor(private session: SessionStorageService) {
		// Prefer namespaced key for this session; fallback to legacy global key for migration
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
		this.persist();
		// Do not mark dirty on init; we only send preferences when the user changes them
		this.isDirty = false;
	}

	preferences$() {
		return this.preferencesState;
	}

	getPreferences(): string {
		return this.preferencesState();
	}

	setPreferences(next: string): void {
		const clamped = this.clamp(next || '');
		// Only mark dirty when the value actually changes
		if (clamped !== this.preferencesState()) {
			this.preferencesState.set(clamped);
			this.persist();
			this.isDirty = true;
		}
	}

	consumeDirtyPayload(): { preferencesUpdated: boolean; preferences: string } | null {
		if (!this.isDirty) return null;
		this.isDirty = false;
		return { preferencesUpdated: true, preferences: this.preferencesState() };
	}

	private clamp(text: string): string {
		if (!text) return '';
		return text.length > this.MAX_LEN ? text.slice(0, this.MAX_LEN) : text;
	}

	private persist(): void {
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
		const clamped = this.clamp(this.defaultTemplate);
		this.preferencesState.set(clamped);
		this.persist();
		this.isDirty = true;
	}
} 