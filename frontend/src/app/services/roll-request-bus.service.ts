import { Injectable } from '@angular/core';
import { Subject } from 'rxjs';

export type RollMode = 'NORMAL' | 'ADVANTAGE' | 'DISADVANTAGE';

export type RollRequest =
	| { kind: 'skill'; key: string; mode: RollMode }
	| { kind: 'ability'; key: string; mode: RollMode }
	| { kind: 'savingThrow'; key: 'str'|'dex'|'con'|'int'|'wis'|'cha'; mode: RollMode }
	| { kind: 'initiative'; key: 'initiative'; mode: RollMode }
	| { kind: 'dice'; notation: string }
	| { kind: 'item'; id: string; mode: RollMode }
	| { kind: 'spell'; id: string; mode: RollMode };

@Injectable({ providedIn: 'root' })
export class RollRequestBusService {
	private readonly skillSubject = new Subject<{ key: string; mode: RollMode }>();
	private readonly abilitySubject = new Subject<{ key: string; mode: RollMode }>();
	private readonly savingThrowSubject = new Subject<{ key: 'str'|'dex'|'con'|'int'|'wis'|'cha'; mode: RollMode }>();
	private readonly initiativeSubject = new Subject<{ key: 'initiative'; mode: RollMode }>();
	private readonly diceSubject = new Subject<{ notation: string; mode: RollMode }>();
	private readonly itemSubject = new Subject<{ id: string; mode: RollMode }>();
	private readonly spellSubject = new Subject<{ id: string; mode: RollMode }>();
	private readonly debug = true;

	readonly onSkillRequested = this.skillSubject.asObservable();
	readonly onAbilityRequested = this.abilitySubject.asObservable();
	readonly onSavingThrowRequested = this.savingThrowSubject.asObservable();
	readonly onInitiativeRequested = this.initiativeSubject.asObservable();
	readonly onDiceRequested = this.diceSubject.asObservable();
	readonly onItemRequested = this.itemSubject.asObservable();
	readonly onSpellRequested = this.spellSubject.asObservable();

	requestSkill(key: string, mode: RollMode = 'NORMAL'): void {
		if (this.debug) console.log('[RollBus] requestSkill', { key, mode });
		this.skillSubject.next({ key, mode });
	}

	requestAbility(key: string, mode: RollMode = 'NORMAL'): void {
		if (this.debug) console.log('[RollBus] requestAbility', { key, mode });
		this.abilitySubject.next({ key, mode });
	}

	requestSavingThrow(key: 'str'|'dex'|'con'|'int'|'wis'|'cha', mode: RollMode = 'NORMAL'): void {
		if (this.debug) console.log('[RollBus] requestSavingThrow', { key, mode });
		this.savingThrowSubject.next({ key, mode });
	}

	requestInitiative(mode: RollMode = 'NORMAL'): void {
		if (this.debug) console.log('[RollBus] requestInitiative', { mode });
		this.initiativeSubject.next({ key: 'initiative', mode });
	}

	requestDice(notation: string, mode: RollMode = 'NORMAL'): void {
		if (!notation) return;
		if (this.debug) console.log('[RollBus] requestDice', { notation, mode });
		this.diceSubject.next({ notation, mode });
	}

	requestItem(id: string, mode: RollMode = 'NORMAL'): void {
		const norm = String(id || '').trim();
		if (!norm) return;
		if (this.debug) console.log('[RollBus] requestItem', { id: norm, mode });
		this.itemSubject.next({ id: norm, mode });
	}

	requestSpell(id: string, mode: RollMode = 'NORMAL'): void {
		const norm = String(id || '').trim();
		if (!norm) return;
		if (this.debug) console.log('[RollBus] requestSpell', { id: norm, mode });
		this.spellSubject.next({ id: norm, mode });
	}
} 