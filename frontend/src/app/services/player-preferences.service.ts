import { Injectable, signal, WritableSignal } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

@Injectable({ providedIn: 'root' })
export class PlayerPreferencesService {
	private readonly STORAGE_KEY = 'PLAYER_PREFERENCES';
    private readonly MAX_LEN = 60000; // shared cap with synopsis at UI level

	private readonly defaultTemplate = [
		'Make sure to make NPC names unique by giving them a name that fits their personality and the race of the NPC. Avoid names for new NPCs that are already listed in my notes. ',
		'',
		'FORBIDDEN NPC NAMES:',
		'- Lyra',
		'- Lira',
		'- Elara',
		'- Kael',
		'- Kaelen',
		'',
		'Create a timestamp header in the format: [HH:MM] | Day [number] | [Current location],',
		'Leave one blank line after the timestamp, then write the message.',
		'Example:',
		'[09:00] | Day 1 | Neverwinter Docks, Drunken Monkey Inn',
		'',
		'Message text goes here.',
		'',
		'- Adventure starts on day 1',
		'- Account for travel time',
		'- Account for sleep time.',
		
		'',
		'- Any challenges try to make into skill checks. When you ask the player for a skillcheck, end your message with it and pause the game until the player tells you what they rolled',
		'- Speak A2 English, avoid hard words',
		'- If the player engages in combat, start a proper DND 5e combat with combatant stats. Monitor player level and make sure his opponents aren\'t pushovers, look at player\'s preferred adventure difficulty to determine combat difficulty. Separate combatant descriptions from the rest of your message with 2 empty lines for better readability.',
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