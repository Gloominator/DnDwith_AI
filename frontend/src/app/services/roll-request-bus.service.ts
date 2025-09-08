import { Injectable } from '@angular/core';
import { Subject } from 'rxjs';

export type RollMode = 'NORMAL' | 'ADVANTAGE' | 'DISADVANTAGE';

export type RollRequest =
	| { kind: 'skill'; key: string; mode: RollMode }
	| { kind: 'ability'; key: string; mode: RollMode };

@Injectable({ providedIn: 'root' })
export class RollRequestBusService {
	private readonly skillSubject = new Subject<{ key: string; mode: RollMode }>();
	private readonly abilitySubject = new Subject<{ key: string; mode: RollMode }>();
	private readonly debug = true;

	readonly onSkillRequested = this.skillSubject.asObservable();
	readonly onAbilityRequested = this.abilitySubject.asObservable();

	requestSkill(key: string, mode: RollMode = 'NORMAL'): void {
		if (this.debug) console.log('[RollBus] requestSkill', { key, mode });
		this.skillSubject.next({ key, mode });
	}

	requestAbility(key: string, mode: RollMode = 'NORMAL'): void {
		if (this.debug) console.log('[RollBus] requestAbility', { key, mode });
		this.abilitySubject.next({ key, mode });
	}
} 