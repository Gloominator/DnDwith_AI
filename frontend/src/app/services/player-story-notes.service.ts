import { Injectable, signal, WritableSignal } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

@Injectable({ providedIn: 'root' })
export class PlayerStoryNotesService {
	private readonly STORAGE_KEY = 'PLAYER_STORY_NOTES';
	private readonly MAX_LEN = 2000;

	private readonly storyNotesState: WritableSignal<string> = signal<string>('');
	private isDirty: boolean = false;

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
		this.storyNotesState.set(clamped);
		this.persist();
		// Do not mark dirty on init; we only send story notes when the user changes them
		this.isDirty = false;
	}

	storyNotes$() {
		return this.storyNotesState;
	}

	getStoryNotes(): string {
		return this.storyNotesState();
	}

	setStoryNotes(next: string): void {
		const clamped = this.clamp(next || '');
		// Only mark dirty when the value actually changes
		if (clamped !== this.storyNotesState()) {
			this.storyNotesState.set(clamped);
			this.persist();
			this.isDirty = true;
		}
	}

	consumeDirtyPayload(): { storyNotesUpdated: boolean; storyNotes: string } | null {
		if (!this.isDirty) return null;
		this.isDirty = false;
		return { storyNotesUpdated: true, storyNotes: this.storyNotesState() };
	}

	clear(): void {
		this.storyNotesState.set('');
		this.persist();
		this.isDirty = true;
	}

	private clamp(text: string): string {
		if (!text) return '';
		return text.length > this.MAX_LEN ? text.slice(0, this.MAX_LEN) : text;
	}

	private persist(): void {
		try {
			if (typeof localStorage !== 'undefined') {
				localStorage.setItem(this.getStorageKey(), this.storyNotesState());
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
}

