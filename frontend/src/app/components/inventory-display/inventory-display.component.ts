import {
  Component,
  Input,
  OnInit,
  OnChanges,
  SimpleChanges,
  Output,
  EventEmitter,
  inject,
  WritableSignal, signal, computed
} from '@angular/core';
import { InventoryItem } from '../../shared/interfaces/inventory.interface';
import { NgForOf, NgIf } from '@angular/common';
import { ButtonDirective } from 'primeng/button';
import { Tooltip } from 'primeng/tooltip';
import { ConfirmPopupModule } from 'primeng/confirmpopup';
import {
  RollOptionsPanelComponent,
  RollState, RollStateEnum, RollExtraToggle
} from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { ConfirmationService, MessageService, MenuItem } from 'primeng/api';
import { ItemEditorComponent } from './item-editor/item-editor.component';
import { DialogService } from 'primeng/dynamicdialog';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { SpeedDialModule } from 'primeng/speeddial';
import { TemplateRendererService } from '../../services/template-renderer.service';
import { SafeHtml } from '@angular/platform-browser';
import { NgClass } from '@angular/common';
import { Effect } from '../../shared/interfaces/effects.interface';
import { ChargesService } from '../../services/charges.service';
import { CheckboxModule } from 'primeng/checkbox';
import { FormsModule } from '@angular/forms';

@Component({
  selector: 'app-inventory-display',
  templateUrl: './inventory-display.component.html',
  styleUrls: ['./inventory-display.component.scss'],
  imports: [
    NgForOf,
    NgIf,
    ButtonDirective,
    Tooltip,
    ConfirmPopupModule,
    RollOptionsPanelComponent,
    SpeedDialModule,
    NgClass,
    CheckboxModule,
    FormsModule
  ],
  providers: [
    MessageService,
    ConfirmationService,
    DialogService
  ],
  standalone: true
})
export class InventoryDisplayComponent implements OnInit, OnChanges {
  @Input() inventoryItems: InventoryItem[] = [];
  selectedMode: WritableSignal<string> = signal(RollStateEnum.NORMAL);
  selectedItem: WritableSignal<InventoryItem> = signal(null);
  private confirmationService: ConfirmationService = inject(ConfirmationService);
  private dialogService: DialogService = inject(DialogService);
  private messageService: MessageService = inject(MessageService);
  private playerCardStateService: PlayerCardStateService = inject(PlayerCardStateService);
  private templateRenderer = inject(TemplateRendererService);
  private chargesService = inject(ChargesService);

  abilityModifiers = computed(() => {
    return this.playerCardStateService.abilityModifiers$();
  });
  groupedByCategory = computed(() => {
    return this.inventoryItems.reduce((acc, item) => {
      const categoryName = this.categoryDisplayNames[item.type] || this.categoryDisplayNames['OTHER'];
      if (!acc[categoryName]) {
        acc[categoryName] = [];
      }
      acc[categoryName].push(item);
      return acc;
    }, {} as { [key: string]: InventoryItem[] });
  });
  modeLabels = {
    [RollStateEnum.ADVANTAGE]: 'Advantage',
    [RollStateEnum.NORMAL]: 'Normal',
    [RollStateEnum.DISADVANTAGE]: 'Disadvantage'
  };

  // New: computed toggles for selected item
  itemExtraToggles = computed<RollExtraToggle[]>(() => {
    const it = this.selectedItem();
    const effects = it?.properties?.effects || [];

    // Base toggles from effects that explicitly expose a menu toggle
    const baseToggles = effects
      .filter((e: any) => !!e?.properties?.menuToggleEnabled)
      .map((e: any) => ({ id: e.id, label: String(e?.properties?.menuToggleLabel || e?.name || ''), checked: !!e?.properties?.menuToggleChecked }))
      .filter(t => !!t.label);

    // Always include GWM/Sharpshooter with fixed labels; default checked = false when absent
    const special: RollExtraToggle[] = effects
      .filter((e: any) => e?.type === 'GREAT_WEAPON_MASTER' || e?.type === 'SHARPSHOOTER')
      .map((e: any) => ({ id: e.id, label: e.type === 'GREAT_WEAPON_MASTER' ? 'Great Weapon Master' : 'Sharpshooter', checked: !!e?.properties?.menuToggleChecked }));

    // Include Savage Attacker as a fixed-label toggle when present on the item; default unchecked when absent
    const savage: RollExtraToggle[] = effects
      .filter((e: any) => e?.type === 'SAVAGE_ATTACKER')
      .map((e: any) => ({ id: e.id, label: 'Savage Attacker', checked: !!e?.properties?.menuToggleChecked }));

    // Include CHECK_BONUS effects present on this item for attacks; default checked = true, label = effect.name
    const checkBonus: RollExtraToggle[] = effects
      .filter((e: any) => {
        if (e?.type !== 'CHECK_BONUS') return false;
        const raw = e?.properties?.appliesTo;
        const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
        return list.includes('attack');
      })
      .map((e: any) => ({ id: e.id, label: String(e?.name || 'Bonus'), checked: true }));

    // Include ADVANTAGE_TOGGLE as menu toggle if exposed
    const advantageToggles: RollExtraToggle[] = effects
      .filter((e: any) => e?.type === 'ADVANTAGE_TOGGLE' && !!e?.properties?.menuToggleEnabled)
      .map((e: any) => ({ id: e.id, label: String(e?.properties?.menuToggleLabel || e?.name || 'Advantage'), checked: !!e?.properties?.menuToggleChecked }))
      .filter(t => !!t.label);

    // TOOLS ability selection: for each TOOLS effect, create 6 exclusive checkboxes (one group per effect)
    const toolsGroups: RollExtraToggle[] = ([] as RollExtraToggle[]).concat(...effects
      .filter((e: any) => e?.type === 'TOOLS')
      .map((e: any) => {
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
    // Deduplicate by id (in case labels were manually set previously)
    const dedupMap = new Map<string, RollExtraToggle>();
    toggles.forEach(t => { if (t.label) dedupMap.set(t.id, t); });

    return Array.from(dedupMap.values()).sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));
  });

  categorizedItems: { [key: string]: InventoryItem[] } = {};
  categoryOrder: string[] = ['WEAPON', 'ARMOR', 'CONSUMABLE', 'MISC_ITEM', 'OTHER'];
  categoryDisplayNames: { [key: string]: string } = {
    'WEAPON': 'Weapon',
    'ARMOR': 'Armor',
    'CONSUMABLE': 'Consumable',
    'MISC_ITEM': 'Misc items',
    'OTHER': 'Other'
  };
  damageRollResults: { [itemId: string]: number | null } = {};
  actionResults: { [itemId: string]: string | null } = {};
  @Output() emitRollResults: EventEmitter<{[key: string]: string}> = new EventEmitter();
  @Output() itemUsed = new EventEmitter<InventoryItem>();
  @Output() itemAdded = new EventEmitter<InventoryItem>();
  itemAddOptions: MenuItem[];

  ngOnInit(): void {
    console.log('[InventoryDisplay] ngOnInit', {
      inputLength: Array.isArray(this.inventoryItems) ? this.inventoryItems.length : 'n/a'
    });
    this.categorizeItems();
    this.itemAddOptions = [
      {
        icon: 'pi pi-shield',
        tooltip: 'Add Armor',
        command: () => this.addNewItem('ARMOR')
      },
      {
        icon: 'pi pi-bolt',
        tooltip: 'Add Weapon',
        command: () => this.addNewItem('WEAPON')
      },
      {
        icon: 'pi pi-fw pi-box',
        tooltip: 'Add Item',
        command: () => this.addNewItem('MISC_ITEM')
      }
    ];
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['inventoryItems']) {
      const prevLen = (changes['inventoryItems'].previousValue || [])?.length || 0;
      const currLen = (changes['inventoryItems'].currentValue || [])?.length || 0;
      console.log('[InventoryDisplay] ngOnChanges inventoryItems', { prevLen, currLen, firstChange: changes['inventoryItems'].firstChange });
      if (this.inventoryItems) {
      this.inventoryItems.forEach(item => {
        if (!item.properties) {
          item.properties = { effects: [] };
        }
      });
      this.categorizeItems();
      this.damageRollResults = {};
      this.actionResults = {};
      }
    }
  }

  private categorizeItems(): void {
    if(!this.inventoryItems || !Array.isArray(this.inventoryItems)) return;

    this.categorizedItems = {};
    this.categoryOrder.forEach(categoryKey => {
      if (this.categoryDisplayNames[categoryKey]) {
        this.categorizedItems[this.categoryDisplayNames[categoryKey]] = [];
      }
    });

    this.inventoryItems.forEach(item => {
      let categoryName = this.categoryDisplayNames[item.type] || this.categoryDisplayNames['OTHER'];
      if (!this.categorizedItems[categoryName]) {
        this.categorizedItems[categoryName] = [];
      }
      this.categorizedItems[categoryName].push(item);
    });
    try {
      const counts: any = {};
      Object.keys(this.categorizedItems).forEach(k => counts[k] = this.categorizedItems[k]?.length || 0);
      console.log('[InventoryDisplay] categorizeItems', { total: this.inventoryItems.length, byCategory: counts });
    } catch {}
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

  // Halfling Lucky helpers (item-scoped)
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

  private formatLuckyDieDisplay(original: number, adjusted: { value: number; triggers: number }): string {
    if (!adjusted || adjusted.triggers <= 0) return String(original);
    if (original === adjusted.value) return String(original);
    return `${original}\u2192${adjusted.value}`;
  }

  objectKeys(obj: any): string[] {
    return Object.keys(obj || {})
      .filter(displayName => obj[displayName] && obj[displayName].length > 0);
  }

  getRenderedTemplate(item: InventoryItem): SafeHtml {
    const result = this.templateRenderer.renderItemTemplate(item);
    return result;
  }

  hasToolsEffect(item: InventoryItem): boolean {
    try {
      return Array.isArray(item?.properties?.effects) && (item.properties.effects as any[]).some(e => e?.type === 'TOOLS');
    } catch { return false; }
  }

  hasAttackAction(item: InventoryItem): boolean {
    // Attack button renders for WEAPONs that have effects
    return item?.type === 'WEAPON' && Array.isArray(item?.properties?.effects) && (item.properties.effects as any[]).length > 0;
  }

  hasCastAction(item: InventoryItem): boolean {
    // Inventory items generally don't cast; keep hook for future item-cast support
    return false;
  }

  isItemEquipped(item: InventoryItem): boolean {
    return (item as any)?.equipped !== false;
  }

  toggleEquip(item: InventoryItem): void {
    const itemId = (item as any).item_id_suggestion || (item as any).id_suggestion;
    this.playerCardStateService.toggleEquip(itemId);
    const nowEquipped = !((item as any)?.equipped === true ? false : (item as any)?.equipped === false ? true : false);
    this.messageService.add({ severity: nowEquipped ? 'success' : 'warn', summary: nowEquipped ? 'Equipped' : 'Unequipped', detail: item.name });
  }

  rollAttackAndDamage(item: InventoryItem, mode: RollState = RollStateEnum.NORMAL): void {

    if ((item.type !== 'WEAPON') || !item.properties.effects) {
      return;
    }

    const effects = item.properties.effects;

    // If an ADVANTAGE_TOGGLE is present and checked, force roll mode accordingly
    try {
      const advToggles = (effects || []).filter((e: any) => e?.type === 'ADVANTAGE_TOGGLE' && !!e?.properties?.menuToggleChecked);
      const adv = advToggles.find((e: any) => String(e?.properties?.advantageType || 'advantage') === 'advantage');
      const dis = advToggles.find((e: any) => String(e?.properties?.advantageType || 'advantage') === 'disadvantage');
      if (adv) mode = RollStateEnum.ADVANTAGE;
      else if (dis) mode = RollStateEnum.DISADVANTAGE;
    } catch {}

		// Collect placeholders present in the item's template (this defines desired output structure)
		const template = item.template || '';
		const placeholderIds: string[] = Array.from(template.matchAll(/\{\{([^}]+)\}\}/g)).map(m => String(m[1]).trim());

    // Helper: detect intended type from placeholder id
    const inferTypeFromId = (id: string): string | null => {
      const low = id.toLowerCase();
      if (low.includes('d20')) return 'D20_ROLL';
      if (low === 'proficiency' || low === 'pb' || low.includes('prof')) return 'PROFICIENCY';
      if (low === 'attack_stat' || low === 'attack' || low.includes('atk')) return 'ATTACK_STAT';
      if (low === 'magic_bonus' || low === 'magic' || low.includes('bonus')) return 'MAGIC_BONUS';
      if (low.startsWith('damage') || low.includes('damage')) return 'DAMAGE';
      return null;
    };

    // Build mapping placeholderId -> effect (try exact id, then by inferred type in order)
    const usedEffects = new Set<string>();
    const placeholderToEffect: { [id: string]: any | null } = {};

    // Ensure D20 effect exists if template asks for it (auto-fix minimal)
    if (placeholderIds.some(id => inferTypeFromId(id) === 'D20_ROLL') && !effects.some(e => e.type === 'D20_ROLL')) {
      effects.push({ id: 'd20_roll', name: 'Dice', type: 'D20_ROLL', properties: { dice: '1d20' }, order: (effects?.length || 0) + 1 });
    }

		placeholderIds.forEach(pid => {
      const exact = effects.find(e => e.id === pid);
      if (exact) {
				placeholderToEffect[pid] = exact; usedEffects.add(exact.id);
				return;
      }
      const inferred = inferTypeFromId(pid);
      if (!inferred) { placeholderToEffect[pid] = null; return; }
      const candidate = effects.find(e => e.type === inferred && !usedEffects.has(e.id));
			if (candidate) { placeholderToEffect[pid] = candidate; usedEffects.add(candidate.id); }
      else { placeholderToEffect[pid] = null; }
    });

    // Pull core bonuses
    const attackStatEffect = effects.find(e => e.type === 'ATTACK_STAT');
    const proficiencyEffect = effects.find(e => e.type === 'PROFICIENCY');
    const magicBonusEffect = effects.find(e => e.type === 'MAGIC_BONUS');

    const attackStatKey = attackStatEffect?.properties?.attackStat;
    const abilityMod = attackStatKey ? (this.abilityModifiers()?.[attackStatKey] || 0) : 0;
    const proficiencyBonus = proficiencyEffect ? this.playerCardStateService.getProficiencyBonus(this.playerCardStateService.playerCard$().level) : 0;
    const magicBonus = magicBonusEffect?.properties?.bonus || 0;
    const totalBonus = abilityMod + proficiencyBonus + magicBonus;

    // Improved Critical: compute threshold for this item (most generous)
    const improvedCritThresholds = Array.isArray(effects)
      ? effects.filter(e => e?.type === 'IMPROVED_CRITICAL')
          .map((e: any) => Number(e?.properties?.critThreshold))
          .filter((v: any) => Number.isFinite(v) && v >= 2 && v <= 19)
      : [];
    const critThreshold = improvedCritThresholds.length > 0 ? Math.min(...improvedCritThresholds) : 20;

    // Roll attack d20 with Halfling Lucky (item-scoped) applied before adv/disadv selection
    const halflingLuckyStacks = Array.isArray(effects) ? effects.filter(e => e?.type === 'HALFLING_LUCKY').length : 0;
    let d20Roll: number;
    let isNatural20: boolean = false;
    let isNatural1: boolean = false;
    let isCritical: boolean = false;
    let halflingLuckyAnnotation = '';
    let halflingLuckyAnnotationPlain = '';
    let d20RollDisplay = '';
    let d20RollDetails = '';

    if (mode === RollStateEnum.ADVANTAGE || mode === RollStateEnum.DISADVANTAGE) {
      const first = this.rollD20();
      const second = this.rollD20();
      const adjFirst = this.applyHalflingLuckyToDie(first, halflingLuckyStacks);
      const adjSecond = this.applyHalflingLuckyToDie(second, halflingLuckyStacks);
      const totalTriggers = (adjFirst.triggers || 0) + (adjSecond.triggers || 0);
      d20Roll = mode === RollStateEnum.ADVANTAGE
        ? Math.max(adjFirst.value, adjSecond.value)
        : Math.min(adjFirst.value, adjSecond.value);
      isNatural20 = d20Roll === 20;
      isNatural1 = d20Roll === 1;
      isCritical = d20Roll !== 1 && d20Roll >= critThreshold;
      d20RollDisplay = `${this.formatLuckyDieDisplay(first, adjFirst)}, ${this.formatLuckyDieDisplay(second, adjSecond)}`;
      halflingLuckyAnnotation = totalTriggers > 0 ? ` (Halfling Lucky x${totalTriggers})` : '';
      halflingLuckyAnnotationPlain = totalTriggers > 0 ? `Halfling Lucky x${totalTriggers}` : '';
      d20RollDetails = `Rolls: [${d20RollDisplay}] -> Used ${d20Roll}${halflingLuckyAnnotationPlain ? halflingLuckyAnnotationPlain : ''}`;
    } else {
      const initial = this.rollD20();
      const adjusted = this.applyHalflingLuckyToDie(initial, halflingLuckyStacks);
      d20Roll = adjusted.value;
      isNatural20 = d20Roll === 20;
      isNatural1 = d20Roll === 1;
      isCritical = d20Roll !== 1 && d20Roll >= critThreshold;
      d20RollDisplay = this.formatLuckyDieDisplay(initial, adjusted);
      halflingLuckyAnnotation = adjusted.triggers > 0 ? ` (Halfling Lucky x${adjusted.triggers})` : '';
      halflingLuckyAnnotationPlain = adjusted.triggers > 0 ? `Halfling Lucky x${adjusted.triggers}` : '';
      d20RollDetails = `Roll: ${d20RollDisplay}${halflingLuckyAnnotationPlain ? halflingLuckyAnnotationPlain : ''}`;
    }

    // Build rollResults for every placeholder present in template
    const rollResults: { [effectId: string]: string } = {};

    // Detect Great Weapon Fighting on this item only
    const hasGreatWeaponFighting = Array.isArray(effects) && effects.some(e => e?.type === 'GREAT_WEAPON_FIGHTING');
    if (hasGreatWeaponFighting) {
      console.log('[GWF] Active for item:', item?.name || (item as any)?.item_id_suggestion);
    }
    // Detect Elemental Adept on this item only
    const eaEffect = Array.isArray(effects) ? effects.find(e => e?.type === 'ELEMENTAL_ADEPT') : null;
    if (eaEffect) {
      console.log('[Elemental Adept] Active for item:', item?.name || (item as any)?.item_id_suggestion, 'element:', eaEffect?.properties?.element);
    }

    // Determine power-shot style toggle (GWM/Sharpshooter): first occurrence by order that is checked
    const powerShotEffect = (Array.isArray(effects) ? [...effects] : [])
      .filter((e: any) => (e?.type === 'GREAT_WEAPON_MASTER' || e?.type === 'SHARPSHOOTER') && !!e?.properties?.menuToggleChecked)
      .sort((a: any, b: any) => (Number(a?.order || 0) - Number(b?.order || 0)))[0] || null;

    // Track first DAMAGE for crit doubling
    let firstDamageResolved = false;

		for (const pid of placeholderIds) {
      const eff = placeholderToEffect[pid];
      const inferredType = inferTypeFromId(pid);
      const type = eff?.type || inferredType;

      switch (type) {
        case 'D20_ROLL': {
          // Provide only the detailed rolls in parentheses (remove leading used number)
          const base = `(${d20RollDetails})`;
          // Apply -5 after the D20 if power-shot toggle is active
          let d20Text = powerShotEffect ? `${base}-5` : base;

          // Apply CHECK_BONUS toggles present on this item for attacks or tools, adding "+X (Name)" entries
          const sumCheckBonusParts: string[] = [];
          const bonuses = (effects as any[])
            .filter(e => {
              if (e?.type !== 'CHECK_BONUS') return false;
              const raw = e?.properties?.appliesTo;
              const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
              // Include if attack, and also include if this item has a TOOLS effect and list includes 'tool'
              const hasTools = (effects as any[]).some(x => x?.type === 'TOOLS');
              return list.includes('attack') || (hasTools && list.includes('tool'));
            }) as any[];
          for (const cb of bonuses) {
            // Only apply if user left it checked in the panel; when no panel interaction, default is ON
            const enabledIds = this._lastEnabledToggleIdsForItem || null;
            const isEnabled = !enabledIds || enabledIds.includes(cb.id);
            if (!isEnabled) continue;
            const bonusVal = this.computeCheckBonusAmount(cb, this.abilityModifiers() || {});
            if (bonusVal > 0) {
              sumCheckBonusParts.push(`+${bonusVal} (${String(cb.name || 'Bonus')})`);
            }
          }
          if (sumCheckBonusParts.length) {
            d20Text = d20Text + sumCheckBonusParts.join('');
          }

          rollResults[pid] = d20Text;
          break;
        }
        case 'PROFICIENCY': {
          // Display as (Prof: X)
          rollResults[pid] = `(Prof: ${String(proficiencyBonus)})`;
          break;
        }
        case 'ATTACK_STAT': {
          rollResults[pid] = String(abilityMod);
          break;
        }
        case 'TOOLS': {
          // Tools placeholder resolves to selected ability modifier (fallback: defaultAttr, then 'int')
          const selected = String((eff?.properties?.selectedAttr as string) || (eff?.properties?.defaultAttr as string) || 'int').toLowerCase();
          const mod = (this.abilityModifiers() || {})[selected] || 0;
          const label = selected.toUpperCase();
          // Display as (*ATTR*: X)
          rollResults[pid] = `(${label}: ${String(mod)})`;
          break;
        }
        case 'MAGIC_BONUS': {
          rollResults[pid] = String(magicBonus);
          break;
        }
			case 'DAMAGE': {
			  // Parse dice list and apply level scaling (items ignore slot upcasting)
			  const baseDiceInput = (eff?.properties?.dice as string) || '';
				  if (!baseDiceInput) { try { console.log('[DAMAGE][Skip-NoDice]', { pid, effectId: eff?.id, derived: !!(eff as any)?.grantedBy?.isDerivedEffect }); } catch {} rollResults[pid] = ''; break; }

				  // Respect optional menu toggle for both derived and non-derived effects.
				  // Default policy when toggle is enabled and menuToggleChecked is undefined:
				  //  - Derived child effects default ON (true)
				  //  - Non-derived effects default OFF (false)
				  const toggleEnabled = !!eff?.properties?.menuToggleEnabled;
				  const isDerivedChild = !!(eff as any)?.grantedBy?.isDerivedEffect;
				  const toggleCheckedExplicit = (eff as any)?.properties?.menuToggleChecked;
				  const toggleCheckedEffective = toggleEnabled
					? ((typeof toggleCheckedExplicit === 'boolean') ? toggleCheckedExplicit : (isDerivedChild ? true : false))
					: true;
				  if (toggleEnabled && !toggleCheckedEffective) {
					try { console.log('[DAMAGE][Skip-UncheckedToggle]', { pid, effectId: eff?.id, derived: isDerivedChild }); } catch {}
					rollResults[pid] = '';
					break;
				  }

			  const levelScaling = eff?.properties?.levelScaling;

				  const finalDiceList = this.applyLevelScalingToDiceListForItem(
				this.parseDiceListForItem(baseDiceInput),
				levelScaling,
				this.playerCardStateService.playerCard$()?.level ?? 1
			  );

			  // Determine if Savage Attacker applies: only for the first DAMAGE placeholder in template order
			  let useSavageAttacker = false;
			  const effectsArr = effects as any[];
			  const saEffect = Array.isArray(effectsArr) ? effectsArr.find(e => e?.type === 'SAVAGE_ATTACKER') : null;
			  const saChecked = !!(saEffect && saEffect.properties && saEffect.properties.menuToggleChecked);
			  if (saEffect && saChecked) {
				const firstDamagePlaceholderId = placeholderIds.find(ph => {
				  const effById = effectsArr.find(e => e.id === ph);
				  return effById?.type === 'DAMAGE';
				});
				useSavageAttacker = firstDamagePlaceholderId === pid;
			  }

			  // Helper to compute totals for one candidate
			  const computeTotals = (): number[] => {
				const baseBreakdowns = finalDiceList.map(d => this.parseAndRollDiceWithBreakdown(d, { rerollOnOneOrTwo: hasGreatWeaponFighting })) as any[];
				const totalsPerEntry: number[] = baseBreakdowns.map(r => r.total as number);
				if (isCritical && finalDiceList.length > 0) {
				  finalDiceList.forEach((notation, idx) => {
					const extra = this.parseAndRollDiceWithOptions(notation, { rerollOnOneOrTwo: hasGreatWeaponFighting }) as any;
					if (!(extra as any).error) { totalsPerEntry[idx] = (totalsPerEntry[idx] || 0) + (extra.total as number); }
				  });
				}
				// Elemental Adept adjustment after rerolls
				const damageType = eff?.properties?.damageType ? String(eff.properties.damageType) : '';
				const ea = Array.isArray(effects) ? effects.find(e => e?.type === 'ELEMENTAL_ADEPT') : null;
				if (ea && damageType && ea?.properties?.element === damageType) {
				  const onesFromBase = baseBreakdowns.reduce((sum: number, b: any) => sum + (b.rolls?.filter((r: number) => r === 1).length || 0), 0);
				  if (onesFromBase > 0 && totalsPerEntry.length > 0) totalsPerEntry[0] = (totalsPerEntry[0] || 0) + onesFromBase * 1;
				}
				// Ability-mod bonus via levelScaling: add after dice (not doubled on crit)
				const abilityBonuses = this.computeAbilityBonusPerEntryForItem(levelScaling, finalDiceList.length);
				abilityBonuses.forEach((b, idx) => { if (b) { totalsPerEntry[idx] = (totalsPerEntry[idx] || 0) + b; } });
				return totalsPerEntry;
			  };

			  let totalsPerEntry: number[];
			  if (useSavageAttacker) {
				const candA = computeTotals();
				const candB = computeTotals();
				const sumA = candA.reduce((a, b) => a + b, 0);
				const sumB = candB.reduce((a, b) => a + b, 0);
				const used = sumB > sumA ? 'B' : 'A';
				console.log('[Savage Attacker][Item]', (item?.name || (item as any)?.item_id_suggestion || ''), 'effectId:', pid, 'A =', candA, 'sumA =', sumA, '| B =', candB, 'sumB =', sumB, '-> used', used);
				totalsPerEntry = sumB > sumA ? candB : candA;
			  } else {
				// Roll each entry with optional GWF; on crit, add an extra roll of the same notation
				const baseBreakdowns = finalDiceList.map(d => this.parseAndRollDiceWithBreakdown(d, { rerollOnOneOrTwo: hasGreatWeaponFighting })) as any[];
				totalsPerEntry = baseBreakdowns.map(r => r.total as number);
				if (isCritical && finalDiceList.length > 0) {
				  finalDiceList.forEach((notation, idx) => {
					const extra = this.parseAndRollDiceWithOptions(notation, { rerollOnOneOrTwo: hasGreatWeaponFighting }) as any;
					if (!(extra as any).error) { totalsPerEntry[idx] = (totalsPerEntry[idx] || 0) + (extra.total as number); }
				  });
				}
				// Elemental Adept adjustment after rerolls
				const damageType = eff?.properties?.damageType ? String(eff.properties.damageType) : '';
				const ea = Array.isArray(effects) ? effects.find(e => e?.type === 'ELEMENTAL_ADEPT') : null;
				if (ea && damageType && ea?.properties?.element === damageType) {
				  const onesFromBase = baseBreakdowns.reduce((sum: number, b: any) => sum + (b.rolls?.filter((r: number) => r === 1).length || 0), 0);
				  if (onesFromBase > 0) { if (totalsPerEntry.length > 0) totalsPerEntry[0] = (totalsPerEntry[0] || 0) + onesFromBase * 1; }
				}
				// Ability-mod bonus via levelScaling: add after dice (not doubled on crit)
				const abilityBonuses = this.computeAbilityBonusPerEntryForItem(levelScaling, finalDiceList.length);
				abilityBonuses.forEach((b, idx) => { if (b) { totalsPerEntry[idx] = (totalsPerEntry[idx] || 0) + b; } });
			  }

			  // Savage Attacks (Half-Orc) — items only and only for melee weapons, on criticals add one extra die of the first damage entry to the first placeholder only
			  const hasSavageAttacks = Array.isArray(effects) && effects.some(e => e?.type === 'SAVAGE_ATTACKS');
			  const isMeleeWeapon = String((item as any)?.range_type || 'MELEE') === 'MELEE';
			  const isFirstDamagePlaceholder = placeholderIds.find(ph => { const effById = (effects as any[]).find(e => e.id === ph); return effById?.type === 'DAMAGE'; }) === pid;
			  if (hasSavageAttacks && isMeleeWeapon && isCritical && finalDiceList.length > 0 && isFirstDamagePlaceholder) {
				// Extra roll uses the first dice notation only, added to the first entry total
				const firstNotation = finalDiceList[0];
				const extra = this.parseAndRollDiceWithOptions(firstNotation, { rerollOnOneOrTwo: hasGreatWeaponFighting }) as any;
				if (!(extra as any).error) {
				  totalsPerEntry[0] = (totalsPerEntry[0] || 0) + (extra.total as number);
				  console.log('[Savage Attacks][Item]', (item?.name || (item as any)?.item_id_suggestion || ''), 'pid:', pid, 'crit d20:', d20Roll, 'extra roll', firstNotation, '->', (extra.total as number));
				}
			  }

              const joined = totalsPerEntry.join(', ');
              const damageType = eff?.properties?.damageType ? String(eff.properties.damageType) : '';
              // Respect custom template tokens when provided
              const defaultTpl = '+{{DAMAGE}}{{TYPE_SUFFIX}}';
              const rawTpl = (typeof (eff as any)?.properties?.customTemplate === 'string' && String((eff as any).properties.customTemplate).trim())
                ? String((eff as any).properties.customTemplate).trim()
                : defaultTpl;
              const hasDamageToken = /\{\{\s*DAMAGE\s*\}\}/.test(rawTpl);
              const ensuredTpl = hasDamageToken ? rawTpl : (rawTpl + ' {{DAMAGE}}');
              const typeSuffix = damageType ? ` ${damageType} dmg` : ' dmg';
              rollResults[pid] = ensuredTpl
                .replace(/\{\{\s*DAMAGE\s*\}\}/g, joined)
                .replace(/\{\{\s*TYPE_SUFFIX\s*\}\}/g, typeSuffix);
			  break;
			}
        default: {
          // Unknown or non-combat effect: leave empty so renderer drops it
          rollResults[pid] = '';
          break;
        }
      }
    }

		// Render a single chat line based on the item's template
		let description = this.templateRenderer.renderTemplateForChat(item, rollResults);

    // Normalize sign sequences like "+-1" -> "-1"
    description = this.normalizeSignSequences(description);

    // Append extra DAMAGE toggles (alphabetical, not present in template)
    const extraAdditions: string[] = [];
    const enabledExtras = (effects || [])
      .filter((e: any) => e?.type === 'DAMAGE' && e?.properties?.menuToggleEnabled && e?.properties?.menuToggleChecked)
      .sort((a: any, b: any) => String(a?.properties?.menuToggleLabel || a?.name || '').localeCompare(String(b?.properties?.menuToggleLabel || b?.name || ''), undefined, { sensitivity: 'base' }));
    if (enabledExtras.length > 0) {
      const placeholderIdsSet = new Set(placeholderIds);
      enabledExtras.forEach((eff: any) => {
        if (placeholderIdsSet.has(eff.id)) return; // already included
        const baseDiceInput = (eff?.properties?.dice as string) || '';
        if (!baseDiceInput) return;
        const levelScaling = eff?.properties?.levelScaling;
        const finalDiceList = this.applyLevelScalingToDiceListForItem(
          this.parseDiceListForItem(baseDiceInput),
          levelScaling,
          this.playerCardStateService.playerCard$()?.level ?? 1
        );
        const baseBreakdowns = finalDiceList.map((d: string) => this.parseAndRollDiceWithBreakdown(d, { rerollOnOneOrTwo: hasGreatWeaponFighting })) as any[];
        const totals = baseBreakdowns.map(r => r.total as number);
        if (isCritical && finalDiceList.length > 0) {
          finalDiceList.forEach((notation, idx) => {
            const extra = this.parseAndRollDiceWithOptions(notation, { rerollOnOneOrTwo: hasGreatWeaponFighting }) as any;
            if (!(extra as any).error) totals[idx] = (totals[idx] || 0) + (extra.total as number);
          });
        }
        const ea = Array.isArray(effects) ? effects.find(e => e?.type === 'ELEMENTAL_ADEPT') : null;
        const damageType = eff?.properties?.damageType ? String(eff.properties.damageType) : '';
        if (ea && damageType && ea?.properties?.element === damageType) {
          const onesFromBase = baseBreakdowns.reduce((sum: number, b: any) => sum + (b.rolls?.filter((r: number) => r === 1).length || 0), 0);
          if (onesFromBase > 0 && totals.length > 0) totals[0] = (totals[0] || 0) + onesFromBase * 1;
        }
        const abilityBonuses = this.computeAbilityBonusPerEntryForItem(levelScaling, finalDiceList.length);
        abilityBonuses.forEach((b, idx) => { if (b) { totals[idx] = (totals[idx] || 0) + b; } });
        const dmgTypeShort = eff?.properties?.damageType ? ` ${String(eff.properties.damageType)}` : '';
        const label = String(eff?.properties?.menuToggleLabel || eff?.name || '');
        if (label) extraAdditions.push(`${label}: +${totals.join(', ')}${dmgTypeShort} dmg`);
      });
    }
		if (extraAdditions.length > 0) {
		  description += (description?.trim().endsWith('.') ? '' : '') + ` + ` + extraAdditions.join(', ');
		  try { console.log('[Attack][RenderedExtras]', extraAdditions); } catch {}
		}

    // If power-shot toggle active, append +10dmg at end
    if (powerShotEffect) {
      description += ` +10 dmg`;
    }

    // Append TOOL-related CHECK_BONUS at end (if item has TOOLS and bonuses apply to 'tool')
    try {
      const hasTools = Array.isArray(effects) && effects.some(e => e?.type === 'TOOLS');
      if (hasTools) {
        const bonuses = (effects as any[]).filter(e => {
          if (e?.type !== 'CHECK_BONUS') return false;
          const raw = e?.properties?.appliesTo;
          const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
          return list.includes('tool');
        }) as any[];
        const parts: string[] = [];
        for (const cb of bonuses) {
          const enabledIds = this._lastEnabledToggleIdsForItem || null;
          const isEnabled = !enabledIds || enabledIds.includes(cb.id);
          if (!isEnabled) continue;
          const bonusVal = this.computeCheckBonusAmount(cb, this.abilityModifiers() || {});
          if (bonusVal > 0) parts.push(`+${bonusVal} (${String(cb.name || 'Bonus')})`);
        }
        if (parts.length) description = `${description}${parts.join('')}`;
      }
    } catch {}

    // Append crit annotation if relevant
    if (isNatural1) {
      description += ' (natural 1!)';
    } else if (isCritical) {
      description += ` (natural ${d20Roll} - critical!)`;
    }

    // NEW: Prefix for advantage/disadvantage
    if (mode === RollStateEnum.ADVANTAGE) {
      description = `(Rolled with advantage!) ${description}`;
    } else if (mode === RollStateEnum.DISADVANTAGE) {
      description = `(Rolled with disadvantage!) ${description}`;
    }

    // Emit one unified message
    this.emitRollResults.emit({
      type: `WEAPON_ATTACK_${(item as any).item_id_suggestion || (item as any).id_suggestion}`,
      description
    });

    // Save last action text for UI (optional)
    this.actionResults[(item as any).item_id_suggestion || (item as any).id_suggestion] = description;

    this.confirmationService.close();
  }

  // Receive roll panel emit with mode and enabled toggles; persist per-session for current selected item
  private _lastEnabledToggleIdsForItem: string[] | null = null;
  onItemRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    this._lastEnabledToggleIdsForItem = Array.isArray(payload?.enabledToggleIds) ? payload.enabledToggleIds : null;
    const it = this.selectedItem();
    if (!it) return;
    if (it.type === 'WEAPON') this.rollAttackAndDamage(it, payload?.rollState || RollStateEnum.NORMAL);
    else if (it.type === 'CONSUMABLE') this.useConsumable(it);
    else if (this.hasToolsEffect(it)) this.useItemGeneric(it, payload?.rollState || RollStateEnum.NORMAL);
  }

  // Generic Use for items whose template should render (e.g., items with TOOLS effect)
  useItemGeneric(item: InventoryItem, mode: RollState = RollStateEnum.NORMAL): void {
    if (!item?.template || !Array.isArray(item?.properties?.effects)) return;
    const effects = item.properties.effects as any[];

    // Map placeholders in template to computed values
    const template = item.template || '';
    const placeholderIds: string[] = Array.from(template.matchAll(/\{\{([^}]+)\}\}/g)).map(m => String(m[1]).trim());
    const rollResults: { [id: string]: string } = {};

    for (const pid of placeholderIds) {
      const eff = effects.find(e => e.id === pid) || null;
      if (!eff) continue;
      switch (eff.type) {
        case 'D20_ROLL': {
          const notation = String((eff?.properties?.dice as string) || '1d20');
          if (/^\s*1[dD]20(\s*[+-]\s*\d+)?\s*$/.test(notation)) {
            // Apply Halfling Lucky stacks and adv/disadv like attacks
            const halflingLuckyStacks = (effects || []).filter(e => e?.type === 'HALFLING_LUCKY').length;
            let details = '';
            if (mode === RollStateEnum.ADVANTAGE || mode === RollStateEnum.DISADVANTAGE) {
              const first = this.rollD20();
              const second = this.rollD20();
              const adjFirst = this.applyHalflingLuckyToDie(first, halflingLuckyStacks);
              const adjSecond = this.applyHalflingLuckyToDie(second, halflingLuckyStacks);
              const used = mode === RollStateEnum.ADVANTAGE
                ? Math.max(adjFirst.value, adjSecond.value)
                : Math.min(adjFirst.value, adjSecond.value);
              const totalTriggers = (adjFirst.triggers || 0) + (adjSecond.triggers || 0);
              const annotation = totalTriggers > 0 ? `Halfling Lucky x${totalTriggers}` : '';
              const rollsDisplay = `${this.formatLuckyDieDisplay(first, adjFirst)}, ${this.formatLuckyDieDisplay(second, adjSecond)}`;
              const prefix = 'Rolls';
              details = `${prefix}: [${rollsDisplay}] -> Used ${used}${annotation ? ' ' + annotation : ''}`;
            } else {
              const initial = this.rollD20();
              const adjusted = this.applyHalflingLuckyToDie(initial, halflingLuckyStacks);
              const annotation = adjusted.triggers > 0 ? `Halfling Lucky x${adjusted.triggers}` : '';
              details = `Roll: ${this.formatLuckyDieDisplay(initial, adjusted)}${annotation ? ' ' + annotation : ''}`;
            }
            rollResults[pid] = `(${details})`;
          } else {
            const res = this.parseAndRollDiceWithBreakdown(notation);
            if (!(res as any).error) rollResults[pid] = String((res as any).total);
            else rollResults[pid] = notation;
          }
          break;
        }
        case 'TOOLS': {
          const selected = String((eff?.properties?.selectedAttr as string) || (eff?.properties?.defaultAttr as string) || 'int').toLowerCase();
          const mod = (this.abilityModifiers() || {})[selected] || 0;
          const label = selected.toUpperCase();
          rollResults[pid] = `(${label}: ${String(mod)})`;
          break;
        }
        case 'PROFICIENCY': {
          const level = this.playerCardStateService.playerCard$()?.level ?? 1;
          const pb = this.playerCardStateService.getProficiencyBonus(level);
          rollResults[pid] = `(Prof: ${String(pb)})`;
          break;
        }
        case 'ATTACK_STAT': {
          const key = String(eff?.properties?.attackStat || '').toLowerCase();
          const mod = (this.abilityModifiers() || {})[key] || 0;
          rollResults[pid] = String(mod);
          break;
        }
        default: {
          // leave others to outputTemplate or empty
          break;
        }
      }
    }

    let description = this.templateRenderer.renderTemplateForChat(item, rollResults);
    description = this.normalizeSignSequences(description);

    // Append CHECK_BONUS(tool) if present and enabled
    try {
      const bonuses = effects.filter(e => e?.type === 'CHECK_BONUS');
      const parts: string[] = [];
      for (const cb of bonuses) {
        const raw = cb?.properties?.appliesTo;
        const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
        if (!list.includes('tool')) continue;
        const enabledIds = this._lastEnabledToggleIdsForItem || null;
        const isEnabled = !enabledIds || enabledIds.includes(cb.id);
        if (!isEnabled) continue;
        const bonusVal = this.computeCheckBonusAmount(cb, this.abilityModifiers() || {});
        if (bonusVal > 0) parts.push(`+${bonusVal} (${String(cb.name || 'Bonus')})`);
      }
      if (parts.length) description = `${description}${parts.join('')}`;
    } catch {}

    this.emitRollResults.emit({ type: `ITEM_USE_${(item as any).item_id_suggestion || (item as any).id_suggestion}`, description });
    this.actionResults[(item as any).item_id_suggestion || (item as any).id_suggestion] = description;
    this.confirmationService.close();
  }

  // Compute combined CHECK_BONUS amount for a single effect
  private computeCheckBonusAmount(effect: any, abilityMods: { [k: string]: number }): number {
    let total = 0;
    const dice = typeof effect?.properties?.dice === 'string' ? effect.properties.dice : '';
    const flat = typeof effect?.properties?.flat === 'number' ? effect.properties.flat : undefined;
    const abil = typeof effect?.properties?.abilityMod === 'string' ? String(effect.properties.abilityMod).toLowerCase() : '';
    if (dice) {
      const res = this.parseAndRollDiceWithOptions(dice);
      if ((res as any).error) {
        console.warn('[CHECK_BONUS][Item] Invalid dice', dice, 'on', effect?.id);
      } else {
        total += (res as any).total as number;
      }
    }
    if (typeof flat === 'number' && flat >= 0) total += flat;
    if (abil && typeof abilityMods?.[abil] === 'number') total += (abilityMods as any)[abil] || 0;
    return total;
  }

  private parseDiceListForItem(input: string | string[]): string[] {
    if (Array.isArray(input)) {
      return input.filter(s => typeof s === 'string').map(s => s.trim()).filter(Boolean);
    }
    if (!input || typeof input !== 'string') return [];
    return input.split(',').map(s => s.trim()).filter(Boolean);
  }

  private addDiceForItem(a: string, b: string): string {
    const parse = (s: string) => s.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
    const pa = parse(a); const pb = parse(b);
    if (pa && pb && pa[2] === pb[2]) {
      const count = parseInt(pa[1], 10) + parseInt(pb[1], 10);
      const modA = pa[3] && pa[4] ? (pa[3] === '-' ? -parseInt(pa[4], 10) : parseInt(pa[4], 10)) : 0;
      const modB = pb[3] && pb[4] ? (pb[3] === '-' ? -parseInt(pb[4], 10) : parseInt(pb[4], 10)) : 0;
      const mod = modA + modB;
      return `${count}d${pa[2]}${mod !== 0 ? (mod > 0 ? '+' + mod : String(mod)) : ''}`;
    }
    return `${a} + ${b}`;
  }

  private applyLevelScalingToDiceListForItem(
    baseDiceList: string[],
    levelScaling: any,
    characterLevel: number
  ): string[] {
    let result: string[] = [...baseDiceList];
    if (!Array.isArray(levelScaling)) return result;
    const steps = levelScaling
      .filter((s: any) => typeof s?.level === 'number' && s.level <= characterLevel)
      .sort((a: any, b: any) => a.level - b.level);
    steps.forEach((step: any) => {
      // Support setDice: replace the base/first entry when reached
      const stepSetDice: string | undefined = typeof step?.setDice === 'string' ? step.setDice : undefined;
      if (stepSetDice && stepSetDice.trim()) {
        if (result.length === 0) result.push(stepSetDice);
        else result[0] = stepSetDice;
      }
      const stepDice: string | undefined = typeof step?.addDice === 'string' ? step.addDice : undefined;
      const stepCount: number | undefined = typeof step?.addCount === 'number' ? step.addCount : undefined;
      const stepSeparate: boolean = !!step?.separateRoll;
      if (typeof stepCount === 'number' && stepCount > 0) {
        const diceToAdd = stepDice || (result[0] || '').trim();
        if (!diceToAdd) return;
        if (stepSeparate) {
          for (let i = 0; i < stepCount; i++) result.push(diceToAdd);
        } else {
          for (let i = 0; i < stepCount; i++) {
            if (result.length === 0) result.push(diceToAdd);
            else result[0] = this.addDiceForItem(result[0], diceToAdd);
          }
        }
      }
      if (stepDice && (typeof stepCount !== 'number')) {
        if (stepSeparate) result.push(stepDice);
        else {
          if (result.length === 0) result.push(stepDice);
          else result[0] = this.addDiceForItem(result[0], stepDice);
        }
      }
    });
    return result;
  }

  private computeAbilityBonusPerEntryForItem(levelScaling: any, entriesCount: number): number[] {
    const bonuses: number[] = new Array(Math.max(0, entriesCount || 0)).fill(0);
    const steps = Array.isArray(levelScaling) ? levelScaling.filter((s: any) => typeof s?.level === 'number' && s.level <= (this.playerCardStateService.playerCard$()?.level ?? 1)) : [];
    if (steps.length === 0 || entriesCount <= 0) return bonuses;
    const dict = this.abilityModifiers() || {};
    for (const step of steps) {
      const keyRaw = typeof step?.addAbilityMod === 'string' ? step.addAbilityMod : '';
      if (!keyRaw) continue;
      const key = String(keyRaw).toLowerCase();
      const mod = Number(dict?.[key] ?? 0);
      if (!mod) continue;
      const applyTo = step?.applyTo === 'each' ? 'each' : 'first';
      if (applyTo === 'each') { for (let i = 0; i < bonuses.length; i++) bonuses[i] += mod; }
      else { bonuses[0] = (bonuses[0] || 0) + mod; }
    }
    return bonuses;
  }

  private parseAndRollDiceWithOptions(
    diceNotation: string,
    options?: { rerollOnOneOrTwo?: boolean }
  ): { total: number; error: null } | { total: null; error: string } {
    if (!diceNotation || typeof diceNotation !== 'string') {
      return { total: null, error: `Invalid dice notation: ${diceNotation}` };
    }

    const parts = diceNotation.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
    if (parts) {
      const numDice = parseInt(parts[1], 10);
      const diceType = parseInt(parts[2], 10);
      let modifier = 0;
      if (parts[3] && parts[4]) {
        modifier = parseInt(parts[4], 10);
        if (parts[3] === '-') { modifier = -modifier; }
      }

      let total = 0;
      for (let i = 0; i < numDice; i++) {
        let roll = Math.floor(Math.random() * diceType) + 1;
        if (options?.rerollOnOneOrTwo && (roll === 1 || roll === 2)) {
          const prev = roll;
          const reroll = Math.floor(Math.random() * diceType) + 1;
          roll = reroll; // must use new result even if 1 or 2
          console.log('[GWF] Reroll d' + diceType + ':', prev, '->', reroll);
        }
        total += roll;
      }
      total += modifier;
      return { total, error: null };
    }

    const staticValue = parseInt(diceNotation, 10);
    if (!isNaN(staticValue)) {
      return { total: staticValue, error: null };
    }

    return { total: null, error: `Unknown dice notation format: ${diceNotation}` };
  }

  // Helper: same as above but returns individual rolls for post-processing (e.g., Elemental Adept)
  private parseAndRollDiceWithBreakdown(
    diceNotation: string,
    options?: { rerollOnOneOrTwo?: boolean }
  ): { total: number; rolls: number[]; modifier: number; error: null } | { total: null; rolls: number[]; modifier: number; error: string } {
    if (!diceNotation || typeof diceNotation !== 'string') {
      return { total: null, rolls: [], modifier: 0, error: `Invalid dice notation: ${diceNotation}` };
    }

    // Support ability-mod tokens like "str", "dex", ..., optionally with +/- integer offsets, e.g., "cha+1"
    try {
      const trimmed = diceNotation.trim();
      const abilMatch = trimmed.toLowerCase().match(/^(str|dex|con|int|wis|cha)\s*([+-]\s*\d+)?$/);
      if (abilMatch) {
        const abilityKey = String(abilMatch[1]).toLowerCase();
        const rawOffset = (abilMatch[2] || '').replace(/\s+/g, '');
        const offset = rawOffset ? parseInt(rawOffset, 10) : 0;
        const dict = this.abilityModifiers() || {} as any;
        const base = Number((dict as any)[abilityKey] ?? 0) || 0;
        const total = base + offset;
        const label = abilityKey.toUpperCase() + (offset ? (offset > 0 ? `+${offset}` : String(offset)) : '');
        // For items, keep rolls empty and modifier 0 in this synthetic mode
        return { total, rolls: [], modifier: 0, error: null } as any;
      }
    } catch {}

    const parts = diceNotation.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
    if (parts) {
      const numDice = parseInt(parts[1], 10);
      const diceType = parseInt(parts[2], 10);
      let modifier = 0;
      if (parts[3] && parts[4]) {
        modifier = parseInt(parts[4], 10);
        if (parts[3] === '-') { modifier = -modifier; }
      }

      const rolls: number[] = [];
      let total = 0;
      for (let i = 0; i < numDice; i++) {
        let roll = Math.floor(Math.random() * diceType) + 1;
        if (options?.rerollOnOneOrTwo && (roll === 1 || roll === 2)) {
          const prev = roll;
          const reroll = Math.floor(Math.random() * diceType) + 1;
          roll = reroll;
          console.log('[GWF] Reroll d' + diceType + ':', prev, '->', reroll);
        }
        rolls.push(roll);
        total += roll;
      }
      total += modifier;
      return { total, rolls, modifier, error: null };
    }

    const staticValue = parseInt(diceNotation, 10);
    if (!isNaN(staticValue)) {
      return { total: staticValue, rolls: [staticValue], modifier: 0, error: null };
    }

    return { total: null, rolls: [], modifier: 0, error: `Unknown dice notation format: ${diceNotation}` };
  }

  private normalizeSignSequences(text: string): string {
    if (!text) { return text; }
    // Replace "+-" (with optional spaces) with "-"; keep any surrounding spacing minimal
    return text.replace(/\+\s*-\s*/g, '-');
  }

  useConsumable(item: InventoryItem): void {
    if (item.type !== 'CONSUMABLE') return;

    const itemId = (item as any).item_id_suggestion || (item as any).id_suggestion;
    const effects: any[] = Array.isArray(item?.properties?.effects) ? (item as any).properties.effects : [];

    // If no template/effects, fall back to a generic use message
    if (!item?.template || !Array.isArray(effects)) {
      const extra = String((item as any)?.description || '').trim();
      const description = extra ? `Used ${item.name}. ${extra}` : `Used ${item.name}.`;
      this.emitRollResults.emit({ type: `CONSUMABLE_USE_${itemId}`, description });
      this.actionResults[itemId] = description;
      return;
    }

    // Build placeholder id list from the template
    const template = item.template || '';
    const placeholderIds: string[] = Array.from(template.matchAll(/\{\{([^}]+)\}\}/g)).map(m => String(m[1]).trim());
    const rollResults: { [id: string]: string } = {};

    for (const pid of placeholderIds) {
      const eff = effects.find(e => e?.id === pid);
      if (!eff) continue;
      switch (String(eff.type)) {
        case 'D20_ROLL': {
          const notation = String((eff?.properties?.dice as string) || '1d20');
          const res = this.parseAndRollDiceWithBreakdown(notation);
          if (!(res as any).error) rollResults[pid] = `(${String((res as any).total)})`;
          else rollResults[pid] = notation;
          break;
        }
        case 'TOOLS': {
          const selected = String(((eff as any)?.properties?.selectedAttr as string) || ((eff as any)?.properties?.defaultAttr as string) || 'int').toLowerCase();
          const mod = (this.abilityModifiers() || {})[selected] || 0;
          const label = selected.toUpperCase();
          rollResults[pid] = `(${label}: ${String(mod)})`;
          break;
        }
        case 'PROFICIENCY': {
          const level = this.playerCardStateService.playerCard$()?.level ?? 1;
          const pb = this.playerCardStateService.getProficiencyBonus(level);
          rollResults[pid] = `(Prof: ${String(pb)})`;
          break;
        }
        case 'ATTACK_STAT': {
          const key = String(eff?.properties?.attackStat || '').toLowerCase();
          const mod = (this.abilityModifiers() || {})[key] || 0;
          rollResults[pid] = String(mod);
          break;
        }
        case 'HEALING': {
          const base = String((eff as any)?.properties?.healAmount || (eff as any)?.properties?.heal_amount || (eff as any)?.heal_amount || '').trim();
          if (!base) { rollResults[pid] = ''; break; }
          const finalDiceList = this.applyLevelScalingToDiceListForItem(
            this.parseDiceListForItem(base),
            (eff as any)?.properties?.levelScaling,
            this.playerCardStateService.playerCard$()?.level ?? 1
          );
          if (!Array.isArray(finalDiceList) || finalDiceList.length === 0) { rollResults[pid] = ''; break; }
          const totals = finalDiceList.map(notation => {
            const r = this.parseAndRollDiceWithOptions(notation);
            return (r as any).error ? 0 : Number((r as any).total || 0);
          });
          rollResults[pid] = `+${totals.join(', ')} HP`;
          break;
        }
        case 'DAMAGE': {
          const baseDiceInput = String((eff as any)?.properties?.dice || '').trim();
          if (!baseDiceInput) { rollResults[pid] = ''; break; }
          const finalDiceList = this.applyLevelScalingToDiceListForItem(
            this.parseDiceListForItem(baseDiceInput),
            (eff as any)?.properties?.levelScaling,
            this.playerCardStateService.playerCard$()?.level ?? 1
          );
          if (!Array.isArray(finalDiceList) || finalDiceList.length === 0) { rollResults[pid] = ''; break; }
          const totals = finalDiceList.map(notation => {
            const r = this.parseAndRollDiceWithOptions(notation, { rerollOnOneOrTwo: false });
            return (r as any).error ? 0 : Number((r as any).total || 0);
          });
          const joined = totals.join(', ');
          const damageType = (eff as any)?.properties?.damageType ? ` ${String((eff as any).properties.damageType)}` : '';
          const defaultTpl = '+{{DAMAGE}}{{TYPE_SUFFIX}}';
          const rawTpl = (typeof (eff as any)?.properties?.customTemplate === 'string' && String((eff as any).properties.customTemplate).trim())
            ? String((eff as any).properties.customTemplate).trim()
            : defaultTpl;
          const hasDamageToken = /\{\{\s*DAMAGE\s*\}\}/.test(rawTpl);
          const ensuredTpl = hasDamageToken ? rawTpl : (rawTpl + ' {{DAMAGE}}');
          const typeSuffix = damageType ? `${damageType} dmg` : ' dmg';
          rollResults[pid] = ensuredTpl
            .replace(/\{\{\s*DAMAGE\s*\}\}/g, joined)
            .replace(/\{\{\s*TYPE_SUFFIX\s*\}\}/g, typeSuffix);
          break;
        }
        default: {
          // leave others to outputTemplate or empty
          break;
        }
      }
    }

    // Render based on the item's template, like other item flows
    let description = this.templateRenderer.renderTemplateForChat(item, rollResults);
    description = this.normalizeSignSequences(description);

    this.emitRollResults.emit({ type: `CONSUMABLE_USE_${itemId}`, description });
    this.actionResults[itemId] = description;
  }

  private parseAndRollDice(diceNotation: string): { total: number; error: null } | { total: null; error: string } {
    if (!diceNotation || typeof diceNotation !== 'string') {
      return { total: null, error: `Invalid dice notation: ${diceNotation}` };
    }

    // Support ability-mod tokens like "str", "dex", ..., optionally with +/- integer offsets, e.g., "wis-1"
    try {
      const trimmed = diceNotation.trim();
      const abilMatch = trimmed.toLowerCase().match(/^(str|dex|con|int|wis|cha)\s*([+-]\s*\d+)?$/);
      if (abilMatch) {
        const abilityKey = String(abilMatch[1]).toLowerCase();
        const rawOffset = (abilMatch[2] || '').replace(/\s+/g, '');
        const offset = rawOffset ? parseInt(rawOffset, 10) : 0;
        const dict = this.abilityModifiers() || {} as any;
        const base = Number((dict as any)[abilityKey] ?? 0) || 0;
        const total = base + offset;
        return { total, error: null };
      }
    } catch {}

    let total = 0;
    let modifier = 0;
    const parts = diceNotation.trim().match(/(\d+)[dD](\d+)(?:([+-])(\d+))?/);

    if (parts) {
      const numDice = parseInt(parts[1], 10);
      const diceType = parseInt(parts[2], 10);
      if (parts[3] && parts[4]) {
        modifier = parseInt(parts[4], 10);
        if (parts[3] === '-') { modifier = -modifier; }
      }
      for (let i = 0; i < numDice; i++) {
        total += Math.floor(Math.random() * diceType) + 1;
      }
      total += modifier;
      return { total, error: null };
    }

    const staticValue = parseInt(diceNotation, 10);
    if (!isNaN(staticValue)) {
      return { total: staticValue, error: null };
    }

    return { total: null, error: `Unknown dice notation format: ${diceNotation}` };
  }

  callModeDialog(item: InventoryItem, $event: MouseEvent): void {
    $event.preventDefault();
    this.selectedItem.set(item);
    this.confirmationService.confirm({
      target: $event.target as EventTarget,
      acceptVisible: false,
      rejectVisible: false,
      closable: true
    });
  }

  onItemExtraToggleChanged(evt: { id: string; checked: boolean }): void {
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const item = this.selectedItem();
    if (!item) return;
    const itemId = (item as any).item_id_suggestion || (item as any).id_suggestion;

    // Support both simple toggles (menuToggleChecked) and TOOLS exclusive group ids (format: `${effectId}::${attr}`)
    const maybeTools = typeof evt?.id === 'string' && evt.id.includes('::') ? evt.id.split('::') : null;
    let updatedItem: any;
    if (maybeTools && maybeTools.length === 2) {
      const [effectId, attr] = maybeTools as [string, string];
      updatedItem = {
        ...item,
        properties: {
          ...item.properties,
          effects: (item.properties?.effects || []).map((e: any) => e.id === effectId ? ({ ...e, properties: { ...e.properties, selectedAttr: attr } }) : e)
        }
      } as any;
    } else {
      updatedItem = {
        ...item,
        properties: {
          ...item.properties,
          effects: (item.properties?.effects || []).map((e: any) => e.id === evt.id ? ({ ...e, properties: { ...e.properties, menuToggleChecked: evt.checked } }) : e)
        }
      } as any;
    }
    const updatedLoot = (Array.isArray(current.loot) ? current.loot : []) as any[];
    const nextLoot = updatedLoot.map((it: any) => {
      const curId = (it as any).item_id_suggestion || (it as any).id_suggestion;
      return curId === itemId ? updatedItem : it;
    });
    this.playerCardStateService.markManualEdit();
    this.playerCardStateService.updatePlayerCard({ ...current, loot: nextLoot } as any);
    this.selectedItem.set(updatedItem);
  }

  // ---- CHARGES helpers ----
  getChargesEffects(item: InventoryItem): Effect[] {
    const effs = (item?.properties?.effects || []) as Effect[];
    return effs.filter(e => e?.type === 'CHARGES');
  }

  chargesUiMode(item: InventoryItem, effect: Effect): 'checkboxes' | 'counter' | 'none' {
    const max = this.computeMaxCharges(item, effect);
    if (max === 'unlimited') return 'none';
    const uiMode = (effect?.properties?.uiMode as string) || 'auto';
    const threshold = 10;
    if (uiMode === 'checkboxes') return max > threshold ? 'counter' : 'checkboxes';
    if (uiMode === 'counter') return 'counter';
    return max > threshold ? 'counter' : 'checkboxes';
  }

  computeMaxCharges(item: InventoryItem, effect: Effect): number | 'unlimited' {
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

  setChargesUsedOnItem(item: InventoryItem, effectId: string, nextUsed: number): void {
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const itemId = (item as any).item_id_suggestion || (item as any).id_suggestion;
    const updatedItem = {
      ...item,
      properties: {
        ...item.properties,
        effects: (item.properties?.effects || []).map((e: any) => e.id === effectId ? ({ ...e, properties: { ...e.properties, chargesUsed: nextUsed } }) : e)
      }
    } as any;
    const updatedLoot = (Array.isArray(current.loot) ? current.loot : []) as any[];
    const nextLoot = updatedLoot.map((it: any) => {
      const curId = (it as any).item_id_suggestion || (it as any).id_suggestion;
      return curId === itemId ? updatedItem : it;
    });
    this.playerCardStateService.markManualEdit();
    this.playerCardStateService.updatePlayerCard({ ...current, loot: nextLoot } as any);
  }

  onChargesCheckboxClick(item: InventoryItem, effect: Effect, indexOneBased: number): void {
    const max = this.computeMaxCharges(item, effect);
    if (max === 'unlimited') return;
    const currentUsed = this.getChargesUsed(effect);
    const nextUsed = indexOneBased <= currentUsed ? indexOneBased - 1 : indexOneBased;
    const clamped = Math.max(0, Math.min(nextUsed, max));
    this.setChargesUsedOnItem(item, effect.id, clamped);
  }

  onChargesCounterAdjust(item: InventoryItem, effect: Effect, delta: number): void {
    const max = this.computeMaxCharges(item, effect);
    if (max === 'unlimited') return;
    const currentUsed = this.getChargesUsed(effect);
    const clamped = Math.max(0, Math.min(currentUsed + delta, max));
    this.setChargesUsedOnItem(item, effect.id, clamped);
  }

  chargesLabel(effect: Effect): string {
    return (effect?.properties?.label as string) || 'Charges';
  }

  chargesInfo(effect: Effect): string {
    return (effect?.properties?.infoText as string) || '';
  }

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

  maxCharges(item: InventoryItem, effect: Effect): number {
    const m = this.computeMaxCharges(item, effect);
    return m === 'unlimited' ? 0 : (m as number);
  }

  trackByItemId(index: number, item: InventoryItem): string {
    return (item as any).item_id_suggestion || (item as any).id_suggestion || index.toString();
  }

  addNewItem(itemType: 'WEAPON' | 'ARMOR' | 'MISC_ITEM'): void {
    const newItem: InventoryItem = {
      item_id_suggestion: `new-${Math.random().toString(36).substring(2, 9)}`,
      name: 'New Item',
      quantity: 1,
      type: itemType,
      description: '',
      properties: {
        effects: []
      }
    };

    if (itemType === 'WEAPON') {
      newItem.template = '{{name}} {{attack_stat}} ({{proficiency}}) deals {{damage_1}}';
      newItem.properties.effects = [
        {
          id: 'attack_stat',
          name: 'Attack Stat',
          type: 'ATTACK_STAT',
          properties: { attackStat: 'str' },
          order: 1
        },
        {
          id: 'proficiency',
          name: 'Proficiency',
          type: 'PROFICIENCY',
          properties: {},
          order: 2
        },
        {
          id: 'damage_1',
          name: 'Damage',
          type: 'DAMAGE',
          properties: {
            dice: '1d6',
            damageType: 'slashing'
          },
          order: 3
        }
      ];
    } else if (itemType === 'ARMOR') {
      newItem.properties = {
        ...newItem.properties,
        armor_class_value: 10,
        armor_type: 'Light Armor',
        max_dex_bonus: 'NO_LIMIT'
      };
    }

    console.log('[InventoryDisplay] addNewItem -> opening editor (item will be added on save)', { id: (newItem as any).item_id_suggestion, type: itemType });
    // Don't emit itemAdded here - wait for user to save in the editor
    this.openEditModal(newItem, true);
  }

  openEditModal(item: InventoryItem, isNew: boolean = false): void {
    console.log('[InventoryDisplay] openEditModal', { isNew, id: (item as any)?.item_id_suggestion || (item as any)?.id_suggestion, name: item?.name });
    const ref = this.dialogService.open(ItemEditorComponent, {
      header: `Edit Item: ${item.name || 'New Item'}`,
      width: '50vw',
      data: {
        item: item
      }
    });

    ref.onClose.subscribe((result: {item: InventoryItem, isNew: boolean} | undefined) => {
      try {
        const effs: any[] = Array.isArray((result as any)?.item?.properties?.effects) ? (result as any).item.properties.effects : [];
        const sig = effs.map((e: any) => ({ id: e?.id, type: e?.type })).slice(0, 10);
        console.log('[InventoryDisplay] editor closed', {
          resultPresent: !!result,
          isNew: (result as any)?.isNew,
          id: (result as any)?.item?.item_id_suggestion,
          name: (result as any)?.item?.name,
          effectsCount: effs.length,
          effectsSig: sig
        });
        if (result) {
          console.log('[ManualEdit] Detected manual edit via inventory editor', {
            id: (result as any)?.item?.item_id_suggestion,
            isNew: (result as any)?.isNew,
            effectsCount: effs.length
          });
        }
      } catch { console.log('[InventoryDisplay] editor closed (logging failed)'); }
      if (result) {
        if(result.isNew) {
          // Emit the event to add the new item (only when user saves)
          console.log('[InventoryDisplay] User saved new item -> emit itemAdded', { id: (result.item as any).item_id_suggestion });
          this.itemAdded.emit(result.item);
        } else {
          try {
            (this.playerCardStateService as any)._immediateSaveHint = 'manual';
          } catch {}
          this.playerCardStateService.updateItemInInventory(result.item);
        }
      } else {
        // User cancelled - if isNew, the item was never added so no cleanup needed
        console.log('[InventoryDisplay] User cancelled', { isNew });
      }
    });
  }
}
