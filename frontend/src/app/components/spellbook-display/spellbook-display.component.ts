import {
  Component,
  OnInit,
  Output,
  EventEmitter,
  input,
  InputSignal,
  computed, inject, WritableSignal, signal
} from '@angular/core';
import { NgIf, NgForOf } from '@angular/common';
import { NgClass } from '@angular/common';
import { ButtonDirective } from 'primeng/button';
import { TooltipModule } from 'primeng/tooltip';
import { ConfirmPopupModule } from 'primeng/confirmpopup';
import { ConfirmationService, MenuItem, SelectItem } from 'primeng/api';
import { RollEvent } from '../../shared/interfaces/dice-roll';
import { Spell } from '../../shared/interfaces/spell.interface';
import { DialogService } from 'primeng/dynamicdialog';
import { SpellEditorComponent } from './spell-editor/spell-editor.component';
import { SpeedDialModule } from 'primeng/speeddial';
import { TemplateRendererService } from '../../services/template-renderer.service';
import { SafeHtml } from '@angular/platform-browser';
import { DropdownModule } from 'primeng/dropdown';
import { DialogModule } from 'primeng/dialog';
import { Effect } from '../../shared/interfaces/effects.interface';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { SpellcastingService } from '../../services/spellcasting.service';
import { OverlayPanel, OverlayPanelModule } from 'primeng/overlaypanel';
import { ViewChild } from '@angular/core';
import { RollOptionsPanelComponent, RollState, RollStateEnum, RollExtraToggle } from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { ChargesService } from '../../services/charges.service';
import { CheckboxModule } from 'primeng/checkbox';
import { FormsModule } from '@angular/forms';

@Component({
  selector: 'app-spellbook-display',
  standalone: true,
  imports: [NgIf, NgForOf, NgClass, ButtonDirective, TooltipModule, ConfirmPopupModule, SpeedDialModule, DropdownModule, DialogModule, CheckboxModule, FormsModule, OverlayPanelModule, RollOptionsPanelComponent],
  providers: [ConfirmationService, DialogService],
  templateUrl: './spellbook-display.component.html',
  styleUrls: ['./spellbook-display.component.scss']
})
export class SpellbookDisplayComponent implements OnInit {
  spells = input<Spell[]>([]);
  private dialogService = inject(DialogService);
  abilityModifiers: InputSignal<{ [key: string]: number }> = input<{ [key: string]: number }>({});
  private confirmationService: ConfirmationService = inject(ConfirmationService);
  private templateRenderer = inject(TemplateRendererService);
  private playerCardStateService = inject(PlayerCardStateService);
  private spellcastingService = inject(SpellcastingService);
  private chargesService = inject(ChargesService);
  @Output() spellCasted: EventEmitter<RollEvent> = new EventEmitter<RollEvent>();
  @Output() spellAdded = new EventEmitter<Spell>();
  spellAddOptions: MenuItem[];
  actionResults: { [spellId: string]: string | null } = {};

  // Anchored slot picker
  @ViewChild('slotPanel') slotPanel!: OverlayPanel;
  slotOptions: SelectItem<number>[] = [];
  selectedItem: WritableSignal<Spell | null> = signal(null);
  private selectedSpellRollMode: WritableSignal<RollState> = signal(RollStateEnum.NORMAL);
  private lastSpellContextEvent: MouseEvent | null = null;

  // Collect toggles for current selected spell (alphabetized by label)
  readonly spellExtraToggles = computed<RollExtraToggle[]>(() => {
    const spell = this.selectedItem();
    if (!spell || !Array.isArray(spell.effects)) return [];
    // Base toggles from effects that explicitly expose a menu toggle
    const baseToggles = (spell.effects || [])
      .filter(e => !!e?.properties?.menuToggleEnabled)
      .map(e => ({ id: e.id, label: String(e?.properties?.menuToggleLabel || e?.name || ''), checked: !!e?.properties?.menuToggleChecked }))
      .filter(t => !!t.label);
    // Always include GWM/Sharpshooter with fixed labels; default checked = false when absent
    const special: RollExtraToggle[] = (spell.effects || [])
      .filter(e => e?.type === 'GREAT_WEAPON_MASTER' || e?.type === 'SHARPSHOOTER')
      .map(e => ({ id: e.id, label: e.type === 'GREAT_WEAPON_MASTER' ? 'Great Weapon Master' : 'Sharpshooter', checked: !!e?.properties?.menuToggleChecked }));
    // Include Savage Attacker as a fixed-label toggle when present on the spell; default unchecked when absent
    const savage: RollExtraToggle[] = (spell.effects || [])
      .filter(e => e?.type === 'SAVAGE_ATTACKER')
      .map(e => ({ id: e.id, label: 'Savage Attacker', checked: !!e?.properties?.menuToggleChecked }));
    // Include CHECK_BONUS effects present on this spell for attacks; default checked = true
    const checkBonus: RollExtraToggle[] = (spell.effects || [])
      .filter(e => {
        if (e?.type !== 'CHECK_BONUS') return false;
        const raw = e?.properties?.appliesTo;
        const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
        return list.includes('attack');
      })
      .map(e => ({ id: e.id, label: String(e?.name || 'Bonus'), checked: true }));
    // Include ADVANTAGE_TOGGLE effects present on this spell (if exposed)
    const advantageToggles: RollExtraToggle[] = (spell.effects || [])
      .filter(e => e?.type === 'ADVANTAGE_TOGGLE' && !!e?.properties?.menuToggleEnabled)
      .map(e => ({ id: e.id, label: String(e?.properties?.menuToggleLabel || e?.name || 'Advantage'), checked: !!e?.properties?.menuToggleChecked }))
      .filter(t => !!t.label);

    // TOOLS ability selection groups for spells
    const toolsGroups: RollExtraToggle[] = ([] as RollExtraToggle[]).concat(...(spell.effects || [])
      .filter(e => e?.type === 'TOOLS')
      .map(e => {
        const groupId = `TOOLS:${e.id}`;
        const labelBase = (e?.properties?.toolLabel as string) || String(e?.name || 'Tool');
        const selected = (e?.properties?.selectedAttr as string) || (e?.properties?.defaultAttr as string) || 'int';
        const opts: Array<{ key: string; label: string }> = [
          { key: 'str', label: `STR (${labelBase})` },
          { key: 'dex', label: `DEX (${labelBase})` },
          { key: 'con', label: `CON (${labelBase})` },
          { key: 'int', label: `INT (${labelBase})` },
          { key: 'wis', label: `WIS (${labelBase})` },
          { key: 'cha', label: `CHA (${labelBase})` }
        ];
        return opts.map(opt => ({ id: `${e.id}::${opt.key}`, label: opt.label, checked: opt.key === selected, groupId } as RollExtraToggle));
      }));

    const toggles = [...baseToggles, ...special, ...savage, ...checkBonus, ...advantageToggles, ...toolsGroups];
    const dedupMap = new Map<string, RollExtraToggle>();
    toggles.forEach(t => { if (t.label) dedupMap.set(t.id, t); });
    return Array.from(dedupMap.values()).sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));
  });

  // Group spells for template rendering
  readonly categorizedSpells = computed<{ [key: string]: Spell[] }>(() => {
    const groups: { [key: string]: Spell[] } = {};
    const list = this.spells() || [];
    for (const s of list) {
      let key: string;
      if (s?.isPassive) {
        key = 'Passive';
      } else if ((s?.level ?? 0) === -1) {
        key = 'Abilities';
      } else if ((s?.level ?? 0) === 0) {
        key = 'Cantrips';
      } else {
        key = `Level ${s?.level ?? 0}`;
      }
      if (!groups[key]) groups[key] = [];
      groups[key].push(s);
    }
    return groups;
  });

  // Determine if a spell has TOGGLEABLE effect
  hasToggleable(spell: Spell): boolean {
    const effs = (spell as any)?.effects;
    return Array.isArray(effs) && effs.some((e: any) => String(e?.type) === 'TOGGLEABLE');
  }

  getToggleLabel(spell: Spell): string | null {
    try {
      const eff = Array.isArray((spell as any)?.effects) ? (spell as any).effects.find((e: any) => String(e?.type) === 'TOGGLEABLE') : null;
      const label = eff?.properties?.label;
      return typeof label === 'string' && label.trim() ? String(label) : 'Active';
    } catch { return 'Active'; }
  }

  // Unified toggle for TOGGLEABLE (mirrors armor toggle if present)
  toggleSpellActive(spell: Spell): void {
    try {
      this.playerCardStateService.toggleSpellActive(spell.id_suggestion);
    } catch (e) {
      console.error('[SpellbookDisplay] Error toggling isActive', e);
    }
  }

  ngOnInit(): void {
    this.spellAddOptions = [
      {
        icon: 'pi pi-book',
        tooltip: 'Add new spell',
        command: () => this.addNewSpell()
      }
    ];
  }

  // Public wrapper for template to toggle armor usage on a spell
  toggleSpellArmorEquipped(spell: Spell): void {
    try {
      console.log('[SpellbookDisplay] Toggle armor pill clicked for', spell?.name, spell?.id_suggestion, 'current:', (spell as any)?.armorAsMainEquipped);
      // Do not mutate local object; rely on centralized state to propagate
      this.playerCardStateService.toggleSpellArmorEquipped(spell.id_suggestion);
    } catch (e) {
      console.error('[SpellbookDisplay] Error toggling armorAsMainEquipped', e);
    }
  }

  objectKeys(obj: any): string[] {
    return Object.keys(obj).sort((a,b) => a.localeCompare(b, undefined, {numeric: true}));
  }

  renderSpellPreview(spell: Spell): SafeHtml {
    return this.templateRenderer.renderSpellTemplate(spell);
  }

  handleCastClick(event: MouseEvent, spell: Spell): void {
    // Left-click always resets mode to NORMAL
    this.selectedSpellRollMode.set(RollStateEnum.NORMAL);
    // Cantrips and abilities: cast immediately at slot level 0
    const spellLevel = spell.level ?? 0;
    if (spellLevel === -1 || spellLevel === 0) {
      this.castSpell(spell, 0, this.selectedSpellRollMode());
      return;
    }

    // Determine available and valid slots for this character
    const playerLevel = this.playerCardStateService.playerCard$()?.level ?? 1;
    const availableSlots = this.spellcastingService.getAvailableSlots(playerLevel);

    const baseLevel = Math.max(1, spellLevel || 1);
    const validSlots = availableSlots.filter(l => l >= baseLevel);
    const hasHigher = validSlots.some(l => l > baseLevel);

    // If no higher slots available, cast immediately at the lowest valid slot
    const defaultSlot = validSlots.length ? validSlots[0] : baseLevel;

    if (!hasHigher) {
      this.castSpell(spell, defaultSlot, this.selectedSpellRollMode());
      return;
    }

    // Otherwise, open the anchored slot chooser with all valid levels from base → highest
    this.selectedItem.set(spell);
    this.slotOptions = validSlots.map(l => ({ label: `Level ${l}`, value: l }));
    if (this.slotPanel) {
      this.slotPanel.toggle(event);
    }
  }

  // Programmatic cast for chat token: choose default slot (like handleCastClick) and cast immediately
  castByToken(spell: Spell, rollMode: RollState = RollStateEnum.NORMAL): void {
    const spellLevel = spell.level ?? 0;
    if (spellLevel === -1 || spellLevel === 0) {
      this.castSpell(spell, 0, rollMode);
      return;
    }
    const playerLevel = this.playerCardStateService.playerCard$()?.level ?? 1;
    const availableSlots = this.spellcastingService.getAvailableSlots(playerLevel);
    const baseLevel = Math.max(1, spellLevel || 1);
    const validSlots = availableSlots.filter(l => l >= baseLevel);
    const defaultSlot = validSlots.length ? validSlots[0] : baseLevel;
    this.castSpell(spell, defaultSlot, rollMode);
  }

  castAtSlot(slotLevel: number): void {
    const spell = this.selectedItem();
    if (spell) {
      if (this.slotPanel) {
        this.slotPanel.hide();
      }
      this.castSpell(spell, slotLevel, this.selectedSpellRollMode());
    }
  }

  private getEffect(spell: Spell, type: string): Effect | undefined {
    return (spell.effects || []).find(e => e.type === type);
  }

  private getEffects(spell: Spell, type: string): Effect[] {
    return (spell.effects || []).filter(e => e.type === type);
  }

  // Check if a passive spell provides a main-armor AC effect
  hasMainArmorArmorClass(spell: Spell): boolean {
    const effs = this.getEffects(spell, 'ARMOR_CLASS');
    const has = effs.some((e: any) => !!(e?.properties && e.properties.isMainArmor === true));
    if (has) {
      // Only log when relevant to avoid noise
      // console.log('[SpellbookDisplay] Spell has main-armor AC effect:', spell?.name, spell?.id_suggestion);
    }
    return has;
  }

  private castSpell(spell: Spell, slotLevel: number, rollMode: RollState = RollStateEnum.NORMAL): void {
    // Determine character level for levelScaling
    const playerLevel = this.playerCardStateService.playerCard$()?.level ?? 1;

    // Compute Improved Critical threshold for this spell (attack_roll only)
    const improvedCritThresholds = (spell.effects || [])
      .filter(e => e?.type === 'IMPROVED_CRITICAL')
      .map(e => Number((e as any)?.properties?.critThreshold))
      .filter(v => Number.isFinite(v) && v >= 2 && v <= 19);
    const critThreshold = improvedCritThresholds.length > 0 ? Math.min(...improvedCritThresholds) : 20;

    // If ADVANTAGE_TOGGLE present and checked, force rollMode
    try {
      const advToggles = (spell.effects || []).filter(e => e?.type === 'ADVANTAGE_TOGGLE' && !!e?.properties?.menuToggleChecked);
      const adv = advToggles.find(e => String(e?.properties?.advantageType || 'advantage') === 'advantage');
      const dis = advToggles.find(e => String(e?.properties?.advantageType || 'advantage') === 'disadvantage');
      if (adv) rollMode = RollStateEnum.ADVANTAGE;
      else if (dis) rollMode = RollStateEnum.DISADVANTAGE;
    } catch {}

    // Build mapping from effect id -> chat value (numbers or text).
    const chatValues: { [effectId: string]: string } = {};

    if (spell.isPassive || !spell.castType) {
      // For passive/always-on, just render plain text via template (no rolls)
      try {
        const effTop = Array.isArray(spell?.effects) ? spell.effects.length : -1;
        const effProps = Array.isArray((spell as any)?.properties?.effects) ? (spell as any).properties.effects.length : -1;
        console.log('[Spell][Cast] passive/utility render', { id: spell?.id_suggestion, tplLen: (spell?.template ? String(spell.template).length : 0), effTop, effProps, isDerived: !!((spell as any)?.grantedBy?.isDerived) });
      } catch {}
      this.actionResults[spell.id_suggestion] = this.templateRenderer.renderSpellText(spell);
    } else {
      // Crit tracking for attack-roll spells
      let isNatural20 = false;
      let isNatural1 = false;
      let isCritical = false;
      let firstDamageResolved = false;
      let capturedD20: number | null = null;

      // For active spells of any castType (attack, save, utility), iterate effects and compute outputs
      try {
        const effTop = Array.isArray(spell?.effects) ? spell.effects.length : -1;
        const effProps = Array.isArray((spell as any)?.properties?.effects) ? (spell as any).properties.effects.length : -1;
        console.log('[Spell][Cast] active pre-roll', { id: spell?.id_suggestion, tplLen: (spell?.template ? String(spell.template).length : 0), effTop, effProps, isDerived: !!((spell as any)?.grantedBy?.isDerived) });
      } catch {}
      (spell.effects || []).forEach((eff) => {
        switch (eff.type) {
          case 'D20_ROLL': {
            const notation = (eff?.properties?.dice as string) || '1d20';
            // If this is an attack-roll spell, respect rollMode for d20 rolls and apply Halfling Lucky (spell-scoped)
            if (spell.castType === 'attack_roll' && /^\s*1[dD]20(\s*[+-]\s*\d+)?\s*$/.test(notation)) {
              const halflingLuckyStacks = (spell.effects || []).filter(e => e?.type === 'HALFLING_LUCKY').length;
              let d20: number;
              let details = '';
              if (rollMode === RollStateEnum.ADVANTAGE || rollMode === RollStateEnum.DISADVANTAGE) {
                const first = this.rollD20();
                const second = this.rollD20();
                const adjFirst = this.applyHalflingLuckyToDie(first, halflingLuckyStacks);
                const adjSecond = this.applyHalflingLuckyToDie(second, halflingLuckyStacks);
                const totalTriggers = (adjFirst.triggers || 0) + (adjSecond.triggers || 0);
                d20 = rollMode === RollStateEnum.ADVANTAGE
                  ? Math.max(adjFirst.value, adjSecond.value)
                  : Math.min(adjFirst.value, adjSecond.value);
                const annotationPlain = totalTriggers > 0 ? `Halfling Lucky x${totalTriggers}` : '';
                const rollsDisp = `${this.formatLuckyDieDisplayForSpell(first, adjFirst)}, ${this.formatLuckyDieDisplayForSpell(second, adjSecond)}`;
                const prefix = 'Rolls';
                details = `${prefix}: [${rollsDisp}] -> Used ${d20}${annotationPlain}`;
              } else {
                const initial = this.rollD20();
                const adjusted = this.applyHalflingLuckyToDie(initial, halflingLuckyStacks);
                d20 = adjusted.value;
                const annotationPlain = adjusted.triggers > 0 ? `Halfling Lucky x${adjusted.triggers}` : '';
                details = `Roll: ${this.formatLuckyDieDisplayForSpell(initial, adjusted)}${annotationPlain}`;
              }
              // Determine power-shot toggle for this spell (first by order)
              const powerShot = (spell.effects || [])
                .filter(e => (e?.type === 'GREAT_WEAPON_MASTER' || e?.type === 'SHARPSHOOTER') && !!e?.properties?.menuToggleChecked)
                .sort((a: any, b: any) => (Number(a?.order || 0) - Number(b?.order || 0)))[0];
              const base = `(${details})`;
              let d20Text = powerShot ? `${base}-5` : base;

              // Apply CHECK_BONUS for this attack from this spell only; also include 'tool' if spell has a TOOLS effect
              const bonuses = (spell.effects || [])
                .filter(e => {
                  if (e?.type !== 'CHECK_BONUS') return false;
                  const raw = e?.properties?.appliesTo;
                  const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
                  const hasTools = (spell.effects || []).some(x => x?.type === 'TOOLS');
                  return list.includes('attack') || (hasTools && list.includes('tool'));
                }) as any[];
              const parts: string[] = [];
              for (const cb of bonuses) {
                const enabledIds = this._lastEnabledToggleIdsForSpell || null;
                const isEnabled = !enabledIds || enabledIds.includes(cb.id);
                if (!isEnabled) continue;
                const bonusVal = this.computeCheckBonusAmount(cb, this.abilityModifiers?.() || {});
                if (bonusVal > 0) parts.push(`+${bonusVal} (${String(cb.name || 'Bonus')})`);
              }
              if (parts.length) d20Text = d20Text + parts.join('');

              chatValues[eff.id] = d20Text;
              if (capturedD20 === null) {
                capturedD20 = d20;
                isNatural20 = d20 === 20;
                isNatural1 = d20 === 1;
                // Improved Critical applies only to attack_roll
                isCritical = (spell.castType === 'attack_roll') && d20 !== 1 && d20 >= critThreshold;
              }
            } else if (/^\s*1[dD]20(\s*[+-]\s*\d+)?\s*$/.test(notation)) {
              // Non-attack d20 roll: apply Halfling Lucky (spell-scoped), no adv/disadv context
              const halflingLuckyStacks = (spell.effects || []).filter(e => e?.type === 'HALFLING_LUCKY').length;
              const initial = this.rollD20();
              const adjusted = this.applyHalflingLuckyToDie(initial, halflingLuckyStacks);
              const d20 = adjusted.value;
              const annotationPlain = adjusted.triggers > 0 ? `Halfling Lucky x${adjusted.triggers}` : '';
              const details = `Roll: ${this.formatLuckyDieDisplayForSpell(initial, adjusted)}${annotationPlain}`;
              chatValues[eff.id] = `(${details})`;
            } else {
              const roll = this.rollDiceNotation(notation);
              chatValues[eff.id] = String(roll.total);
            }
            break;
          }
          case 'EXPLODING_D8': {
            // Sorcerer cantrip-like: d8 with explosions on 8, capped by CHA mod + PB; cantrip scaling 1/2/3/4 dice at levels 1/5/11/17
            const lvl = playerLevel;
            const baseCount = (lvl >= 17) ? 4 : (lvl >= 11) ? 3 : (lvl >= 5) ? 2 : 1;
            const chaMod = Number((this.abilityModifiers?.() || {})['cha'] ?? 0) || 0;
            const pb = this.playerCardStateService.getProficiencyBonus(playerLevel);
            const extraCap = Math.max(0, chaMod + pb);

            // Double only base dice on critical hits for attack_roll spells
            const doubleBase = (spell.castType === 'attack_roll' && isCritical) ? baseCount : 0;
            const totalBase = baseCount + doubleBase;

            const rolls: number[] = [];
            let extrasUsed = 0;

            const rollD8 = (): number => Math.floor(Math.random() * 8) + 1;

            // Roll base dice sequentially; process explosion chains per die before moving on
            for (let i = 0; i < totalBase; i++) {
              let r = rollD8();
              rolls.push(r);
              if (r === 8 && extrasUsed < extraCap) {
                let queue = 1;
                while (queue > 0 && extrasUsed < extraCap) {
                  const ex = rollD8();
                  rolls.push(ex);
                  extrasUsed += 1;
                  if (ex === 8 && extrasUsed < extraCap) {
                    queue += 1;
                  } else {
                    queue -= 1;
                  }
                }
              }
            }

            // Emit only the explicit dice chain, no labels/suffix
            chatValues[eff.id] = rolls.join('+');
            break;
          }
          case 'PROFICIENCY': {
            const pb = this.playerCardStateService.getProficiencyBonus(playerLevel);
            chatValues[eff.id] = `(Prof: ${String(pb)})`;
            break;
          }
          case 'ATTACK_STAT': {
            const abilityKey = (eff?.properties?.attackStat as string) || '';
            const abilityMod = abilityKey ? (this.abilityModifiers()?.[abilityKey] ?? 0) : 0;
            chatValues[eff.id] = String(abilityMod);
            break;
          }
          case 'TOOLS': {
            const selected = String(((eff as any)?.properties?.selectedAttr as string) || ((eff as any)?.properties?.defaultAttr as string) || 'int').toLowerCase();
            const mod = (this.abilityModifiers?.() || {})[selected] || 0;
            const label = selected.toUpperCase();
            chatValues[eff.id] = `(*${label}*: ${String(mod)})`;
            break;
          }
          case 'MAGIC_BONUS': {
            const bonus = typeof eff?.properties?.bonus === 'number' ? eff.properties.bonus : 0;
            chatValues[eff.id] = String(bonus);
            break;
          }
          case 'DAMAGE': {
            // NEW: support multi-dice lists and separate-roll upcasting/level-scaling
            const baseDiceInput = (eff?.properties?.dice as string) || '';
            const slotScaling = eff?.properties?.slotScaling;
            const levelScaling = eff?.properties?.levelScaling;

            // If this DAMAGE effect is exposed as an optional toggle but currently unchecked,
            // suppress its placeholder output entirely
            const toggleEnabled = !!eff?.properties?.menuToggleEnabled;
            const toggleChecked = !!eff?.properties?.menuToggleChecked;
            if (toggleEnabled && !toggleChecked) {
              chatValues[eff.id] = '';
              break;
            }

            const hasGreatWeaponFighting = (spell.effects || []).some(e => e?.type === 'GREAT_WEAPON_FIGHTING');
            if (hasGreatWeaponFighting) {
              console.log('[GWF] Active for spell:', spell?.name || spell?.id_suggestion);
            }
            const eaEffect = (spell.effects || []).find(e => e?.type === 'ELEMENTAL_ADEPT');
            if (eaEffect) {
              console.log('[Elemental Adept] Active for spell:', spell?.name || spell?.id_suggestion, 'element:', eaEffect?.properties?.element);
            }

            const finalDiceList = this.applySlotAndLevelScalingToDiceList(
              this.parseDiceList(baseDiceInput),
              slotLevel,
              spell.level || 0,
              slotScaling,
              levelScaling,
              playerLevel
            );

            // Determine if Savage Attacker applies: only for attack_roll spells and only for the first DAMAGE placeholder
            let useSavageAttacker = false;
            if (spell.castType === 'attack_roll') {
              const saEffect = (spell.effects || []).find(e => e?.type === 'SAVAGE_ATTACKER');
              const saChecked = !!(saEffect && saEffect.properties && saEffect.properties.menuToggleChecked);
              if (saEffect && saChecked) {
                // Identify the first DAMAGE placeholder id in template order
                const placeholderIds: string[] = Array.from((spell.template || '').matchAll(/\{\{([^}]+)\}\}/g)).map(m => String(m[1]).trim());
                const firstDamagePlaceholderId = placeholderIds.find(pid => {
                  const effById = (spell.effects || []).find(e => e.id === pid);
                  return effById?.type === 'DAMAGE';
                });
                useSavageAttacker = firstDamagePlaceholderId === eff.id;
              }
            }

            // Function to compute totals for this DAMAGE effect (one candidate)
            const computeTotals = (): number[] => {
              const baseBreakdowns = finalDiceList.map(d => this.rollDiceNotationWithBreakdown(d, { rerollOnOneOrTwo: hasGreatWeaponFighting }));
              const totals = baseBreakdowns.map(r => r.total);
              // On critical for attack-roll spells, reroll and add each dice entry (dice only; not ability tokens)
              if (spell.castType === 'attack_roll' && isCritical && finalDiceList.length > 0) {
                finalDiceList.forEach((notation, idx) => {
                  if (!/^\s*\d+[dD]\d+/.test(String(notation))) return;
                  const extra = this.rollDiceNotationWithBreakdown(String(notation), { rerollOnOneOrTwo: hasGreatWeaponFighting });
                  totals[idx] = (totals[idx] || 0) + extra.total;
                });
              }
              // Elemental Adept: treat 1s as 2s on matching element; apply after rerolls
              const damageType = eff?.properties?.damageType ? String(eff.properties.damageType) : '';
              const elementalAdept = eaEffect;
              if (elementalAdept && damageType && elementalAdept?.properties?.element === damageType) {
                const onesFromBase = baseBreakdowns.reduce((sum, b) => sum + (b.rolls?.filter(r => r === 1).length || 0), 0);
                // Crit extra ones
                if (spell.castType === 'attack_roll' && isCritical && finalDiceList.length > 0) {
                  finalDiceList.forEach(notation => {
                    const extra = this.rollDiceNotationWithBreakdown(notation, { rerollOnOneOrTwo: hasGreatWeaponFighting });
                    const ones = extra.rolls?.filter(r => r === 1).length || 0;
                    if (ones > 0 && totals.length > 0) {
                      totals[0] = (totals[0] || 0) + ones * 1;
                    }
                  });
                }
                if (onesFromBase > 0 && totals.length > 0) {
                  totals[0] = (totals[0] || 0) + onesFromBase * 1;
                }
              }
              // Ability-mod bonus via levelScaling: add after dice (not doubled on crit)
              const abilityBonuses = this.computeAbilityBonusPerEntry(levelScaling, playerLevel, finalDiceList.length);
              abilityBonuses.forEach((b, idx) => { if (b) { totals[idx] = (totals[idx] || 0) + b; } });
              return totals;
            };

            let rolls: number[];
            if (useSavageAttacker) {
              // Roll two candidates and choose the higher total across all entries; use that candidate's per-entry values
              const candidateA = computeTotals();
              const candidateB = computeTotals();
              const sumA = candidateA.reduce((a, b) => a + b, 0);
              const sumB = candidateB.reduce((a, b) => a + b, 0);
              const used = sumB > sumA ? 'B' : 'A';
              console.log('[Savage Attacker][Spell]', (spell?.name || spell?.id_suggestion || ''), 'effectId:', eff.id, 'A =', candidateA, 'sumA =', sumA, '| B =', candidateB, 'sumB =', sumB, '-> used', used);
              rolls = sumB > sumA ? candidateB : candidateA;
            } else {
              // Default single candidate
              const baseBreakdowns = finalDiceList.map(d => this.rollDiceNotationWithBreakdown(d, { rerollOnOneOrTwo: hasGreatWeaponFighting }));
              rolls = baseBreakdowns.map(r => r.total);
              if (spell.castType === 'attack_roll' && isCritical && finalDiceList.length > 0) {
                const extraBreakdowns = finalDiceList.map(notation => {
                  if (!/^\s*\d+[dD]\d+/.test(String(notation))) return null;
                  return this.rollDiceNotationWithBreakdown(String(notation), { rerollOnOneOrTwo: hasGreatWeaponFighting });
                });
                extraBreakdowns.forEach((b, idx) => { if (b) rolls[idx] = (rolls[idx] || 0) + b.total; });
              }
              const damageType = eff?.properties?.damageType ? String(eff.properties.damageType) : '';
              const elementalAdept = eaEffect;
              if (elementalAdept && damageType && elementalAdept?.properties?.element === damageType) {
                const onesFromBase = finalDiceList.map(d => this.rollDiceNotationWithBreakdown(d, { rerollOnOneOrTwo: false })).reduce((sum, b) => sum + (b.rolls?.filter(r => r === 1).length || 0), 0);
                if (onesFromBase > 0 && rolls.length > 0) { rolls[0] = (rolls[0] || 0) + onesFromBase * 1; }
              }
              const abilityBonuses = this.computeAbilityBonusPerEntry(levelScaling, playerLevel, finalDiceList.length);
              abilityBonuses.forEach((b, idx) => { if (b) { rolls[idx] = (rolls[idx] || 0) + b; } });
            }

            // Savage Attacks (Half-Orc) — for attack_roll spells if present on the spell effects, add one extra roll of the first damage dice to the first DAMAGE placeholder only on criticals
            const hasSavageAttacks = (spell.effects || []).some(e => e?.type === 'SAVAGE_ATTACKS');
            if (spell.castType === 'attack_roll' && hasSavageAttacks && isCritical) {
              // Identify first DAMAGE placeholder id in template order and apply only there
              const placeholderIdsForSpell: string[] = Array.from((spell.template || '').matchAll(/\{\{([^}]+)\}\}/g)).map(m => String(m[1]).trim());
              const firstDamagePid = placeholderIdsForSpell.find(pid => {
                const effById = (spell.effects || []).find(e => e.id === pid);
                return effById?.type === 'DAMAGE';
              });
              if (firstDamagePid === eff.id && finalDiceList.length > 0) {
                const firstNotation = String(finalDiceList[0] || '');
                if (/^\s*\d+[dD]\d+/.test(firstNotation)) {
                  const extra = this.rollDiceNotationWithBreakdown(firstNotation, { rerollOnOneOrTwo: hasGreatWeaponFighting });
                  // Add the single extra die to the first damage entry total only
                  if (Array.isArray(rolls) && rolls.length > 0) {
                    rolls[0] = (rolls[0] || 0) + extra.total;
                    console.log('[Savage Attacks][Spell]', (spell?.name || spell?.id_suggestion || ''), 'effId:', eff.id, 'crit d20:', capturedD20, 'extra roll', firstNotation, '->', extra.total);
                  }
                }
              }
            }

            const joined = rolls.join(', ');
            // Respect custom template tokens when provided, like items do
            const defaultTpl = '+{{DAMAGE}}{{TYPE_SUFFIX}}';
            const rawTpl = (typeof (eff as any)?.properties?.customTemplate === 'string' && String((eff as any).properties.customTemplate).trim())
              ? String((eff as any).properties.customTemplate).trim()
              : defaultTpl;
            const hasDamageToken = /\{\{\s*DAMAGE\s*\}\}/.test(rawTpl);
            const ensuredTpl = hasDamageToken ? rawTpl : (rawTpl + ' {{DAMAGE}}');
            const typeSuffix = (eff?.properties?.damageType ? ` ${String(eff.properties.damageType)} dmg` : ' dmg');
            const rendered = ensuredTpl
              .replace(/\{\{\s*DAMAGE\s*\}\}/g, joined)
              .replace(/\{\{\s*TYPE_SUFFIX\s*\}\}/g, typeSuffix);
            chatValues[eff.id] = rendered;
            try { console.log('[Spell][DAMAGE][Template]', { effId: eff.id, derived: !!(eff as any)?.grantedBy?.isDerivedEffect, hasCustom: !!(eff as any)?.properties?.customTemplate, ensuredTpl, joined, typeSuffix, rendered }); } catch {}
            break;
          }
          case 'HEALING': {
            // Apply slot and level scaling (including setDice) for healing as for damage
            const baseDiceInput = (eff?.properties?.healAmount as string) || '';
            const slotScaling = (eff as any)?.properties?.slotScaling;
            const levelScaling = (eff as any)?.properties?.levelScaling;
            let finalDiceList: string[] = [];
            if (baseDiceInput) {
              finalDiceList = this.applySlotAndLevelScalingToDiceList(
                this.parseDiceList(baseDiceInput),
                slotLevel,
                spell.level || 0,
                slotScaling,
                levelScaling,
                playerLevel
              );
            }
            if (!finalDiceList || finalDiceList.length === 0) {
              chatValues[eff.id] = '';
              break;
            }
            const totals = finalDiceList.map(d => this.rollDiceNotation(d).total);
            chatValues[eff.id] = `+${totals.join(', ')} HP`;
            break;
          }
          case 'SAVE_THROW': {
            const dc = eff?.properties?.dc;
            const abil = eff?.properties?.saveAbility ? String(eff.properties.saveAbility).toUpperCase() : '';
            if (dc && abil) {
              chatValues[eff.id] = `DC ${dc} (${abil})`;
            }
            break;
          }
          default:
            break;
        }
      });

      // Render final message using the template with computed values
      let description = this.templateRenderer.renderSpellTemplateForChat(spell, chatValues);
      try { console.log('[Spell][AfterRender]', { spell: spell.name, description, endsWithPeriod: description.endsWith('.') }); } catch {}
      // Normalize sign sequences like "+-1" -> "-1"
      description = this.normalizeSignSequences(description);
      try { console.log('[Spell][AfterNormalize]', { spell: spell.name, description, endsWithPeriod: description.endsWith('.') }); } catch {}
      // Prefix adv/disadv only for attack-roll spells
      if (spell.castType === 'attack_roll') {
        if (rollMode === RollStateEnum.ADVANTAGE) {
          description = `(Rolled with advantage!) ${description}`;
        } else if (rollMode === RollStateEnum.DISADVANTAGE) {
          description = `(Rolled with disadvantage!) ${description}`;
        }
        if (isNatural1) {
          description += ' (natural 1!)';
        } else if (isCritical && typeof capturedD20 === 'number') {
          description += ` (natural ${capturedD20} - critical!)`;
        }
      }

      // Append any enabled extra damage toggles that are not already present in the template
      const enabledExtras = (spell.effects || [])
        .filter(e => e?.type === 'DAMAGE' && e?.properties?.menuToggleEnabled && e?.properties?.menuToggleChecked)
        .map(e => ({ effect: e as Effect, label: String(e.properties?.menuToggleLabel || e.name || '' ) }))
        .filter(x => !!x.label)
        .sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));

      if (enabledExtras.length > 0) {
        // Collect placeholders to avoid duplication
        const placeholderIds: string[] = Array.from((spell.template || '').matchAll(/\{\{([^}]+)\}\}/g)).map(m => String(m[1]).trim());
        const additions: string[] = [];
        for (const x of enabledExtras) {
          const eff = x.effect as any;
          if (placeholderIds.includes(eff.id)) {
            continue; // already in template output
          }
          const baseDiceInput = (eff?.properties?.dice as string) || '';
          const slotScaling = eff?.properties?.slotScaling;
          const levelScaling = eff?.properties?.levelScaling;
          const hasGreatWeaponFighting = (spell.effects || []).some(e => e?.type === 'GREAT_WEAPON_FIGHTING');
          const finalDiceList = this.applySlotAndLevelScalingToDiceList(
            this.parseDiceList(baseDiceInput),
            slotLevel,
            spell.level || 0,
            slotScaling,
            levelScaling,
            playerLevel
          );
          const baseBreakdowns = finalDiceList.map(d => this.rollDiceNotationWithBreakdown(d, { rerollOnOneOrTwo: hasGreatWeaponFighting }));
          const totals = baseBreakdowns.map(r => r.total);
          // Crit doubling for attack-roll spells (dice only)
          if (spell.castType === 'attack_roll' && isCritical && finalDiceList.length > 0) {
            finalDiceList.forEach((notation, idx) => {
              if (!/^\s*\d+[dD]\d+/.test(String(notation))) return;
              const extra = this.rollDiceNotationWithBreakdown(String(notation), { rerollOnOneOrTwo: hasGreatWeaponFighting });
              totals[idx] = (totals[idx] || 0) + extra.total;
            });
          }
          // Elemental Adept adjustment
          const eaEffect = (spell.effects || []).find(e => e?.type === 'ELEMENTAL_ADEPT');
          const damageType = eff?.properties?.damageType ? String(eff.properties.damageType) : '';
          if (eaEffect && damageType && eaEffect?.properties?.element === damageType) {
            const onesFromBase = baseBreakdowns.reduce((sum, b) => sum + (b.rolls?.filter((r: number) => r === 1).length || 0), 0);
            if (onesFromBase > 0) {
              const delta = onesFromBase * 1;
              if (totals.length > 0) { totals[0] = (totals[0] || 0) + delta; }
            }
          }
          // Ability-mod bonus via levelScaling: add after dice (not doubled on crit)
          const abilityBonuses = this.computeAbilityBonusPerEntry(levelScaling, playerLevel, finalDiceList.length);
          abilityBonuses.forEach((b, idx) => { if (b) { totals[idx] = (totals[idx] || 0) + b; } });
          const joined = totals.join(', ');
          const typeText = eff?.properties?.damageType ? ` ${String(eff.properties.damageType)} damage` : '';
          additions.push(`${x.label}: ${joined}${typeText}`);
        }
        if (additions.length > 0) {
          const originalDescription = description;
          description += (description?.trim().endsWith('.') ? '' : '') + ` + ` + additions.join(', ');
          try { console.log('[Spell][AfterExtras]', { spell: spell.name, original: originalDescription, additions, final: description, endsWithPeriod: description.endsWith('.') }); } catch {}
        }
      }

      // Append +10dmg if power-shot toggle active (first by order)
      const powerShot = (spell.effects || [])
        .filter(e => (e?.type === 'GREAT_WEAPON_MASTER' || e?.type === 'SHARPSHOOTER') && !!e?.properties?.menuToggleChecked)
        .sort((a: any, b: any) => (Number(a?.order || 0) - Number(b?.order || 0)))[0];
      if (powerShot) {
        description += `+10dmg`;
      }

      // Append cast level info only for spells that use slots (base level 1+)
      if ((spell.level ?? 0) >= 1) {
        description += ` (cast at level ${slotLevel})`;
      }

      this.actionResults[spell.id_suggestion] = description;
    }

    const desc = String(this.actionResults[spell.id_suggestion] || '');
    try { console.log('[Spell][BeforeEmit]', { type: `SPELL_CAST_${spell.id_suggestion}`, description: desc, endsWithPeriod: desc.endsWith('.') }); } catch {}
    this.spellCasted.emit({
      type: `SPELL_CAST_${spell.id_suggestion}`,
      description: desc
    });
  }

  private addDice(a: string, b: string): string {
    // Combine dice notations a + b when sides match, otherwise join with '+'
    const parse = (s: string) => s.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
    const pa = parse(a);
    const pb = parse(b);
    if (pa && pb && pa[2] === pb[2]) {
      const count = parseInt(pa[1], 10) + parseInt(pb[1], 10);
      const modA = pa[3] && pa[4] ? (pa[3] === '-' ? -parseInt(pa[4], 10) : parseInt(pa[4], 10)) : 0;
      const modB = pb[3] && pb[4] ? (pb[3] === '-' ? -parseInt(pb[4], 10) : parseInt(pb[4], 10)) : 0;
      const mod = modA + modB;
      return `${count}d${pa[2]}${mod !== 0 ? (mod > 0 ? '+' + mod : String(mod)) : ''}`;
    }
    return `${a} + ${b}`;
  }

  private parseDiceList(input: string | string[]): string[] {
    if (Array.isArray(input)) {
      return input.filter(s => typeof s === 'string').map(s => s.trim()).filter(Boolean);
    }
    if (!input || typeof input !== 'string') return [];
    return input
      .split(',')
      .map(s => s.trim())
      .filter(Boolean);
  }

  private applySlotAndLevelScalingToDiceList(
    baseDiceList: string[],
    selectedSlot: number,
    baseSpellLevel: number,
    slotScaling: any,
    levelScaling: any,
    characterLevel: number
  ): string[] {
    let result: string[] = [...baseDiceList];

    // Slot scaling: adds dice per slot above base level
    const slotsAbove = (baseSpellLevel >= 1)
      ? Math.max(0, (selectedSlot || baseSpellLevel) - baseSpellLevel)
      : 0;

    const perSlotDice: string | undefined = slotScaling && typeof slotScaling.perSlotDice === 'string' ? slotScaling.perSlotDice : undefined;
    const separateRoll: boolean = !!(slotScaling && (slotScaling.separateRoll === true));

    if (perSlotDice && slotsAbove > 0) {
      if (separateRoll) {
        for (let i = 0; i < slotsAbove; i++) {
          result.push(perSlotDice);
        }
      } else {
        for (let i = 0; i < slotsAbove; i++) {
          // Merge into the first entry (create one if empty)
          if (result.length === 0) {
            result.push(perSlotDice);
          } else {
            result[0] = this.addDice(result[0], perSlotDice);
          }
        }
      }
    }

    // Level scaling: cumulative steps
    if (Array.isArray(levelScaling)) {
      const steps = levelScaling
        .filter((step: any) => typeof step?.level === 'number' && step?.level <= characterLevel)
        .sort((a: any, b: any) => a.level - b.level);

      steps.forEach((step: any) => {
        // New: setDice replaces the base/first entry at this step
        const stepSetDice: string | undefined = typeof step?.setDice === 'string' ? step.setDice : undefined;
        if (stepSetDice && stepSetDice.trim()) {
          if (result.length === 0) { result.push(stepSetDice); }
          else { result[0] = stepSetDice; }
        }

        const stepDice: string | undefined = typeof step?.addDice === 'string' ? step.addDice : undefined;
        const stepCount: number | undefined = typeof step?.addCount === 'number' ? step.addCount : undefined;
        const stepSeparate: boolean = !!step?.separateRoll;

        if (typeof stepCount === 'number' && stepCount > 0) {
          const diceToAdd = stepDice || (result[0] || '').trim();
          if (!diceToAdd) return;
          if (stepSeparate) {
            for (let i = 0; i < stepCount; i++) { result.push(diceToAdd); }
          } else {
            for (let i = 0; i < stepCount; i++) {
              if (result.length === 0) { result.push(diceToAdd); }
              else { result[0] = this.addDice(result[0], diceToAdd); }
            }
          }
        }

        if (stepDice && (typeof stepCount !== 'number')) {
          // Single dice addition
          if (stepSeparate) {
            result.push(stepDice);
          } else {
            if (result.length === 0) { result.push(stepDice); }
            else { result[0] = this.addDice(result[0], stepDice); }
          }
        }
      });
    }

    return result;
  }

  private applyScalingToDice(
    baseDice: string,
    selectedSlot: number,
    baseSpellLevel: number,
    slotScaling: any,
    levelScaling: any,
    characterLevel: number
  ): string {
    let result = baseDice;

    // Slot scaling: adds dice per slot above base level
    const slotsAbove = (baseSpellLevel >= 1)
      ? Math.max(0, (selectedSlot || baseSpellLevel) - baseSpellLevel)
      : 0;
    if (slotScaling && typeof slotScaling.perSlotDice === 'string' && slotsAbove > 0) {
      for (let i = 0; i < slotsAbove; i++) {
        result = this.addDice(result, slotScaling.perSlotDice);
      }
    }

    // Level scaling: steps can set or add dice at given character levels
    if (Array.isArray(levelScaling)) {
      const steps = levelScaling
        .filter((step: any) => typeof step?.level === 'number' && step?.level <= characterLevel)
        .sort((a: any, b: any) => a.level - b.level);
      steps.forEach((step: any) => {
        const stepSetDice: string | undefined = typeof step?.setDice === 'string' ? step.setDice : undefined;
        if (stepSetDice && stepSetDice.trim()) {
          result = stepSetDice;
        }
        const addDiceStr: string | undefined = typeof step?.addDice === 'string' ? step.addDice : undefined;
        if (addDiceStr) {
          result = this.addDice(result, addDiceStr);
        }
      });
    }

    return result;
  }

  private rollDiceNotation(
    diceNotation: string,
    options?: { rerollOnOneOrTwo?: boolean }
  ): { total: number; breakdown: string } {
    if (!diceNotation || typeof diceNotation !== 'string' || !diceNotation.trim()) {
      return { total: 0, breakdown: '' };
    }

    const parts = diceNotation.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
    if (!parts) {
      const staticValue = parseInt(diceNotation.trim(), 10);
      if (!isNaN(staticValue)) {
        return { total: staticValue, breakdown: String(staticValue) };
      }
      return { total: 0, breakdown: diceNotation };
    }

    const numDice = parseInt(parts[1], 10);
    const diceType = parseInt(parts[2], 10);
    let modifier = 0;
    if (parts[3] && parts[4]) {
      modifier = parseInt(parts[4], 10);
      if (parts[3] === '-') { modifier = -modifier; }
    }

    const rolls: number[] = [];
    for (let i = 0; i < numDice; i++) {
      let roll = Math.floor(Math.random() * diceType) + 1;
      if (options?.rerollOnOneOrTwo && (roll === 1 || roll === 2)) {
        const prev = roll;
        const reroll = Math.floor(Math.random() * diceType) + 1;
        roll = reroll; // must use the new result even if 1 or 2
        console.log('[GWF] Reroll d' + diceType + ':', prev, '->', reroll);
      }
      rolls.push(roll);
    }
    const sum = rolls.reduce((a, b) => a + b, 0);
    const total = sum + modifier;
    const breakdown = `${rolls.join('+')}${modifier ? (modifier > 0 ? '+' + modifier : String(modifier)) : ''}`;
    return { total, breakdown };
  }

  private rollDiceNotationWithBreakdown(
    diceNotation: string,
    options?: { rerollOnOneOrTwo?: boolean }
  ): { total: number; rolls: number[]; modifier: number; breakdown: string } {
    if (!diceNotation || typeof diceNotation !== 'string' || !diceNotation.trim()) {
      return { total: 0, rolls: [], modifier: 0, breakdown: '' };
    }

    // Support ability-mod tokens like "str", "dex", ..., optionally with +/- integer offsets, e.g., "cha+1"
    try {
      const trimmed = diceNotation.trim();
      const abilMatch = trimmed.toLowerCase().match(/^(str|dex|con|int|wis|cha)\s*([+-]\s*\d+)?$/);
      if (abilMatch) {
        const abilityKey = String(abilMatch[1]).toLowerCase();
        const rawOffset = (abilMatch[2] || '').replace(/\s+/g, '');
        const offset = rawOffset ? parseInt(rawOffset, 10) : 0;
        const dict = this.abilityModifiers?.() || {} as any;
        const base = Number((dict as any)[abilityKey] ?? 0) || 0;
        const total = base + offset;
        const label = abilityKey.toUpperCase() + (offset ? (offset > 0 ? `+${offset}` : String(offset)) : '');
        return { total, rolls: [], modifier: 0, breakdown: label };
      }
    } catch {}

    const parts = diceNotation.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
    if (!parts) {
      const staticValue = parseInt(diceNotation.trim(), 10);
      if (!isNaN(staticValue)) {
        return { total: staticValue, rolls: [staticValue], modifier: 0, breakdown: String(staticValue) };
      }
      return { total: 0, rolls: [], modifier: 0, breakdown: diceNotation };
    }

    const numDice = parseInt(parts[1], 10);
    const diceType = parseInt(parts[2], 10);
    let modifier = 0;
    if (parts[3] && parts[4]) {
      modifier = parseInt(parts[4], 10);
      if (parts[3] === '-') { modifier = -modifier; }
    }

    const rolls: number[] = [];
    for (let i = 0; i < numDice; i++) {
      let roll = Math.floor(Math.random() * diceType) + 1;
      if (options?.rerollOnOneOrTwo && (roll === 1 || roll === 2)) {
        const prev = roll;
        const reroll = Math.floor(Math.random() * diceType) + 1;
        roll = reroll; // must use the new result even if 1 or 2
        console.log('[GWF] Reroll d' + diceType + ':', prev, '->', reroll);
      }
      rolls.push(roll);
    }
    const sum = rolls.reduce((a, b) => a + b, 0);
    const total = sum + modifier;
    const breakdown = `${rolls.join('+')}${modifier ? (modifier > 0 ? '+' + modifier : String(modifier)) : ''}`;
    return { total, rolls, modifier, breakdown };
  }

  private normalizeSignSequences(text: string): string {
    if (!text) { return text; }
    // Replace "+-" (with optional spaces) with "-"; keep any surrounding spacing minimal
    return text.replace(/\+\s*-\s*/g, '-');
  }

  openEditModal(spell: Spell, isNew: boolean = false): void {
    const ref = this.dialogService.open(SpellEditorComponent, {
      header: `Edit Spell: ${spell.name}`,
      width: '60vw',
      data: {
        spell: spell,
        isNew: isNew
      }
    });

    ref.onClose.subscribe((result: { wasSaved: boolean, isNew: boolean, spell?: Spell } | undefined) => {
      if (result?.wasSaved) {
        if (result.isNew && result.spell) {
          // Emit the event to add the new spell (only when user saves)
          console.log('[SpellbookDisplay] User saved new spell -> emit spellAdded', { id: result.spell.id_suggestion });
          this.spellAdded.emit(result.spell);
        } else {
          // State updated via service inside editor for existing spells
        }
      } else {
        // User cancelled - if isNew, the spell was never added so no cleanup needed
        console.log('[SpellbookDisplay] User cancelled', { isNew });
      }
    });
  }

  addNewSpell(): void {
    const newSpell: Spell = {
      id_suggestion: `new-${Math.random().toString(36).substring(2, 9)}`,
      name: 'New Spell',
      description: '',
      type: 'SPELL',
      level: 0,
      isPassive: true,
      template: '{{name}}',
      effects: [],
      tags: [],
      properties: { tags: [], effects: [] }
    };
    console.log('[SpellbookDisplay] addNewSpell -> opening editor (spell will be added on save)', { id: newSpell.id_suggestion });
    // Don't emit spellAdded here - wait for user to save in the editor
    this.openEditModal(newSpell, true);
  }

  // Open roll options on right-click for attack-roll spells
  callSpellModeDialog(spell: Spell, $event: MouseEvent): void {
    // Allow opening for non-attack spells if TOOLS effect is present (to select attribute)
    if (spell.castType !== 'attack_roll') {
      const hasTools = Array.isArray(spell?.effects) && (spell.effects as any[]).some(e => e?.type === 'TOOLS');
      if (!hasTools) return; // no panel unless tools present
    }
    $event.preventDefault();
    this.selectedItem.set(spell);
    this.lastSpellContextEvent = $event;
    this.confirmationService.confirm({
      target: $event.target as EventTarget,
      acceptVisible: false,
      rejectVisible: false,
      closable: true
    });
  }

  // Receive selected roll mode from the options panel
  onSpellRollModeSelected(mode: RollState): void {
    this.selectedSpellRollMode.set(mode || RollStateEnum.NORMAL);
    const spell = this.selectedItem();
    if (!spell) { return; }

    // Close the popup after selection
    this.confirmationService.close();

    const spellLevel = spell.level ?? 0;
    if (spellLevel === -1 || spellLevel === 0) {
      // Cantrips and abilities cast immediately at level 0
      this.castSpell(spell, 0, this.selectedSpellRollMode());
      return;
    }

    // Determine available and valid slots
    const playerLevel = this.playerCardStateService.playerCard$()?.level ?? 1;
    const availableSlots = this.spellcastingService.getAvailableSlots(playerLevel);
    const baseLevel = Math.max(1, spellLevel || 1);
    const validSlots = availableSlots.filter(l => l >= baseLevel);
    const hasHigher = validSlots.some(l => l > baseLevel);
    const defaultSlot = validSlots.length ? validSlots[0] : baseLevel;

    if (!hasHigher) {
      this.castSpell(spell, defaultSlot, this.selectedSpellRollMode());
      return;
    }

    // Open slot chooser anchored to last context event
    this.slotOptions = validSlots.map(l => ({ label: `Level ${l}`, value: l }));
    if (this.slotPanel && this.lastSpellContextEvent) {
      this.slotPanel.toggle(this.lastSpellContextEvent);
    }
  }

  // Persist toggle change
  onSpellExtraToggleChanged(evt: { id: string; checked: boolean }): void {
    const spell = this.selectedItem();
    if (!spell) return;
    const maybeTools = typeof evt?.id === 'string' && evt.id.includes('::') ? evt.id.split('::') : null;
    let updated: Spell;
    if (maybeTools && maybeTools.length === 2) {
      const [effectId, attr] = maybeTools as [string, string];
      updated = { ...spell, effects: (spell.effects || []).map(e => e.id === effectId ? ({ ...e, properties: { ...e.properties, selectedAttr: attr } }) : e) } as any;
    } else {
      updated = { ...spell, effects: (spell.effects || []).map(e => e.id === evt.id ? ({ ...e, properties: { ...e.properties, menuToggleChecked: evt.checked } }) : e) } as any;
    }
    // Persist in player card
    const current = this.playerCardStateService.playerCard$();
    if (current && Array.isArray(current.spells)) {
      const updatedSpells = current.spells.map(s => s.id_suggestion === (updated as any).id_suggestion ? updated : s);
      this.playerCardStateService.markManualEdit();
      this.playerCardStateService.updatePlayerCard({ ...current, spells: updatedSpells } as any);
      this.selectedItem.set(updated);
    }
  }

  // ---- CHARGES helpers (spells) ----
  getChargesEffects(spell: Spell): Effect[] {
    const effs = (spell?.effects || []) as Effect[];
    return effs.filter(e => e?.type === 'CHARGES');
  }

  chargesUiMode(spell: Spell, effect: Effect): 'checkboxes' | 'counter' | 'none' {
    const max = this.computeMaxCharges(spell, effect);
    if (max === 'unlimited') return 'none';
    const uiMode = (effect?.properties?.uiMode as string) || 'auto';
    const threshold = 10;
    if (uiMode === 'checkboxes') return (max as number) > threshold ? 'counter' : 'checkboxes';
    if (uiMode === 'counter') return 'counter';
    return (max as number) > threshold ? 'counter' : 'checkboxes';
  }

  computeMaxCharges(spell: Spell, effect: Effect): number | 'unlimited' {
    const level = this.playerCardStateService.playerCard$()?.level ?? 1;
    const abilityMods = this.abilityModifiers() || {};
    const pb = this.playerCardStateService.getProficiencyBonus(level);
    // Compute locally only; avoid side-effects during template evaluation
    return this.chargesService.computeMax(effect?.properties || {}, { level, abilityModifiers: abilityMods, proficiencyBonus: pb });
  }

  getChargesUsed(effect: Effect): number {
    const used = Number(effect?.properties?.chargesUsed ?? 0);
    return Number.isFinite(used) ? Math.max(0, Math.floor(used)) : 0;
  }

  private setChargesUsedOnSpell(spell: Spell, effectId: string, nextUsed: number): void {
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const updatedSpell = { ...spell, effects: (spell.effects || []).map((e: any) => e.id === effectId ? ({ ...e, properties: { ...e.properties, chargesUsed: nextUsed } }) : e) } as any;
    const curSpells = Array.isArray(current.spells) ? current.spells : [];
    const updatedSpells = curSpells.map((s: any) => s.id_suggestion === spell.id_suggestion ? updatedSpell : s);
    this.playerCardStateService.updatePlayerCard({ ...current, spells: updatedSpells } as any);
  }

  onChargesCheckboxClick(spell: Spell, effect: Effect, indexOneBased: number): void {
    const max = this.computeMaxCharges(spell, effect);
    if (max === 'unlimited') return;
    const currentUsed = this.getChargesUsed(effect);
    const nextUsed = indexOneBased <= currentUsed ? indexOneBased - 1 : indexOneBased;
    const clamped = Math.max(0, Math.min(nextUsed, max as number));
    this.setChargesUsedOnSpell(spell, effect.id, clamped);
  }

  onChargesCounterAdjust(spell: Spell, effect: Effect, delta: number): void {
    const max = this.computeMaxCharges(spell, effect);
    if (max === 'unlimited') return;
    const currentUsed = this.getChargesUsed(effect);
    const clamped = Math.max(0, Math.min(currentUsed + delta, max as number));
    this.setChargesUsedOnSpell(spell, effect.id, clamped);
  }

  chargesLabel(effect: Effect): string { return (effect?.properties?.label as string) || 'Charges'; }
  chargesInfo(effect: Effect): string { return (effect?.properties?.infoText as string) || ''; }

  range(n: number): number[] {
    const count = Number.isFinite(n) && n > 0 ? Math.floor(n) : 0;
    return Array.from({ length: count }, (_, i) => i);
  }

  getParentName(parent: { kind: 'ITEM' | 'SPELL'; id: string }): string {
    const playerCard = this.playerCardStateService.playerCard$();
    if (!playerCard || !parent) return 'Unknown';

    if (parent.kind === 'SPELL') {
      const spell = (playerCard.spells || []).find(s => s.id_suggestion === parent.id);
      return spell?.name || 'Unknown Spell';
    } else if (parent.kind === 'ITEM') {
      const item = (playerCard.loot || []).find(i => i.item_id_suggestion === parent.id);
      return item?.name || 'Unknown Item';
    }

    return 'Unknown';
  }

  maxCharges(spell: Spell, effect: Effect): number {
    const m = this.computeMaxCharges(spell, effect);
    return m === 'unlimited' ? 0 : (m as number);
  }

  private rollD20(): number {
    return Math.floor(Math.random() * 20) + 1;
  }

  private rollD20WithMode(mode: RollState): number {
    if (mode === RollStateEnum.ADVANTAGE) {
      return Math.max(this.rollD20(), this.rollD20());
    } else if (mode === RollStateEnum.DISADVANTAGE) {
      return Math.min(this.rollD20(), this.rollD20());
    } else {
      return this.rollD20();
    }
  }

  // Halfling Lucky helper (spell-scoped)
  private applyHalflingLuckyToDie(initial: number, stacks: number): { value: number; triggers: number } {
    if (stacks <= 0) return { value: initial, triggers: 0 };
    let current = initial;
    let triggers = 0;
    let remaining = stacks;
    while (remaining > 0 && current === 1) {
      current = this.rollD20();
      triggers += 1;
      remaining -= 1;
    }
    return { value: current, triggers };
  }

  private formatLuckyDieDisplayForSpell(initial: number, adjusted: { value: number; triggers: number }): string {
    if (!adjusted || adjusted.triggers <= 0) return String(initial);
    if (initial === adjusted.value) return String(initial);
    return `${initial}\u2192${adjusted.value}`;
  }

  // Compute per-entry ability-mod bonuses from levelScaling steps
  private computeAbilityBonusPerEntry(
    levelScaling: any,
    characterLevel: number,
    entriesCount: number
  ): number[] {
    const bonuses: number[] = new Array(Math.max(0, entriesCount || 0)).fill(0);
    const steps = Array.isArray(levelScaling)
      ? levelScaling.filter((s: any) => typeof s?.level === 'number' && s.level <= characterLevel)
      : [];
    if (steps.length === 0 || entriesCount <= 0) return bonuses;
    const mods = this.abilityModifiers?.() || {};
    for (const step of steps) {
      const keyRaw = typeof step?.addAbilityMod === 'string' ? step.addAbilityMod : '';
      if (!keyRaw) continue;
      const key = String(keyRaw).toLowerCase();
      const mod = Number(mods?.[key] ?? 0);
      if (!mod) continue; // ignore zero to keep chip clean
      const applyTo = step?.applyTo === 'each' ? 'each' : 'first';
      if (applyTo === 'each') {
        for (let i = 0; i < bonuses.length; i++) bonuses[i] += mod;
      } else {
        bonuses[0] = (bonuses[0] || 0) + mod;
      }
    }
    return bonuses;
  }

  // Track enabled toggles per-session for current spell popup
  private _lastEnabledToggleIdsForSpell: string[] | null = null;
  onSpellRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    this._lastEnabledToggleIdsForSpell = Array.isArray(payload?.enabledToggleIds) ? payload.enabledToggleIds : null;
    this.onSpellRollModeSelected(payload?.rollState || RollStateEnum.NORMAL);
  }

  private computeCheckBonusAmount(effect: any, abilityMods: { [k: string]: number }): number {
    let total = 0;
    const dice = typeof effect?.properties?.dice === 'string' ? effect.properties.dice : '';
    const flat = typeof effect?.properties?.flat === 'number' ? effect.properties.flat : undefined;
    const abil = typeof effect?.properties?.abilityMod === 'string' ? String(effect.properties.abilityMod).toLowerCase() : '';
    if (dice) {
      const res = this.rollDiceNotation(dice);
      if (!res || typeof res.total !== 'number') {
        console.warn('[CHECK_BONUS][Spell] Invalid dice', dice, 'on', effect?.id);
      } else {
        total += res.total;
      }
    }
    if (typeof flat === 'number' && flat >= 0) total += flat;
    if (abil && typeof abilityMods?.[abil] === 'number') total += (abilityMods as any)[abil] || 0;
    return total;
  }
}
