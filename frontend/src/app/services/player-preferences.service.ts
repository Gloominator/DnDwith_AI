import { Injectable, signal, WritableSignal } from '@angular/core';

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
		'Create a timestamp header with this format [HH:MM AM/PM (12H format)] | [Day of the Week], [Month] [Day], [Year] | [Current Location], using the Gregorian Calendar',
		'Timestamp Interactions',
		'- Dialogue: NPCs can reference the time of day, upcoming events, etc.',
		'- Travel: Account for travel time',
		'- Sleep: Account for sleep time. Elves trance for 4 hours a day'
	].join('\n');

	private readonly preferencesState: WritableSignal<string> = signal<string>('');
	private isDirty: boolean = false;

	constructor() {
		const stored = (typeof localStorage !== 'undefined') ? (localStorage.getItem(this.STORAGE_KEY) || '') : '';
		const initial = (stored && stored.length > 0) ? stored : this.defaultTemplate;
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
				localStorage.setItem(this.STORAGE_KEY, this.preferencesState());
			}
		} catch {}
	}
} 