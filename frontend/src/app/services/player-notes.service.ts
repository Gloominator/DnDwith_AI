import { Injectable, signal, WritableSignal } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class PlayerNotesService {
	private readonly STORAGE_KEY = 'PLAYER_NOTES';
	private readonly MAX_LEN = 10000;

	private readonly notesState: WritableSignal<string> = signal<string>('');

	constructor() {
		const stored = (typeof localStorage !== 'undefined') ? (localStorage.getItem(this.STORAGE_KEY) || '') : '';
		const initial = stored && stored.length > 0 ? stored : '';
		this.notesState.set(this.clamp(initial));
		this.persist();
	}

	notes$() {
		return this.notesState;
	}

	getNotes(): string {
		return this.notesState();
	}

	setNotes(next: string): void {
		const clamped = this.clamp(next || '');
		this.notesState.set(clamped);
		this.persist();
	}

	clear(): void {
		this.notesState.set('');
		this.persist();
	}

	private clamp(text: string): string {
		if (!text) return '';
		return text.length > this.MAX_LEN ? text.slice(0, this.MAX_LEN) : text;
	}

	private persist(): void {
		try {
			if (typeof localStorage !== 'undefined') {
				localStorage.setItem(this.STORAGE_KEY, this.notesState());
			}
		} catch {}
	}
} 