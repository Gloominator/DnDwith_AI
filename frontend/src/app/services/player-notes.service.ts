import { Injectable, signal, WritableSignal } from '@angular/core';
import { SessionStorageService } from './session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

@Injectable({ providedIn: 'root' })
export class PlayerNotesService {
	private readonly STORAGE_KEY = 'PLAYER_NOTES';
	private readonly MAX_LEN = 10000;

	private readonly notesState: WritableSignal<string> = signal<string>('');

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
}
