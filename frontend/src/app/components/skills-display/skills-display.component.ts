import { Component, computed, EventEmitter, Output, input, WritableSignal, signal, inject } from '@angular/core';
import { CommonModule, NgIf } from '@angular/common';
import { ButtonModule } from 'primeng/button';
import { TooltipModule } from 'primeng/tooltip';
import { RollEvent } from '../../shared/interfaces/dice-roll';
import {
  RollOptionsPanelComponent,
  RollState, RollStateEnum
} from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { RollExtraToggle } from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { ConfirmPopup, ConfirmPopupModule } from 'primeng/confirmpopup';
import { ConfirmationService, MessageService } from 'primeng/api';
import { SkillEditorComponent } from './skill-editor/skill-editor.component';
import { DialogService } from 'primeng/dynamicdialog';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RollRequestBusService, RollMode } from '../../services/roll-request-bus.service';

interface Skill {
  key: string;
  name: string;
  ability: string;
  modifier: number;
  proficient: boolean;
  doubleprof?: boolean;
}

@Component({
  selector: 'app-skills-display',
  standalone: true,
  imports: [CommonModule, NgIf, ButtonModule, TooltipModule, ConfirmPopup, ConfirmPopupModule, RollOptionsPanelComponent],
  templateUrl: './skills-display.component.html',
  styleUrls: ['./skills-display.component.scss'],
  providers: [
    ConfirmationService,
    MessageService,
    DialogService
  ]
})
export class SkillsDisplayComponent {
  skillsData = input<{ [key: string]: { proficient: boolean; doubleprof?: boolean } | boolean } | null>(null);
  private selectedMode: WritableSignal<string> = signal(RollStateEnum.NORMAL);
  abilityModifiers = input<{ [key: string]: number }>({});
  proficiencyBonus = input<number>(0);
  selectedItem: WritableSignal<Skill> = signal(null);
  private confirmationService: ConfirmationService = inject(ConfirmationService);
  private messageService: MessageService = inject(MessageService);
  @Output() skillCheck = new EventEmitter<RollEvent>();
  private dialogService = inject(DialogService);
  private playerCardStateService = inject(PlayerCardStateService);
  private destroyRef = inject(DestroyRef);
  private rollBus = inject(RollRequestBusService);
  private readonly skillAbilityMap: { [key: string]: string } = {
    acrobatics: 'dex', animal_handling: 'wis', arcana: 'int', athletics: 'str',
    deception: 'cha', history: 'int', insight: 'wis', intimidation: 'cha',
    investigation: 'int', medicine: 'wis', nature: 'int', perception: 'wis',
    performance: 'cha', persuasion: 'cha', religion: 'int', sleight_of_hand: 'dex',
    stealth: 'dex', survival: 'wis'
  };
  readonly skills = computed<Skill[]>(() => {
    const skills = this.skillsData();
    const modifiers = this.abilityModifiers();
    const profBonus = this.proficiencyBonus();

    if (!skills || !modifiers) return [];

    return Object.keys(this.skillAbilityMap).map(key => {
      const abilityKey = this.skillAbilityMap[key];
      const abilityMod = modifiers[abilityKey] ?? 0;
      const raw = (skills as any)[key];
      const isProficient = typeof raw === 'boolean' ? raw : (raw?.proficient ?? false);
      const isDouble = typeof raw === 'boolean' ? false : (raw?.doubleprof ?? false);

      const proficiencyComponent = isProficient ? (isDouble ? (profBonus * 2) : profBonus) : 0;
      let totalBonus = abilityMod + proficiencyComponent;

      // Apply SHAPESHIFT skill floor if present; if floor wins, do not add PB again here
      try {
        const floors: any = (this as any).playerCardStateService?.shapeshiftFloors$?.();
        const floor = typeof floors?.skills?.[key] === 'number' ? Number(floors.skills[key]) : undefined;
        if (typeof floor === 'number') {
          totalBonus = Math.max(totalBonus, floor);
        }
      } catch {}

      return {
        key: key,
        name: key.replace(/_/g, ' ').replace(/\b\w/g, l => l.toUpperCase()),
        ability: abilityKey.toUpperCase(),
        modifier: totalBonus,
        proficient: isProficient,
        doubleprof: isDouble
      };
    });
  });

  // Whether a skill display is being overridden by shapeshift
  isSkillShapeshifted(skillKey: string): boolean {
    try {
      const modifiers = this.abilityModifiers();
      const profBonus = this.proficiencyBonus();
      const abilityKey = this.skillAbilityMap[skillKey];
      const abilityMod = modifiers[abilityKey] ?? 0;
      const raw = (this.skillsData() as any)?.[skillKey];
      const isProficient = typeof raw === 'boolean' ? raw : (raw?.proficient ?? false);
      const isDouble = typeof raw === 'boolean' ? false : (raw?.doubleprof ?? false);
      const normal = abilityMod + (isProficient ? (isDouble ? (profBonus * 2) : profBonus) : 0);
      const floors: any = (this as any).playerCardStateService?.shapeshiftFloors$?.();
      const floor = typeof floors?.skills?.[skillKey] === 'number' ? Number(floors.skills[skillKey]) : undefined;
      return (typeof floor === 'number') && floor > normal;
    } catch { return false; }
  }

  private _skillToggleState: Map<string, boolean> = new Map();
  readonly skillExtraToggles = computed(() => {
    const card = this.playerCardStateService.playerCard$();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];

    type Toggle = { id: string; label: string; checked: boolean };
    const toggles: Toggle[] = [];
    const seen = new Set<string>();

    const addIfApplicable = (sourceId: string, effect: any) => {
      const raw = effect?.properties?.appliesTo;
      const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
      if (!list.includes('skill')) return;
      const compoundId = `${sourceId}:${effect.id}`;
      if (seen.has(compoundId)) return;
      seen.add(compoundId);
      const saved = this._skillToggleState.has(compoundId) ? !!this._skillToggleState.get(compoundId) : true;
      toggles.push({ id: compoundId, label: String(effect?.name || 'Bonus'), checked: saved });
    };

    for (const it of items) {
      if ((it as any)?.equipped === false) continue;
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') addIfApplicable((it as any).item_id_suggestion || (it as any).id_suggestion, e); }
    }
    for (const sp of spells) {
      const hasToggle = Array.isArray((sp as any)?.effects) && (sp as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
      if (hasToggle && (sp as any)?.isActive === false) continue;
      if (!hasToggle && !(sp as any)?.isPassive) continue;

      const effs = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') addIfApplicable((sp as any).id_suggestion, e); }
    }

    // Alphabetize
    return toggles.sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));
  });

  onSkillToggleChanged(evt: { id: string; checked: boolean }): void {
    if (!evt || !evt.id) return;
    console.log('[SkillsDisplay] Toggle changed', evt);
    this._skillToggleState.set(evt.id, !!evt.checked);
  }

  skillToggleStateForPanel(): { [id: string]: boolean } {
    const obj: { [id: string]: boolean } = {};
    this._skillToggleState.forEach((v, k) => { obj[k] = v; });
    return obj;
  }

  constructor() {
    // One-time diagnostics about incoming skills shape
    try {
      const snapshot = this.skillsData();
      if (!snapshot) {
        console.warn('[SkillsDisplay] skillsData is null at construct time');
      } else {
        const sampleKey = Object.keys(snapshot)[0];
        // @ts-ignore
        const sampleVal = sampleKey ? (snapshot as any)[sampleKey] : undefined;
        console.log('[SkillsDisplay] skillsData sample', { key: sampleKey, value: sampleVal });
      }
    } catch (e) {
      console.warn('[SkillsDisplay] Failed to log skillsData sample', e);
    }

    // Do not subscribe to roll bus here. PlayerCard handles bus-triggered rolls centrally.
  }

  openEditSkillModal(event: MouseEvent, skill: Skill): void {
    event.stopPropagation();

    const ref = this.dialogService.open(SkillEditorComponent, {
      header: `Edit Skill: ${skill.name}`,
      width: '350px',
      data: {
        skill: {
          key: skill.key,
          name: skill.name,
          proficient: skill.proficient,
          doubleprof: !!skill.doubleprof
        }
      }
    });

    ref.onClose.subscribe((wasSaved: boolean) => {
      // no-op
    });
  }

  onSkillRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    console.log('[SkillsDisplay] onSkillRollPanelEmit', payload);
    this._lastEnabledToggleIdsForSkills = Array.isArray(payload?.enabledToggleIds) ? payload.enabledToggleIds : null;
    this.rollSkillCheck(this.selectedItem(), payload?.rollState || 'NORMAL');
  }

  rollSkillCheck(skill: Skill, rollState: RollState = 'NORMAL'): void {
    if (!skill) return;
    try {
      console.log('[SkillsDisplay][JOAT] roll start', {
        skillKey: skill.key,
        isProficient: skill.proficient,
        profBonus: this.proficiencyBonus(),
        abilityModifiers: this.abilityModifiers(),
        lastEnabledToggleIds: this._lastEnabledToggleIdsForSkills
      });
    } catch {}
    const halflingLuckyStacks = this.getPassiveHalflingLuckyStacks();

    let usedAnnotation = '';
    let d20Roll: number;

    if (rollState === 'ADVANTAGE' || rollState === 'DISADVANTAGE') {
      // Roll two dice and apply Halfling Lucky to each die independently before choosing
      const first = this.rollD20();
      const second = this.rollD20();
      const adjFirst = this.applyHalflingLuckyToDie(first, halflingLuckyStacks);
      const adjSecond = this.applyHalflingLuckyToDie(second, halflingLuckyStacks);

      const rollsDisplay: string[] = [];
      rollsDisplay.push(this.formatLuckyDieDisplay(first, adjFirst));
      rollsDisplay.push(this.formatLuckyDieDisplay(second, adjSecond));

      const used = rollState === 'ADVANTAGE'
        ? Math.max(adjFirst.value, adjSecond.value)
        : Math.min(adjFirst.value, adjSecond.value);

      const totalTriggers = (adjFirst.triggers || 0) + (adjSecond.triggers || 0);
      usedAnnotation = totalTriggers > 0 ? ` (Halfling Lucky x${totalTriggers})` : '';

      d20Roll = used;

      const prefix = 'Rolls';
      // We embed the rolls detail into the final message below
      const rollsString = `${prefix}: [${rollsDisplay.join(', ')}] -> Used ${d20Roll}${usedAnnotation}`;

      // Apply CHECK_BONUS from anywhere for skills; pass current skill key for filtering
      const { totalBonus, parts } = this.computeGlobalCheckBonus('skill', { skillKey: skill.key, skill });

      try {
        const joatActive = this.hasJackOfAllTrades();
        const profBonus = this.proficiencyBonus();
        const joatCandidate = (!skill.proficient && joatActive && profBonus > 0) ? Math.floor(profBonus / 2) : 0;
        console.log('[SkillsDisplay][JOAT] ADV/DIS pre-total', {
          skillKey: skill.key,
          d20Roll,
          baseModifier: skill.modifier,
          checkBonusTotal: totalBonus,
          parts,
          joatActive,
          joatCandidate
        });
      } catch {}

      const finalResult = d20Roll + skill.modifier + totalBonus;
      const modifierString = skill.modifier >= 0 ? `+ ${skill.modifier}` : `- ${Math.abs(skill.modifier)}`;
      const partsString = parts.length ? ' ' + parts.join(' ') : '';
      const resultDescription = `${skill.name} Check: ${finalResult} (${rollsString} ${modifierString}${partsString})`;

      this.skillCheck.emit({
        type: `SKILL_CHECK_${skill.key.toUpperCase()}`,
        description: resultDescription
      });
      this.confirmationService.close();
      return;
    }

    // NORMAL mode: single die
    const initial = this.rollD20();
    const adjusted = this.applyHalflingLuckyToDie(initial, halflingLuckyStacks);
    d20Roll = adjusted.value;
    usedAnnotation = adjusted.triggers > 0 ? ` (Halfling Lucky x${adjusted.triggers})` : '';

    // Apply CHECK_BONUS from anywhere for skills; pass current skill key for filtering
    const { totalBonus, parts } = this.computeGlobalCheckBonus('skill', { skillKey: skill.key, skill });

    try {
      const joatActive = this.hasJackOfAllTrades();
      const profBonus = this.proficiencyBonus();
      const joatCandidate = (!skill.proficient && joatActive && profBonus > 0) ? Math.floor(profBonus / 2) : 0;
      console.log('[SkillsDisplay][JOAT] NORMAL pre-total', {
        skillKey: skill.key,
        d20Roll,
        baseModifier: skill.modifier,
        checkBonusTotal: totalBonus,
        parts,
        joatActive,
        joatCandidate
      });
    } catch {}

    const finalResult = d20Roll + skill.modifier + totalBonus;
    const modifierString = skill.modifier >= 0 ? `+ ${skill.modifier}` : `- ${Math.abs(skill.modifier)}`;
    const partsString = parts.length ? ' ' + parts.join(' ') : '';
    const resultDescription = `${skill.name} Check: ${finalResult} (Roll: ${this.formatLuckyDieDisplay(initial, adjusted)}${usedAnnotation} ${modifierString}${partsString})`;

    this.skillCheck.emit({
      type: `SKILL_CHECK_${skill.key.toUpperCase()}`,
      description: resultDescription
    });
    this.confirmationService.close();
  }

  callModeDialog(item: Skill, $event: MouseEvent): void {
    $event.preventDefault();
    this.selectedItem.set(item);
    this.confirmationService.confirm({
      target: $event.target as EventTarget,
      acceptVisible: false,
      rejectVisible: false,
      closable: true
    });
  }

  setRollMode($event: RollState): void {
    this.selectedMode.set($event);
  }

  private rollD20(): number {
    return Math.floor(Math.random() * 20) + 1;
  };

  private getPassiveHalflingLuckyStacks(): number {
    const card = this.playerCardStateService.playerCard$();
    const spells = Array.isArray(card?.spells) ? card!.spells : [];
    let stacks = 0;
    for (const s of spells) {
      if (s?.isPassive && Array.isArray(s.effects)) {
        stacks += s.effects.filter(e => e?.type === 'HALFLING_LUCKY').length;
      }
    }
    return stacks;
  }

  private _lastEnabledToggleIdsForSkills: string[] | null = null;
  private computeGlobalCheckBonus(kind: 'skill' | 'ability', ctx?: { skillKey?: string; skill?: Skill }): { totalBonus: number; parts: string[] } {
    try {
      console.log('[SkillsDisplay] computeGlobalCheckBonus start', {
        kind,
        skillKey: ctx?.skillKey,
        lastEnabledToggleIds: this._lastEnabledToggleIdsForSkills
      });
    } catch {}
    const card = this.playerCardStateService.playerCard$();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];
    const abilityMods = this.abilityModifiers() || {};
    let total = 0;
    const parts: string[] = [];

    // Jack of All Trades: add to total and show part (since base modifier excludes JOAT by design)
    if (kind === 'skill' && ctx && typeof ctx.skillKey === 'string') {
      const skills = this.skillsData();
      const profBonus = this.proficiencyBonus();
      const joatActive = this.hasJackOfAllTrades();
      const raw = (skills as any)?.[ctx.skillKey];
      const isProficient = typeof raw === 'boolean' ? raw : (raw?.proficient ?? false);
      if (joatActive && !isProficient && profBonus > 0) {
        const joatVal = Math.floor(profBonus / 2);
        if (joatVal > 0) {
          total += joatVal;
          parts.push(`+${joatVal} (Jack of All Trades)`);
        }
      }
    }

    const consider = (sourceId: string, effect: any) => {
      const raw = effect?.properties?.appliesTo;
      const appliesList: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
      const applies = appliesList.includes(kind);
      if (!applies) return;
      // If this is a skill bonus and the effect lists specific skills, ensure the current skill matches
      if (kind === 'skill') {
        const skillsRaw = effect?.properties?.skills;
        const skillsList: string[] = Array.isArray(skillsRaw)
          ? skillsRaw.map((s: any) => String(s).toLowerCase())
          : (typeof skillsRaw === 'string' && skillsRaw ? [String(skillsRaw).toLowerCase()] : []);
        if (Array.isArray(skillsList) && skillsList.length > 0) {
          const currentKey = String(ctx?.skillKey || '').toLowerCase();
          if (!currentKey || !skillsList.includes(currentKey)) return;
        }
      }
      const compoundId = `${sourceId}:${effect.id}`;
      const isEnabled = this._lastEnabledToggleIdsForSkills === null || this._lastEnabledToggleIdsForSkills.includes(compoundId) || this._lastEnabledToggleIdsForSkills.includes(effect.id);
      
      console.log('[SkillsDisplay] consider effect', {
        sourceId,
        effectId: effect.id,
        compoundId,
        isEnabled,
        lastEnabled: this._lastEnabledToggleIdsForSkills
      });

      if (!isEnabled) return;
      const val = this.computeCheckBonusAmount(effect, abilityMods);
      if (val > 0) {
        total += val;
        parts.push(`+${val} (${String(effect?.name || 'Bonus')})`);
        try {
          console.log('[SkillsDisplay][CHECK_BONUS] applied', { sourceId, effectId: effect?.id, value: val });
        } catch {}
      }
    };

    for (const it of items) {
      if ((it as any)?.equipped === false) continue;
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) {
        if (e?.type === 'CHECK_BONUS') consider((it as any).item_id_suggestion || (it as any).id_suggestion, e);
      }
    }
    for (const sp of spells) {
      const hasToggle = Array.isArray((sp as any)?.effects) && (sp as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
      if (hasToggle && (sp as any)?.isActive === false) continue;
      if (!hasToggle && !(sp as any)?.isPassive) continue;

      const effs = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      for (const e of effs) {
        if (e?.type === 'CHECK_BONUS') consider((sp as any).id_suggestion, e);
      }
    }

    try {
      // Passive JOAT presence logging (does not modify totals here)
      if (kind === 'skill' && ctx?.skillKey) {
        const joatActive = this.hasJackOfAllTrades();
        const profBonus = this.proficiencyBonus();
        const raw = (this.skillsData() as any)?.[ctx.skillKey];
        const isProficient = typeof raw === 'boolean' ? raw : (raw?.proficient ?? false);
        const joatCandidate = (!isProficient && joatActive && profBonus > 0) ? Math.floor(profBonus / 2) : 0;
        console.log('[SkillsDisplay][JOAT] compute summary', { skillKey: ctx.skillKey, joatActive, isProficient, joatCandidate });
      }
      console.log('[SkillsDisplay] computeGlobalCheckBonus end', { kind, skillKey: ctx?.skillKey, total, parts });
    } catch {}
    return { totalBonus: total, parts };
  }

  private computeCheckBonusAmount(effect: any, abilityMods: { [k: string]: number }): number {
    let total = 0;
    const dice = typeof effect?.properties?.dice === 'string' ? effect.properties.dice : '';
    const flat = typeof effect?.properties?.flat === 'number' ? effect.properties.flat : undefined;
    const abil = typeof effect?.properties?.abilityMod === 'string' ? String(effect.properties.abilityMod).toLowerCase() : '';
    if (dice) {
      const match = dice.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
      if (!match) {
        console.warn('[CHECK_BONUS][Skill] Invalid dice', dice, 'on', effect?.id);
      } else {
        const num = parseInt(match[1], 10);
        const sides = parseInt(match[2], 10);
        const sign = match[3] || '+';
        const mod = match[4] ? parseInt(match[4], 10) * (sign === '-' ? -1 : 1) : 0;
        let sum = 0;
        for (let i = 0; i < num; i++) sum += Math.floor(Math.random() * sides) + 1;
        total += sum + mod;
      }
    }
    if (typeof flat === 'number' && flat >= 0) total += flat;
    if (abil && typeof abilityMods?.[abil] === 'number') total += (abilityMods as any)[abil] || 0;
    return total;
  }

  private applyHalflingLuckyToDie(initial: number, stacks: number): { value: number, triggers: number } {
    if (stacks <= 0) return { value: initial, triggers: 0 };
    let current = initial;
    let triggers = 0;
    let remaining = stacks;
    while (remaining > 0 && current === 1) {
      current = this.rollD20();
      triggers += 1;
      remaining -= 1;
      // Must use the new result even if 1; loop will continue if remaining > 0 and still 1
    }
    return { value: current, triggers };
  }

  private formatLuckyDieDisplay(original: number, adjusted: { value: number, triggers: number }): string {
    if (!adjusted || adjusted.triggers <= 0) {
      return String(original);
    }
    // Show a simple original→new form; if multiple triggers, only show final
    if (original === adjusted.value) {
      return String(original);
    }
    return `${original}\u2192${adjusted.value}`; // arrow →
  }

  // JOAT presence check with debug logging (does not change totals on its own)
  private hasJackOfAllTrades(): boolean {
    const card = this.playerCardStateService.playerCard$();
    if (!card) return false;
    try { console.log('[SkillsDisplay][JOAT] detect start'); } catch {}

    const items = Array.isArray(card.loot) ? card.loot : [];
    for (const it of items as any[]) {
      if (it?.equipped === false) continue;
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) {
        if (String(e?.type) === 'JACK_OF_ALL_TRADES') {
          try { console.log('[SkillsDisplay][JOAT] found on item', { itemId: (it as any).item_id_suggestion || (it as any).id_suggestion, effectId: e?.id }); } catch {}
          return true;
        }
      }
    }

    const spells = Array.isArray(card.spells) ? card.spells : [];
    for (const sp of spells as any[]) {
      const isPassive = !!sp?.isPassive;
      const hasToggle = (() => {
        try { return Array.isArray(sp?.effects) && sp.effects.some((x: any) => String(x?.type) === 'TOGGLEABLE'); } catch { return false; }
      })();
      const equipped = sp?.defensesEquipped !== false;
      if (!equipped) continue;
      if (!(isPassive || (hasToggle && sp?.isActive !== false))) continue;
      const effs = Array.isArray(sp?.effects) ? sp.effects : [];
      for (const e of effs) {
        if (String(e?.type) === 'JACK_OF_ALL_TRADES') {
          try { console.log('[SkillsDisplay][JOAT] found on spell', { spellId: (sp as any).id_suggestion, effectId: e?.id, isPassive, hasToggle, isActive: sp?.isActive !== false }); } catch {}
          return true;
        }
      }
    }
    try { console.log('[SkillsDisplay][JOAT] not found'); } catch {}
    return false;
  }

  // (removed duplicate hasJackOfAllTrades)
}
