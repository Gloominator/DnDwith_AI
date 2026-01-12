import {
  Component,
  signal,
  Signal,
  effect,
  input,
  OnInit,
  AfterViewInit,
  inject,
  Output, EventEmitter, WritableSignal, computed, DestroyRef,
  ViewChild
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormControl, FormGroup, FormsModule, ReactiveFormsModule } from '@angular/forms';
import { CardModule } from 'primeng/card';
import { PanelModule } from 'primeng/panel';
import { DividerModule } from 'primeng/divider';
import { AccordionModule } from 'primeng/accordion';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { InputNumberModule } from 'primeng/inputnumber';
import { CheckboxModule } from 'primeng/checkbox';
import { PlayerCard } from '../../shared/interfaces/player-card.interface';
import { SessionStorageService } from '../../services/session-storage.service';
import { sessionStorageKeys } from '../../shared/const/session-storage-keys';
import {
  ValueChangeRippleDirective
} from '../../shared/directives/field-update-ui/value-change-ripple-directive.directive';
import { toSignal } from '@angular/core/rxjs-interop';
import { DiceRollerComponent } from '../dice-roller/dice-roller.component';
import { DiceRollerService } from '../dice-roller/dice-roller.service';
import { InventoryDisplayComponent } from '../inventory-display/inventory-display.component';
import { CalculatedBonuses, InventoryItem } from '../../shared/interfaces/inventory.interface';
import { Spell } from '../../shared/interfaces/spell.interface';
import { SpellbookDisplayComponent } from '../spellbook-display/spellbook-display.component';
import { RollEvent } from '../../shared/interfaces/dice-roll';
import { ConfirmPopup } from 'primeng/confirmpopup';
import {
  RollOptionsPanelComponent,
  RollState, RollStateEnum
} from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { RollExtraToggle } from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { ConfirmationService, MessageService } from 'primeng/api';
import { SkillsDisplayComponent } from '../skills-display/skills-display.component';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { ToastModule } from 'primeng/toast';
import { StatBonusPipe } from '../../shared/stat-bonus.pipe';
import { AdventureSummaryComponent } from '../campaign-sammary/adventure-summary.component';
import { TabsModule } from 'primeng/tabs';
import { AdventureSynopsisService } from '../../services/adventure-synopsis.service';
import { PendingStatsService } from '../../services/pending-stats.service';
import { PlayerPreferencesService } from '../../services/player-preferences.service';
import { PlayerNotesService } from '../../services/player-notes.service';
import { DialogService } from 'primeng/dynamicdialog';
import { PreferencesEditorComponent } from './preferences-editor/preferences-editor.component';
import { RollRequestBusService, RollMode } from '../../services/roll-request-bus.service';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DefenseKind } from '../../shared/interfaces/player-card.interface';
import { ChargesService } from '../../services/charges.service';
import { DefensesBadgeComponent } from '../../ui-kit/components/defenses-badge/defenses-badge.component';

interface AbilityMap { [k: string]: FormControl<number | null> }
interface Item { name: string; qty: number }
interface CharacterBase {
  name: FormControl<string | null>;
  race: FormControl<string | null>;
  class: FormControl<string | null>;
  level: FormControl<number | null>;
  exp: FormControl<number | null>;
  abilities: FormGroup<AbilityMap>;
  inventory: FormControl<Item[] | null>;
  notes: FormControl<string | null>;
  savingThrows?: FormGroup<any>;
}

@Component({
  selector: 'app-player-card',
  standalone: true,
  templateUrl: './player-card.component.html',
  styleUrls: ['./player-card.component.scss'],
  imports: [
    CommonModule,
    FormsModule,
    CardModule,
    PanelModule,
    DividerModule,
    AccordionModule,
    ButtonModule,
    InputTextModule,
    InputNumberModule,
    CheckboxModule,
    ReactiveFormsModule,
    ValueChangeRippleDirective,
    DiceRollerComponent,
    InventoryDisplayComponent,
    SpellbookDisplayComponent,
    ConfirmPopup,
    RollOptionsPanelComponent,
    SkillsDisplayComponent,
    ToastModule,
    StatBonusPipe,
    AdventureSummaryComponent,
    TabsModule,
    DefensesBadgeComponent
  ],
  providers: [
    ConfirmationService,
    MessageService,
    DialogService
  ]
})
export class PlayerCardComponent implements OnInit, AfterViewInit {
  @Output() emitRollResults: EventEmitter<{ [key: string]: string }> = new EventEmitter();
  @Output() openBugReport: EventEmitter<void> = new EventEmitter<void>();
  bugThanks = input<number | null>(null);
  showBugThanks = false;
  private confirmationService: ConfirmationService = inject(ConfirmationService);
  private messageService: MessageService = inject(MessageService);
  playerCard = input(null);
  hidePendingChips = input(false);
  hideBasicInfo = input(false);
  readonly proficiencyBonus = computed(() => {
    const server = this.playerCardStateService.serverMechanics$();
    if (server && typeof server.proficiencyBonus === 'number') return server.proficiencyBonus;
    const level = this.playerCardForm.get('level').value ?? 1;
    return Math.ceil(level / 4) + 1;
  });
  public playerCardStateService = inject(PlayerCardStateService);
  public stateCard = this.playerCardStateService.playerCard$;
  selectedItem: WritableSignal<string> = signal(null);
  readonly skillsDisabled = computed(() => {
    const skills = this.playerCard()?.skills;
    if (!skills) {
      console.warn('[PlayerCard] No skills found on playerCard; disabling Skills tab.', { playerCard: this.playerCard() });
      return true;
    }
    const keys = Object.keys(skills as any);
    if (!keys.length) {
      console.warn('[PlayerCard] Skills object is empty; disabling Skills tab.');
      return true;
    }
    // Enable skills even if all proficiencies are false
    return false;
  });
  readonly equipmentBonuses: Signal<CalculatedBonuses> = computed(() => {
    if(!this.playerCard()) return;

    const allItems = this.playerCard()?.loot ?? [];
    const spellsRaw: any = this.playerCardStateService.playerCard$()?.spells;
    const allSpells = Array.isArray(spellsRaw) ? (spellsRaw as Spell[]) : (Array.isArray(this.playerCard()?.spells) ? (this.playerCard()?.spells as any) : []);
    const bonuses: CalculatedBonuses = {
      armorClass: 0,
      statsBonuses: {}
    };

    bonuses.statsBonuses = this.calculateStatsBonuses(allItems, this.playerCard()?.abilities);
    bonuses.armorClass = this.calculateArmorClass(allItems, bonuses?.statsBonuses, Array.isArray(allSpells) ? allSpells : []);

    if(!bonuses?.statsBonuses || !bonuses?.armorClass) return;
    return bonuses;
  });

  // Child components to trigger item/spell actions programmatically
  // Note: there may be multiple instances across tabs; template has one of each in the accordion
  // Using static: false to resolve after view init implicitly by Angular
  // These components will emit results back via (emitRollResults) and (spellCasted)
  // which we already handle and forward to chat.
  @ViewChild('inventoryForTokens', { static: false }) private inventoryDisplay?: InventoryDisplayComponent;
  @ViewChild('spellbookForTokens', { static: false }) private spellbookDisplay?: SpellbookDisplayComponent;
  // Expose a spells array for UI that always reflects centralized state (fallback to input when absent)
  readonly spellsForDisplay = computed<Spell[]>(() => {
    const stateSpells: any = this.playerCardStateService.playerCard$()?.spells;
    if (Array.isArray(stateSpells)) return stateSpells as Spell[];
    const inputSpells: any = this.playerCard()?.spells;
    return Array.isArray(inputSpells) ? (inputSpells as Spell[]) : [];
  });
  // Aggregated defenses for display
  readonly defenses = computed(() => this.playerCardStateService.defenses$());
  readonly defensesEntries = computed(() => {
    const d = this.playerCardStateService.defenses$() || {} as any;
    return Object.keys(d).map(k => ({ key: k, value: d[k] }));
  });

  
  readonly defensesNonNeutral = computed(() => this.defensesEntries().filter((e: any) => e?.value && e.value !== 'neutral'));
  readonly hasDefenses = computed(() => (this.defensesNonNeutral()?.length || 0) > 0);
  damageTypes: string[] = ['slashing','piercing','bludgeoning','fire','cold','lightning','thunder','acid','poison','necrotic','radiant','psychic','force'];
  newDefenseType: string;
  newDefenseKind: DefenseKind = 'neutral';
  campaignSummary = input(null);
  private readonly diceRollerService: DiceRollerService = inject(DiceRollerService)
  playerCardForm: FormGroup = new FormGroup<CharacterBase>({
    hp: new FormGroup({
      current: new FormControl(null),
      maximum: new FormControl(null),
    }),
    // tempHP is a top-level number field (0 default)
    // Using standalone control outside hp group per schema
    // @ts-ignore - augmenting runtime form with extra control
    tempHP: new FormControl(0),
    name: new FormControl('Mysterious traveler'),
    race: new FormControl('-'),
    class: new FormControl('-'),
    level: new FormControl(1),
    exp: new FormControl(0),
    // @ts-ignore
    abilities: new FormGroup(
      {
        str: new FormControl(null),
        dex: new FormControl(null),
        con: new FormControl(null),
        int: new FormControl(null),
        wis: new FormControl(null),
        cha: new FormControl(null)
      }
    ),
    skills: new FormGroup({
      // STR skills
      athletics: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      // DEX skills
      acrobatics: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      sleight_of_hand: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      stealth: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      // INT skills
      arcana: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      history: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      investigation: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      nature: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      religion: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      // WIS skills
      animal_handling: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      insight: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      medicine: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      perception: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      survival: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      // CHA skills
      deception: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      intimidation: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      performance: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      persuasion: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) })
    }),
    savingThrows: new FormGroup({
      str: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      dex: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      con: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      int: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      wis: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) }),
      cha: new FormGroup({ proficient: new FormControl(false), doubleprof: new FormControl(false) })
    }),
    inventory: new FormControl([]),
  });
  private sessionStorageService = inject(SessionStorageService);
  readonly editMode = signal(false);
  readonly abilitiesMap = {
    str: 'Strength',
    dex: 'Dexterity',
    con: 'Constitution',
    int: 'Intelligence',
    wis: 'Wisdom',
    cha: 'Charisma'
  }
  private readonly skillAbilityMap: { [key: string]: string } = {
    acrobatics: 'dex', animal_handling: 'wis', arcana: 'int', athletics: 'str',
    deception: 'cha', history: 'int', insight: 'wis', intimidation: 'cha',
    investigation: 'int', medicine: 'wis', nature: 'int', perception: 'wis',
    performance: 'cha', persuasion: 'cha', religion: 'int', sleight_of_hand: 'dex',
    stealth: 'dex', survival: 'wis'
  };
  readonly savingThrowKeys: Array<'str'|'dex'|'con'|'int'|'wis'|'cha'> = ['str','dex','con','int','wis','cha'];
  
  // Skills grouped by ability for edit form
  readonly skillsByAbility: { [ability: string]: { key: string; label: string }[] } = {
    str: [{ key: 'athletics', label: 'Athletics' }],
    dex: [
      { key: 'acrobatics', label: 'Acrobatics' },
      { key: 'sleight_of_hand', label: 'Sleight of Hand' },
      { key: 'stealth', label: 'Stealth' }
    ],
    int: [
      { key: 'arcana', label: 'Arcana' },
      { key: 'history', label: 'History' },
      { key: 'investigation', label: 'Investigation' },
      { key: 'nature', label: 'Nature' },
      { key: 'religion', label: 'Religion' }
    ],
    wis: [
      { key: 'animal_handling', label: 'Animal Handling' },
      { key: 'insight', label: 'Insight' },
      { key: 'medicine', label: 'Medicine' },
      { key: 'perception', label: 'Perception' },
      { key: 'survival', label: 'Survival' }
    ],
    cha: [
      { key: 'deception', label: 'Deception' },
      { key: 'intimidation', label: 'Intimidation' },
      { key: 'performance', label: 'Performance' },
      { key: 'persuasion', label: 'Persuasion' }
    ]
  };
  readonly skillAbilityOrder: Array<'str'|'dex'|'int'|'wis'|'cha'> = ['str', 'dex', 'int', 'wis', 'cha'];
  abilities: Signal<{[ key: string ]: number | null}> = toSignal(
    this.playerCardForm.get('abilities').valueChanges,
    { initialValue: [] }
  );
  inventory = toSignal(
    this.playerCardForm.get('inventory').valueChanges,
  );
  name = toSignal(
    this.playerCardForm.get('name').valueChanges,
  );
  toggleEdit = () => this.editMode.set(!this.editMode());
  loading: WritableSignal<boolean> = signal(true);

  addManualDefense(): void {
    const type = (this.newDefenseType || '').toLowerCase();
    const kind = (this.newDefenseKind || 'neutral');
    if (!type) return;
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const manual = { ...(((current as any).defensesManual) || {}) } as any;
    manual[type] = kind as any;
    this.playerCardStateService.updatePlayerCard({ ...(current as any), defensesManual: manual } as any);
    this.newDefenseType = undefined as any;
    this.newDefenseKind = 'neutral';
  }

  removeManualDefense(type: string): void {
    const t = (type || '').toLowerCase();
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const manual = { ...(((current as any).defensesManual) || {}) } as any;
    delete manual[t];
    this.playerCardStateService.updatePlayerCard({ ...(current as any), defensesManual: manual } as any);
  }

  onManualDefenseChange(type: string, next: DefenseKind): void {
    const t = (type || '').toLowerCase();
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const manual = { ...(((current as any).defensesManual) || {}) } as any;
    manual[t] = next as any;
    this.playerCardStateService.updatePlayerCard({ ...(current as any), defensesManual: manual } as any);
  }
  armorClass = computed(() => {
    return this.equipmentBonuses()?.armorClass > 0 ? this.equipmentBonuses()?.armorClass : 0;
  });
  initiativeModifier = () => {
    const dexMod = (this.equipmentBonuses()?.statsBonuses || {})['dex'] ?? 0;
    const { totalBonus } = this.computeGlobalCheckBonus('initiative' as any);
    return dexMod + totalBonus;
  }
  private selectedMode: WritableSignal<string> = signal(RollStateEnum.NORMAL);
  private pendingStats = inject(PendingStatsService);
  private readonly preferencesService = inject(PlayerPreferencesService);
  private readonly synopsisService = inject(AdventureSynopsisService);
  private readonly notesService = inject(PlayerNotesService);
  private readonly dialogService = inject(DialogService);
  private rollBus = inject(RollRequestBusService);
  private destroyRef = inject(DestroyRef);
  private chargesService = inject(ChargesService);

  // Preferences bindings
  readonly playerPreferences = this.preferencesService.preferences$();
  // Synopsis bindings
  readonly adventureSynopsis = this.synopsisService.synopsis$();

  private readonly COMBINED_MAX = 30000;
  preferencesLength = () => (this.playerPreferences()?.length || 0);
  synopsisLength = () => (this.adventureSynopsis()?.length || 0);
  combinedLength = () => this.preferencesLength() + this.synopsisLength();
  private clampForPreferences(input: string): string {
    const other = this.synopsisLength();
    const allowed = Math.max(0, this.COMBINED_MAX - other);
    return (input || '').slice(0, allowed);
  }
  private clampForSynopsis(input: string): string {
    const other = this.preferencesLength();
    const allowed = Math.max(0, this.COMBINED_MAX - other);
    return (input || '').slice(0, allowed);
  }
  onPreferencesChange = (value: string) => {
    const next = this.clampForPreferences(value || '');
    this.preferencesService.setPreferences(next);
  }
  onSynopsisChange = (value: string) => {
    const next = this.clampForSynopsis(value || '');
    this.synopsisService.setSynopsis(next);
  }

  // UI state: preferences/synopsis tabs and spoiler reveal
  preferencesTabsSelected = signal<string>('preferences');
  onPrefTabChange = (value: string | number) => {
    this.preferencesTabsSelected.set(String(value));
  }
  synopsisRevealed = signal<boolean>(false);
  revealSynopsis = () => this.synopsisRevealed.set(true);

  openPreferencesModal(): void {
    const ref = this.dialogService.open(PreferencesEditorComponent, {
      header: 'Edit Player Preferences',
      width: '70vw',
      maximizable: true,
      data: {
        preferences: this.preferencesService.getPreferences(),
        synopsis: this.synopsisService.getSynopsis(),
        defaultTemplate: this.preferencesService.getDefaultTemplate()
      }
    });

    ref.onClose.subscribe((result: { wasSaved: boolean; preferences?: string; synopsis?: string } | undefined) => {
      if (result && result.wasSaved) {
        if (result.preferences !== undefined) {
          this.preferencesService.setPreferences(result.preferences);
        }
        if (result.synopsis !== undefined) {
          this.synopsisService.setSynopsis(result.synopsis);
        }
      }
    });
  }

  // Notes bindings
  readonly playerNotes = this.notesService.notes$();
  notesLength = () => (this.playerNotes()?.length || 0);
  onNotesChange = (value: string) => {
    const next = (value || '').slice(0, 10000);
    this.notesService.setNotes(next);
  }
  clearNotes = () => this.notesService.clear();

  // Expose pending to template
  pending = this.pendingStats.pending$;

  acceptPending(key: 'hp' | 'exp' | 'currency'): void { this.pendingStats.accept(key); }
  rejectPending(key: 'hp' | 'exp' | 'currency'): void { this.pendingStats.reject(key); }

  // ---- Charges Overview (derived) ----
  readonly chargesOverview = computed<Array<{ id: string; effectId: string; used: number; max: number }>>(() => {
    const card = this.playerCardStateService.playerCard$();
    if (!card) return [];
    const level = Number(card.level || 1);
    const abilityMods = (this.equipmentBonuses()?.statsBonuses) || {};
    const pb = this.playerCardStateService.getProficiencyBonus(level);

    const entries: Array<{ id: string; effectId: string; used: number; max: number }> = [];

    // Spells
    const spells = Array.isArray(card.spells) ? card.spells : [];
    for (const sp of spells as any[]) {
      const id = String((sp?.id_suggestion || '')).trim();
      if (!id) continue;
      const effs = Array.isArray(sp?.effects) ? sp.effects : [];
      for (const e of effs) {
        if (!e || String(e?.type) !== 'CHARGES') continue;
        const max = this.chargesService.computeMax((e?.properties || {}), { level, abilityModifiers: abilityMods, proficiencyBonus: pb });
        if (max === 'unlimited') continue;
        const m = Number(max || 0);
        if (!Number.isFinite(m) || m <= 0) continue; // exclude max=0
        const used = Number(e?.properties?.chargesUsed ?? 0);
        entries.push({ id, effectId: String(e?.id || '').trim(), used: Number.isFinite(used) ? Math.max(0, Math.floor(used)) : 0, max: m });
      }
    }

    // Items
    const items = Array.isArray(card.loot) ? card.loot : [];
    for (const it of items as any[]) {
      const id = String(((it?.item_id_suggestion || it?.id_suggestion) || '')).trim();
      if (!id) continue;
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) {
        if (!e || String(e?.type) !== 'CHARGES') continue;
        const max = this.chargesService.computeMax((e?.properties || {}), { level, abilityModifiers: abilityMods, proficiencyBonus: pb });
        if (max === 'unlimited') continue;
        const m = Number(max || 0);
        if (!Number.isFinite(m) || m <= 0) continue; // exclude max=0
        const used = Number(e?.properties?.chargesUsed ?? 0);
        entries.push({ id, effectId: String(e?.id || '').trim(), used: Number.isFinite(used) ? Math.max(0, Math.floor(used)) : 0, max: m });
      }
    }

    // Sort by id asc
    entries.sort((a, b) => a.id.localeCompare(b.id));
    return entries;
  });

  setTopLevelChargesUsed(id: string, effectId: string, nextUsed: number): void {
    const card = this.playerCardStateService.playerCard$();
    if (!card) return;
    const level = Number(card.level || 1);
    const abilityMods = (this.equipmentBonuses()?.statsBonuses) || {};
    const pb = this.playerCardStateService.getProficiencyBonus(level);

    const fold = (s: any) => (typeof s === 'string' ? s.trim().toLowerCase() : '');
    const targetId = fold(id);
    const effKey = String(effectId || '').trim();
    if (!targetId || !effKey) return;

    // Try spell first
    const spells = Array.isArray(card.spells) ? ([...card.spells] as any[]) : [];
    const sIdx = spells.findIndex((s: any) => fold((s?.id_suggestion || '').toString()) === targetId);
    if (sIdx >= 0) {
      const sp = spells[sIdx];
      const nextEffs = (Array.isArray(sp?.effects) ? sp.effects : []).map((e: any) => {
        if (e?.id !== effKey) return e;
        const max = this.chargesService.computeMax((e?.properties || {}), { level, abilityModifiers: abilityMods, proficiencyBonus: pb });
        if (max === 'unlimited') return e;
        const m = Number(max || 0);
        if (!Number.isFinite(m) || m <= 0) return e;
        const clamped = Math.max(0, Math.min(Number(nextUsed || 0), m));
        return { ...e, properties: { ...(e.properties || {}), chargesUsed: clamped } };
      });
      spells[sIdx] = { ...sp, effects: nextEffs };
      this.playerCardStateService.updatePlayerCard({ ...card, spells } as any);
      return;
    }

    // Try item by item_id_suggestion or id_suggestion
    const loot = Array.isArray(card.loot) ? ([...card.loot] as any[]) : [];
    const lIdx = loot.findIndex((it: any) => {
      const idA = fold((it?.item_id_suggestion || '').toString());
      const idB = fold((it?.id_suggestion || '').toString());
      return idA === targetId || idB === targetId;
    });
    if (lIdx >= 0) {
      const it = loot[lIdx];
      const props = (it?.properties || {});
      const effs = Array.isArray(props?.effects) ? props.effects : [];
      const nextEffs = effs.map((e: any) => {
        if (e?.id !== effKey) return e;
        const max = this.chargesService.computeMax((e?.properties || {}), { level, abilityModifiers: abilityMods, proficiencyBonus: pb });
        if (max === 'unlimited') return e;
        const m = Number(max || 0);
        if (!Number.isFinite(m) || m <= 0) return e;
        const clamped = Math.max(0, Math.min(Number(nextUsed || 0), m));
        return { ...e, properties: { ...(e.properties || {}), chargesUsed: clamped } };
      });
      loot[lIdx] = { ...it, properties: { ...props, effects: nextEffs } };
      this.playerCardStateService.updatePlayerCard({ ...card, loot } as any);
      return;
    }
    // Unknown entry: ignore
  }

  adjustTopLevelCharges(entry: { id: string; effectId: string; used: number; max: number }, delta: number): void {
    if (!entry) return;
    const next = Math.max(0, Math.min(entry.used + delta, entry.max));
    this.setTopLevelChargesUsed(entry.id, entry.effectId, next);
  }

  formatCopperDelta(copper: number): string {
    const sign = copper >= 0 ? '+' : '-';
    const abs = Math.abs(copper);
    const pp = Math.floor(abs / 1000);
    const gp = Math.floor((abs % 1000) / 100);
    const sp = Math.floor((abs % 100) / 10);
    const cp = abs % 10;
    const parts: string[] = [];
    if (pp) parts.push(`${pp}pp`);
    if (gp) parts.push(`${gp}gp`);
    if (sp) parts.push(`${sp}sp`);
    if (cp || parts.length === 0) parts.push(`${cp}cp`);
    return `${sign}${parts.join(' ')}`;
  }

  getCurrencyDeltaText(): string {
    const p = this.pending();
    const entry = (p as any)?.currency as { old: number; next: number } | undefined;
    if (!entry) return '';
    const delta = entry.next - entry.old;
    return this.formatCopperDelta(delta);
  }

  getCurrencyChipText(): string {
    const p = this.pending();
    const entry = (p as any)?.currency as { old: number; next: number; logLine?: string } | undefined;
    if (!entry) return '';
    const delta = entry.next - entry.old;
    const base = this.formatCopperDelta(delta);
    const log = String((entry as any)?.logLine || '').trim();
    return log ? `${base} (${log}) OK?` : `${base} OK?`;
  }

  getExpDeltaText(): string {
    const p = this.pending();
    const entry = (p as any)?.exp as { old: number; next: number } | undefined;
    if (!entry) return '';
    const delta = entry.next - entry.old;
    const sign = delta > 0 ? '+' : '';
    return `${sign}${delta} XP`;
  }

  getExpChipText(): string {
    const p = this.pending();
    const entry = (p as any)?.exp as { old: number; next: number; logLine?: string } | undefined;
    if (!entry) return '';
    const delta = entry.next - entry.old;
    const sign = delta > 0 ? '+' : '';
    const base = `${sign}${delta} XP`;
    const log = String((entry as any)?.logLine || '').trim();
    return log ? `${base} (${log}) OK?` : `${base} OK?`;
  }

  getHpChipText(): string {
    const p = this.pending();
    const entry = (p as any)?.hp as { old: { current: number; maximum: number; tempHP?: number }; next: { current: number; maximum: number; tempHP?: number } } | undefined;
    if (!entry) return '';
    const currentChanged = entry.next.current !== entry.old.current;
    const maxChanged = entry.next.maximum !== entry.old.maximum;
    const tempChanged = (Number(entry.next.tempHP ?? 0) !== Number(entry.old.tempHP ?? 0));
    const log = String(((p as any)?.hp as any)?.logLine || '').trim();
    let base = '';
    if (tempChanged && !currentChanged && !maxChanged) {
      const oldT = Number(entry.old.tempHP ?? 0);
      const nextT = Number(entry.next.tempHP ?? 0);
      const delta = nextT - oldT;
      const sign = delta > 0 ? '+' : '';
      base = `Temp HP ${sign}${delta}`;
    } else if (currentChanged && maxChanged) {
      base = `${entry.old.current}/${entry.old.maximum} → ${entry.next.current}/${entry.next.maximum}`;
    } else if (currentChanged) {
      const delta = entry.next.current - entry.old.current;
      const sign = delta > 0 ? '+' : '';
      base = `${sign}${delta} HP`;
    } else if (maxChanged) {
      const delta = entry.next.maximum - entry.old.maximum;
      const sign = delta > 0 ? '+' : '';
      base = `Max ${sign}${delta}`;
    }
    if (!base) return '';
    return log ? `${base} (${log}) OK?` : `${base} OK?`;
  }

  constructor() {
    effect(() => {
      const pc = this.playerCard();

      if (!pc) { return; }
      const lootLen = Array.isArray(pc?.loot) ? pc.loot.length : 0;
      this.updateHeroForm(pc);
    });

    // Show a brief thank-you message when bugThanks input changes
    effect(() => {
      const tick = this.bugThanks();
      if (tick) {
        this.showBugThanks = true;
        setTimeout(() => { this.showBugThanks = false; }, 3000);
      }
    });
  }

  private resetChargesForRest(card: PlayerCard, kind: 'short_rest' | 'long_rest'): PlayerCard {
    const shouldReset = (cond: string | undefined | null) => {
      if (kind === 'short_rest') return cond === 'short_rest';
      return cond === 'short_rest' || cond === 'long_rest';
    };

    const resetEffects = (effects: any[]): any[] => {
      if (!Array.isArray(effects)) return effects;
      return effects.map(e => {
        if (e?.type !== 'CHARGES') return e;
        const cond = (e?.properties?.resetCondition as string) || null;
        if (!shouldReset(cond)) return e;
        const nextProps = { ...(e.properties || {}), chargesUsed: 0 };
        return { ...e, properties: nextProps };
      });
    };

    const resetItem = (it: any) => {
      const props = it?.properties || {};
      const nextEffects = resetEffects(props?.effects || it?.effects || []);
      // prefer properties.effects when present in our app
      const nextProps = { ...props, effects: nextEffects };
      return { ...it, properties: nextProps };
    };

    const resetSpell = (s: any) => {
      const nextEffects = resetEffects(Array.isArray(s?.effects) ? s.effects : (s?.properties?.effects || []));
      return { ...s, effects: nextEffects };
    };

    const nextLoot = (Array.isArray(card.loot) ? card.loot : []).map(resetItem);
    const nextSpells = (Array.isArray(card.spells) ? card.spells : []).map(resetSpell);

    return {
      ...card,
      hp: { current: card?.hp?.maximum ?? 0, maximum: card?.hp?.maximum ?? 0 },
      loot: nextLoot as any,
      spells: nextSpells as any
    };
  }

  handleShortRest(): void {
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const updated = this.resetChargesForRest(current, 'short_rest');
    this.playerCardStateService.updatePlayerCard(updated);
    this.messageService.add({ severity: 'success', summary: 'Short Rest', detail: 'HP restored and short-rest resources reset.' });
  }

  handleLongRest(): void {
    const current = this.playerCardStateService.playerCard$();
    if (!current) return;
    const updated = this.resetChargesForRest(current, 'long_rest');
    this.playerCardStateService.updatePlayerCard(updated);
    this.messageService.add({ severity: 'success', summary: 'Long Rest', detail: 'HP restored and long-rest resources reset.' });
  }

  ngOnInit(): void {
    this.setInitPlayerCard();
    this.rollBus.onSkillRequested
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ key, mode }) => {
        try {
          this.rollSkillCheckFromBus(key, mode);
        } catch (e) {
          console.warn('[PlayerCard] rollSkillCheckFromBus failed', e);
        }
      });
    this.rollBus.onAbilityRequested
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ key, mode }) => {
        try {
          this.rollAbilityCheck(key, mode);
        } catch {}
      });
    this.rollBus.onSavingThrowRequested
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ key, mode }) => {
        try { this.rollSavingThrow(key as any, mode); } catch {}
      });
    this.rollBus.onInitiativeRequested
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ mode }) => {
        try { this.rollInitiative(mode); } catch {}
      });

    this.rollBus.onDiceRequested
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ notation, mode }: { notation: string; mode: RollMode }) => {
        try { 
          this.rollRawDice(notation, mode); 
        } catch (e) {
          // Error handled silently
        }
      });

    // Handle item/spell requests from chat tokens
    (this.rollBus as any).onItemRequested
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ id, mode }: { id: string; mode: RollMode }) => {
        try { this.handleItemTokenRequest(id, mode); } catch (e) { console.warn('[PlayerCard] item token request failed', e); }
      });
    (this.rollBus as any).onSpellRequested
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ id, mode }: { id: string; mode: RollMode }) => {
        try { this.handleSpellTokenRequest(id, mode); } catch (e) { console.warn('[PlayerCard] spell token request failed', e); }
      });
  }

  ngAfterViewInit(): void {
  }

  private normalizeKeyForLookup(s: string): string { return String(s || '').toLowerCase().replace(/[\s-]+/g, ''); }

  private handleItemTokenRequest(id: string, mode: RollMode): void {
    const card = this.playerCardStateService.playerCard$();
    if (!card) { return; }
    const target = this.normalizeKeyForLookup(id);
    const items = Array.isArray(card.loot) ? card.loot : [];
    // Match by id_suggestion OR name (consistent with dnd-chat resolveEntityByKey)
    const item = items.find(it => {
      const idMatch = this.normalizeKeyForLookup((it as any)?.item_id_suggestion || (it as any)?.id_suggestion) === target;
      const nameMatch = this.normalizeKeyForLookup((it as any)?.name || '') === target;
      return idMatch || nameMatch;
    });
    if (!item) return;
    const inv = this.inventoryDisplay;
    if (!inv) return;
    // Route by item type/action availability
    if ((item.type === 'WEAPON') && Array.isArray(item.properties?.effects) && item.properties.effects.length) {
      inv.rollAttackAndDamage(item as any, mode as any);
      return;
    }
    if ((item.type === 'CONSUMABLE') && Array.isArray(item.properties?.effect_details) && item.properties.effect_details.length) {
      inv.useConsumable(item as any);
      return;
    }
    // Generic tools use
    if (Array.isArray(item.properties?.effects) && (item.properties.effects as any[]).some((e: any) => e?.type === 'TOOLS')) {
      inv.useItemGeneric(item as any, mode as any);
      return;
    }
    // Fallback: emit description as chat text
    const description = String(item?.description || item?.name || '').trim();
    if (description) this.setFromInventoryDiceRollResult({ type: `ITEM_INFO_${(item as any).item_id_suggestion || (item as any).id_suggestion}`, description });
  }

  private handleSpellTokenRequest(id: string, mode: RollMode): void {
    const card = this.playerCardStateService.playerCard$();
    if (!card) return;
    const target = this.normalizeKeyForLookup(id);
    const spells = Array.isArray(card.spells) ? card.spells : [];
    // Match by id_suggestion OR name (consistent with dnd-chat resolveEntityByKey)
    const spell = spells.find(sp => {
      const idMatch = this.normalizeKeyForLookup((sp as any)?.id_suggestion) === target;
      const nameMatch = this.normalizeKeyForLookup((sp as any)?.name || '') === target;
      return idMatch || nameMatch;
    });
    if (!spell) return;

    // For passive spells, output description directly
    if ((spell as any).isPassive || !(spell as any).castType) {
      const description = String((spell as any)?.description || (spell as any)?.name || '').trim();
      if (description) this.handleSpellCast({ type: `SPELL_INFO_${(spell as any).id_suggestion}`, description } as any);
      return;
    }

    const sb = this.spellbookDisplay as any;
    if (!sb) return;
    // For active spells, try to cast using a helper that mirrors default slot logic
    if (typeof sb.castByToken === 'function') {
      sb.castByToken(spell, mode as any);
      return;
    }
    // Fallback: append description
    const description = String((spell as any)?.description || (spell as any)?.name || '').trim();
    if (description) this.handleSpellCast({ type: `SPELL_INFO_${(spell as any).id_suggestion}`, description } as any);
  }

  private rollSkillCheckFromBus(skillKey: string, rollMode: string = RollStateEnum.NORMAL): void {
    if (!skillKey) return;
    const abilityKey = this.skillAbilityMap[skillKey];
    const abilityData = this.equipmentBonuses()?.statsBonuses || {};
    const abilityMod = abilityData?.[abilityKey] ?? 0;

    const card = this.playerCardStateService.playerCard$();
    const raw = (card?.skills as any)?.[skillKey];
    const proficient = typeof raw === 'boolean' ? raw : !!raw?.proficient;
    const doubleprof = typeof raw === 'boolean' ? false : !!raw?.doubleprof;
    const profBonus = this.proficiencyBonus();
    const skillMod = abilityMod + (proficient ? (doubleprof ? (profBonus * 2) : profBonus) : 0);

    // Halfling Lucky stacks from passive spells
    const passiveSpells = Array.isArray(card?.spells) ? card!.spells.filter(s => s?.isPassive) : [];
    const halflingLuckyStacks = passiveSpells.reduce((sum, s) => sum + ((Array.isArray(s.effects) ? s.effects.filter(e => e?.type === 'HALFLING_LUCKY').length : 0)), 0);

    let d20Roll: number;
    let details: string;
    if (rollMode === RollStateEnum.ADVANTAGE || rollMode === RollStateEnum.DISADVANTAGE) {
      const r1 = Math.floor(Math.random() * 20) + 1;
      const r2 = Math.floor(Math.random() * 20) + 1;
      const a1 = this.applyHalflingLuckyToDieForChecks(r1, halflingLuckyStacks);
      const a2 = this.applyHalflingLuckyToDieForChecks(r2, halflingLuckyStacks);
      d20Roll = rollMode === RollStateEnum.ADVANTAGE ? Math.max(a1.value, a2.value) : Math.min(a1.value, a2.value);
      const trig = (a1.triggers || 0) + (a2.triggers || 0);
      const ann = trig > 0 ? ` (Halfling Lucky x${trig})` : '';
      details = `Rolls: [${this.formatLuckyDieDisplayForChecks(r1, a1)}, ${this.formatLuckyDieDisplayForChecks(r2, a2)}] -> Used ${d20Roll}${ann}`;
    } else {
      const initial = Math.floor(Math.random() * 20) + 1;
      const adjusted = this.applyHalflingLuckyToDieForChecks(initial, halflingLuckyStacks);
      d20Roll = adjusted.value;
      const ann = adjusted.triggers > 0 ? ` (Halfling Lucky x${adjusted.triggers})` : '';
      details = `Roll: ${this.formatLuckyDieDisplayForChecks(initial, adjusted)}${ann}`;
    }

    const { totalBonus, parts } = this.computeGlobalCheckBonus('skill', { skillKey });
    const final = d20Roll + skillMod + totalBonus;
    const skillName = skillKey.replace(/_/g, ' ').replace(/\b\w/g, l => l.toUpperCase());
    const modStr = skillMod === 0 ? '' : (skillMod > 0 ? ` + ${skillMod}` : ` - ${Math.abs(skillMod)}`);
    const partsStr = parts.length ? ' ' + parts.join(' ') : '';
    const description = `${skillName} Check: ${final} (${details}${modStr}${partsStr})`;

    this.emitRollResults.emit({
      type: `SKILL_CHECK_${skillKey.toUpperCase()}`,
      description
    });
    this.confirmationService.close();
  }

  callModeDialog(item: string, $event: MouseEvent): void {
    $event.preventDefault();
    this.selectedItem.set(item);
    this.confirmationService.confirm({
      target: $event.target as EventTarget,
      acceptVisible: false,
      rejectVisible: false,
      closable: true
    });
  }

  private isItemEquipped(item: InventoryItem): boolean {
    return (item as any)?.equipped !== false; // default to true when missing
  }

  private calculateStatsBonuses(
    allItems: InventoryItem[],
    baseAbilities: { [key: string]: number | null }
  ): { [key: string]: number } {

    if (!baseAbilities) return {};
    const finalModifiers: { [key: string]: number } = {};
    const itemBonuses: { [key: string]: number } = {};

    const equippedItems = (allItems || []).filter(i => this.isItemEquipped(i));

    equippedItems.forEach(item => {
      const props = item?.properties;

      // Legacy: effect_details
      if (props?.effect_details && Array.isArray(props.effect_details)) {
        props.effect_details.forEach(effect => {
          if (effect.type === 'BUFF_STAT' && effect.stat_buffed && typeof effect.buff_value === 'number') {
            const statKey = String(effect.stat_buffed).toLowerCase();
            const bonusValue = effect.buff_value;
            itemBonuses[statKey] = (itemBonuses[statKey] || 0) + bonusValue;
          }
        });
      }

      // New model: properties.effects with BUFF_STAT
      const newEffects = (props as any)?.effects;
      if (Array.isArray(newEffects)) {
        newEffects.forEach((eff: any) => {
          if (eff?.type === 'BUFF_STAT') {
            const statKey = String(eff?.properties?.stat || '').toLowerCase();
            const bonusValue = Number(eff?.properties?.buffValue ?? 0);
            if (statKey && !Number.isNaN(bonusValue)) {
              itemBonuses[statKey] = (itemBonuses[statKey] || 0) + bonusValue;
            }
          }
        });
      }
    });

    const serverMods = this.playerCardStateService.serverMechanics$()?.abilityModifiers;
    const shapeFloors = this.playerCardStateService.shapeshiftFloors$();
    Object.keys(baseAbilities).forEach(key => {
      const baseValue = baseAbilities[key] ?? 0;
      const itemBonus = itemBonuses[key] ?? 0;
      const totalValue = baseValue + itemBonus;
      const local = this.getAbilityModifier(totalValue);
      const computed = typeof serverMods?.[key] === 'number' ? serverMods[key] : local;
      const floorVal = (shapeFloors?.abilityMods && typeof (shapeFloors as any).abilityMods[key] === 'number')
        ? Number((shapeFloors as any).abilityMods[key])
        : undefined;
      finalModifiers[key] = (typeof floorVal === 'number') ? Math.max(computed, floorVal) : computed;
    });

    return finalModifiers;
  }

  // Compute ability modifiers ignoring SHAPESHIFT floors, used to detect if a floor overrides
  private calculateNormalAbilityMods(
    allItems: InventoryItem[],
    baseAbilities: { [key: string]: number | null }
  ): { [key: string]: number } {
    if (!baseAbilities) return {};
    const itemBonuses: { [key: string]: number } = {};
    const equippedItems = (allItems || []).filter(i => this.isItemEquipped(i));

    equippedItems.forEach(item => {
      const props = item?.properties;
      // Legacy: effect_details
      if (props?.effect_details && Array.isArray(props.effect_details)) {
        props.effect_details.forEach(effect => {
          if (effect.type === 'BUFF_STAT' && effect.stat_buffed && typeof effect.buff_value === 'number') {
            const statKey = String(effect.stat_buffed).toLowerCase();
            const bonusValue = effect.buff_value;
            itemBonuses[statKey] = (itemBonuses[statKey] || 0) + bonusValue;
          }
        });
      }
      // New model: properties.effects with BUFF_STAT
      const newEffects = (props as any)?.effects;
      if (Array.isArray(newEffects)) {
        newEffects.forEach((eff: any) => {
          if (eff?.type === 'BUFF_STAT') {
            const statKey = String(eff?.properties?.stat || '').toLowerCase();
            const bonusValue = Number(eff?.properties?.buffValue ?? 0);
            if (statKey && !Number.isNaN(bonusValue)) {
              itemBonuses[statKey] = (itemBonuses[statKey] || 0) + bonusValue;
            }
          }
        });
      }
    });

    const normal: { [key: string]: number } = {};
    Object.keys(baseAbilities).forEach(key => {
      const baseValue = baseAbilities[key] ?? 0;
      const itemBonus = itemBonuses[key] ?? 0;
      const totalValue = baseValue + itemBonus;
      normal[key] = this.getAbilityModifier(totalValue);
    });
    return normal;
  }

  // Determine if a SHAPESHIFT floor overrides the normal ability modifier for the given key
  isAbilityShapeshifted(abilityKey: 'str'|'dex'|'con'|'int'|'wis'|'cha'): boolean {
    try {
      const allItems = this.playerCard()?.loot ?? [];
      const baseAbilities = this.playerCard()?.abilities || {} as any;
      const normalMods = this.calculateNormalAbilityMods(allItems as any, baseAbilities);
      const floors = this.playerCardStateService.shapeshiftFloors$();
      const floorVal = (floors?.abilityMods as any)?.[abilityKey];
      if (typeof floorVal !== 'number') return false;
      const normal = Number(normalMods?.[abilityKey] ?? 0);
      return floorVal > normal;
    } catch { return false; }
  }

  // Determine if a SHAPESHIFT save floor overrides the normal save for the given key
  isSaveShapeshifted(abilityKey: 'str'|'dex'|'con'|'int'|'wis'|'cha'): boolean {
    try {
      const floors = this.playerCardStateService.shapeshiftFloors$();
      const floor = typeof (floors?.saveMods as any)?.[abilityKey] === 'number' ? Number((floors as any).saveMods[abilityKey]) : undefined;
      if (typeof floor !== 'number') return false;
      // Compute normal save using normal ability mods (no floors)
      const allItems = this.playerCard()?.loot ?? [];
      const baseAbilities = this.playerCard()?.abilities || {} as any;
      const normalMods = this.calculateNormalAbilityMods(allItems as any, baseAbilities);
      const card = this.playerCardStateService.playerCard$();
      const raw = (card?.savingThrows as any)?.[abilityKey];
      const proficient = !!(raw && raw.proficient);
      const doubleprof = !!(raw && raw.doubleprof);
      const profBonus = this.proficiencyBonus();
      const normalSave = Number(normalMods?.[abilityKey] ?? 0) + (proficient ? (doubleprof ? (profBonus * 2) : profBonus) : 0);
      return floor > normalSave;
    } catch { return false; }
  }

  trackByAbilityKey(index: number, item: any): string { return (item?.key ?? item ?? index) as string; }

  getAbilityModifier(value: number): number {
    if (value === null || value === undefined) return 0;
    return Math.floor((value - 10) / 2);
  }

  get savingThrowsGroup(): FormGroup {
    return this.playerCardForm.get('savingThrows') as FormGroup;
  }
  savingThrowGroupFor(k: 'str'|'dex'|'con'|'int'|'wis'|'cha'): FormGroup {
    return this.savingThrowsGroup.get(k) as FormGroup;
  }
  
  get skillsFormGroup(): FormGroup {
    return this.playerCardForm.get('skills') as FormGroup;
  }
  skillGroupFor(skillKey: string): FormGroup {
    return this.skillsFormGroup.get(skillKey) as FormGroup;
  }

  // UI helpers to reflect proficiency states for saving throws
  isSaveProficient(k: 'str'|'dex'|'con'|'int'|'wis'|'cha'): boolean {
    try {
      const raw = (this.playerCardStateService.playerCard$()?.savingThrows as any)?.[k];
      return !!(raw && raw.proficient);
    } catch { return false; }
  }

  isSaveDoubleProficient(k: 'str'|'dex'|'con'|'int'|'wis'|'cha'): boolean {
    try {
      const raw = (this.playerCardStateService.playerCard$()?.savingThrows as any)?.[k];
      return !!(raw && raw.doubleprof);
    } catch { return false; }
  }

  saveChanges(): void {
    this.playerCardForm.updateValueAndValidity();

    const concatPlayerCard = {
      ...this.playerCard(),
      ...this.playerCardForm.getRawValue()
    };

    this.playerCardStateService.updatePlayerCard(concatPlayerCard);
    this.editMode.set(false);
  }

  private setInitPlayerCard(): void {
    const playerStats = JSON.parse(this.sessionStorageService.getItemFromSessionStorage(sessionStorageKeys.HERO));
    this.updateHeroForm(playerStats);
  }

  private updateHeroForm(playerStats: PlayerCard): void {
    // Build skills patch from playerStats.skills (which may be old format or new format)
    const rawSkills = (playerStats as any)?.skills || {};
    const skillsPatch: { [key: string]: { proficient: boolean; doubleprof: boolean } } = {};
    const allSkillKeys = ['athletics', 'acrobatics', 'sleight_of_hand', 'stealth', 'arcana', 'history', 
      'investigation', 'nature', 'religion', 'animal_handling', 'insight', 'medicine', 'perception', 
      'survival', 'deception', 'intimidation', 'performance', 'persuasion'];
    
    for (const sk of allSkillKeys) {
      const raw = rawSkills?.[sk];
      skillsPatch[sk] = {
        proficient: !!(raw?.proficient),
        doubleprof: !!(raw?.doubleprof)
      };
    }

    const patch = {
      hp: playerStats?.hp ?? null,
      tempHP: Number((playerStats as any)?.tempHP ?? 0),
      name: playerStats?.name ?? null,
      race: playerStats?.race ?? null,
      class: playerStats?.class ?? null,
      level: playerStats?.level,
      exp: playerStats?.exp,
      skills: skillsPatch,
      abilities: {
        str: playerStats?.abilities?.str,
        dex: playerStats?.abilities?.dex,
        con: playerStats?.abilities?.con,
        int: playerStats?.abilities?.int,
        wis: playerStats?.abilities?.wis,
        cha: playerStats?.abilities?.cha,
      },
      // Ensure saving throws in the form mirror state so edit view reflects true values
      savingThrows: {
        str: { proficient: !!playerStats?.savingThrows?.str?.proficient, doubleprof: !!playerStats?.savingThrows?.str?.doubleprof },
        dex: { proficient: !!playerStats?.savingThrows?.dex?.proficient, doubleprof: !!playerStats?.savingThrows?.dex?.doubleprof },
        con: { proficient: !!playerStats?.savingThrows?.con?.proficient, doubleprof: !!playerStats?.savingThrows?.con?.doubleprof },
        int: { proficient: !!playerStats?.savingThrows?.int?.proficient, doubleprof: !!playerStats?.savingThrows?.int?.doubleprof },
        wis: { proficient: !!playerStats?.savingThrows?.wis?.proficient, doubleprof: !!playerStats?.savingThrows?.wis?.doubleprof },
        cha: { proficient: !!playerStats?.savingThrows?.cha?.proficient, doubleprof: !!playerStats?.savingThrows?.cha?.doubleprof }
      },
    
    };

    this.playerCardForm.patchValue(patch);
    this.loading.set(false);
  }

  cancel() {
    this.editMode.set(false);
  }

  setDiceRollResult($event: { [key: string]: string } | number): void {
    if (typeof $event === 'number') {
      this.emitRollResults.emit({ type: 'FREE_DICE_ROLL', description: String($event) });
      return;
    }
    this.emitRollResults.emit($event as any);
  }

  setFromInventoryDiceRollResult($event:  { [key: string]: string }): void {
    this.emitRollResults.emit($event);
  }

  private _abilityToggleState: Map<string, boolean> = new Map();
  readonly abilityExtraToggles = computed(() => {
    const card = this.playerCardStateService.playerCard$();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];

    type Toggle = { id: string; label: string; checked: boolean };
    const toggles: Toggle[] = [];
    const seen = new Set<string>();

    const addIfApplicable = (sourceId: string, effect: any) => {
      const raw = effect?.properties?.appliesTo;
      const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
      if (!list.includes('ability')) return;
      const compoundId = `${sourceId}:${effect.id}`;
      if (seen.has(compoundId)) return;
      seen.add(compoundId);
      const saved = this._abilityToggleState.has(compoundId) ? !!this._abilityToggleState.get(compoundId) : true;
      toggles.push({ id: compoundId, label: String(effect?.name || 'Bonus'), checked: saved });
    };

    for (const it of (items || [])) {
      if ((it as any)?.equipped === false) continue;
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') addIfApplicable((it as any).item_id_suggestion || (it as any).id_suggestion, e); }
    }
    for (const sp of (spells || [])) {
      const hasToggle = Array.isArray((sp as any)?.effects) && (sp as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
      if (hasToggle && (sp as any)?.isActive === false) continue;
      if (!hasToggle && !(sp as any)?.isPassive) continue;

      const effs = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') addIfApplicable((sp as any).id_suggestion, e); }
    }

    return toggles.sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));
  });

  onAbilityToggleChanged(evt: { id: string; checked: boolean }): void {
    if (!evt || !evt.id) return;
    console.log('[PlayerCard] Ability toggle changed', evt);
    this._abilityToggleState.set(evt.id, !!evt.checked);
  }

  abilityToggleStateForPanel(): { [id: string]: boolean } {
    const obj: { [id: string]: boolean } = {};
    this._abilityToggleState.forEach((v, k) => { obj[k] = v; });
    return obj;
  }

  onAbilityRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    console.log('[PlayerCard] onAbilityRollPanelEmit', payload);
    this._lastEnabledToggleIdsForAbilities = Array.isArray(payload?.enabledToggleIds) ? payload.enabledToggleIds : null;
    this.rollAbilityCheck(this.selectedItem(), payload?.rollState || RollStateEnum.NORMAL);
  }

  rollAbilityCheck(abilityKey: string, rollMode: string = RollStateEnum.NORMAL): void {
    const abilityData = this.equipmentBonuses()?.statsBonuses;
    const modifier = abilityData[abilityKey];

    // Count passive HALFLING_LUCKY stacks from spells
    const card = this.playerCardStateService.playerCard$();
    const passiveSpells = Array.isArray(card?.spells) ? card!.spells.filter(s => s?.isPassive) : [];
    const halflingLuckyStacks = passiveSpells.reduce((sum, s) => sum + ((Array.isArray(s.effects) ? s.effects.filter(e => e?.type === 'HALFLING_LUCKY').length : 0)), 0);

    let d20Roll: number;
    let rollsString: string;

    if (rollMode === RollStateEnum.ADVANTAGE) {
      const roll1 = Math.floor(Math.random() * 20) + 1;
      const roll2 = Math.floor(Math.random() * 20) + 1;
      const adj1 = this.applyHalflingLuckyToDieForChecks(roll1, halflingLuckyStacks);
      const adj2 = this.applyHalflingLuckyToDieForChecks(roll2, halflingLuckyStacks);
      const used = Math.max(adj1.value, adj2.value);
      const triggers = (adj1.triggers || 0) + (adj2.triggers || 0);
      d20Roll = used;
      const annotation = triggers > 0 ? ` (Halfling Lucky x${triggers})` : '';
      rollsString = `Rolls: [${this.formatLuckyDieDisplayForChecks(roll1, adj1)}, ${this.formatLuckyDieDisplayForChecks(roll2, adj2)}] -> Used ${used}${annotation}`;
    } else if (rollMode === RollStateEnum.DISADVANTAGE) {
      const roll1 = Math.floor(Math.random() * 20) + 1;
      const roll2 = Math.floor(Math.random() * 20) + 1;
      const adj1 = this.applyHalflingLuckyToDieForChecks(roll1, halflingLuckyStacks);
      const adj2 = this.applyHalflingLuckyToDieForChecks(roll2, halflingLuckyStacks);
      const used = Math.min(adj1.value, adj2.value);
      const triggers = (adj1.triggers || 0) + (adj2.triggers || 0);
      d20Roll = used;
      const annotation = triggers > 0 ? ` (Halfling Lucky x${triggers})` : '';
      rollsString = `Rolls: [${this.formatLuckyDieDisplayForChecks(roll1, adj1)}, ${this.formatLuckyDieDisplayForChecks(roll2, adj2)}] -> Used ${used}${annotation}`;
    } else {
      const initial = Math.floor(Math.random() * 20) + 1;
      const adjusted = this.applyHalflingLuckyToDieForChecks(initial, halflingLuckyStacks);
      d20Roll = adjusted.value;
      const annotation = adjusted.triggers > 0 ? ` (Halfling Lucky x${adjusted.triggers})` : '';
      rollsString = `Roll: ${this.formatLuckyDieDisplayForChecks(initial, adjusted)}${annotation}`;
    }

    if (d20Roll === 20) {
      rollsString += ' (natural 20!)';
    }

    // Apply CHECK_BONUS from anywhere for ability checks
    const { totalBonus, parts } = this.computeGlobalCheckBonus('ability');

    const finalResult = d20Roll + modifier + totalBonus;

    const abilityName = this.abilitiesMap[abilityKey] || 'Unknown';
    const modifierString = modifier === 0 ? '' : (modifier > 0 ? ` + ${modifier}` : ` - ${Math.abs(modifier)}`);
    const partsString = parts.length ? ' ' + parts.join(' ') : '';
    const resultString = `Check for ${abilityName}: ${finalResult} (${rollsString}${modifierString}${partsString})`;

    this.emitRollResults.emit({
      type: `ABILITY_CHECK_${abilityKey.toUpperCase()}`,
      description: resultString
    });
    this.confirmationService.close();
  }

  private _lastEnabledToggleIdsForAbilities: string[] | null = null;
  private computeGlobalCheckBonus(kind: 'skill' | 'ability' | 'savingThrow' | 'initiative', ctx?: { skillKey?: string }): { totalBonus: number; parts: string[] } {
    const card = this.playerCardStateService.playerCard$();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];
    const abilityMods = this.equipmentBonuses()?.statsBonuses || {};
    let total = 0;
    const parts: string[] = [];

    const consider = (sourceId: string, effect: any) => {
      const raw = effect?.properties?.appliesTo;
      const appliesList: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
      const applies = appliesList.includes(kind as any);
      if (!applies) return;
      if (kind === 'skill') {
        const skillsRaw = effect?.properties?.skills;
        const skillsList: string[] = Array.isArray(skillsRaw)
          ? skillsRaw.map((s: any) => String(s).toLowerCase())
          : (typeof skillsRaw === 'string' && skillsRaw ? [String(skillsRaw).toLowerCase()] : []);
        if (skillsList.length > 0) {
          const currentKey = String(ctx?.skillKey || '').toLowerCase();
          if (!currentKey || !skillsList.includes(currentKey)) return;
        }
      }
      const compoundId = `${sourceId}:${effect.id}`;
      const enabledIds = (kind === 'savingThrow') ? this._lastEnabledToggleIdsForSavingThrows : (kind === 'initiative' ? this._lastEnabledToggleIdsForInitiative : this._lastEnabledToggleIdsForAbilities);
      const isEnabled = enabledIds === null || enabledIds.includes(compoundId) || enabledIds.includes(effect.id);
      

      if (!isEnabled) {
        return;
      }
      const val = this.computeCheckBonusAmount(effect, abilityMods);
      if (val > 0) {
        total += val;
        parts.push(`+${val} (${String(effect?.name || 'Bonus')})`);
      }
    };

    for (const it of (items || [])) {
      if ((it as any)?.equipped === false) continue;
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') consider((it as any).item_id_suggestion || (it as any).id_suggestion, e); }
    }
    for (const sp of (spells || [])) {
      const hasToggle = Array.isArray((sp as any)?.effects) && (sp as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
      if (hasToggle && (sp as any)?.isActive === false) continue;
      if (!hasToggle && !(sp as any)?.isPassive) continue;

      const effs = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') consider((sp as any).id_suggestion, e); }
    }

    return { totalBonus: total, parts };
  }

  private computeCheckBonusAmount(effect: any, abilityMods: { [k: string]: number }): number {
    let total = 0;
    const dice = typeof effect?.properties?.dice === 'string' ? effect.properties.dice : '';
    const flat = typeof effect?.properties?.flat === 'number' ? effect.properties.flat : undefined;
    const abil = typeof effect?.properties?.abilityMod === 'string' ? String(effect.properties.abilityMod).toLowerCase() : '';
    if (dice) {
      const parts = dice.trim().match(/^(\d+)[dD](\d+)(?:([+-])(\d+))?$/);
      if (!parts) {
        console.warn('[CHECK_BONUS][Ability] Invalid dice', dice, 'on', effect?.id);
      } else {
        const numDice = parseInt(parts[1], 10);
        const diceType = parseInt(parts[2], 10);
        let modifier = 0;
        if (parts[3] && parts[4]) {
          modifier = parseInt(parts[4], 10);
          if (parts[3] === '-') { modifier = -modifier; }
        }
        let sum = 0;
        for (let i = 0; i < numDice; i++) sum += Math.floor(Math.random() * diceType) + 1;
        total += sum + modifier;
      }
    }
    if (typeof flat === 'number' && flat >= 0) {
      total += flat;
    }
    if (abil && typeof abilityMods?.[abil] === 'number') {
      const mod = (abilityMods as any)[abil] || 0;
      // Minimum +1 for ability mod bonuses globally
      total += Math.max(1, mod);
    }
    return total;
  }

  private applyHalflingLuckyToDieForChecks(initial: number, stacks: number): { value: number, triggers: number } {
    if (stacks <= 0) return { value: initial, triggers: 0 };
    let current = initial;
    let triggers = 0;
    let remaining = stacks;
    while (remaining > 0 && current === 1) {
      const reroll = Math.floor(Math.random() * 20) + 1;
      current = reroll;
      triggers += 1;
      remaining -= 1;
    }
    return { value: current, triggers };
  }

  private formatLuckyDieDisplayForChecks(original: number, adjusted: { value: number, triggers: number }): string {
    if (!adjusted || adjusted.triggers <= 0) return String(original);
    if (original === adjusted.value) return String(original);
    return `${original}\u2192${adjusted.value}`;
  }

  // Saving throw helpers
  savingThrowModifier(abilityKey: 'str'|'dex'|'con'|'int'|'wis'|'cha'): number {
    const abilityData = this.equipmentBonuses()?.statsBonuses || {};
    const baseMod = abilityData?.[abilityKey] ?? 0;
    const card = this.playerCardStateService.playerCard$();
    const raw = (card?.savingThrows as any)?.[abilityKey];
    const proficient = !!(raw && raw.proficient);
    const doubleprof = !!(raw && raw.doubleprof);
    const profBonus = this.proficiencyBonus();
    const normal = baseMod + (proficient ? (doubleprof ? (profBonus * 2) : profBonus) : 0);
    // Apply SHAPESHIFT save floor (final total; if used, PB not added again)
    try {
      const floors = this.playerCardStateService.shapeshiftFloors$();
      const floor = typeof (floors?.saveMods as any)?.[abilityKey] === 'number' ? Number((floors as any).saveMods[abilityKey]) : undefined;
      if (typeof floor === 'number') {
        return Math.max(normal, floor);
      }
    } catch {}
    return normal;
  }

  private _savingThrowToggleState: Map<string, boolean> = new Map();
  readonly savingThrowExtraToggles = computed(() => {
    const card = this.playerCardStateService.playerCard$();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];
    type Toggle = { id: string; label: string; checked: boolean };
    const toggles: Toggle[] = [];
    const seen = new Set<string>();
    const addIfApplicable = (sourceId: string, effect: any) => {
      const raw = effect?.properties?.appliesTo;
      const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
      if (!list.includes('savingThrow')) return;
      const compoundId = `${sourceId}:${effect.id}`;
      if (seen.has(compoundId)) return;
      seen.add(compoundId);
      const saved = this._savingThrowToggleState.has(compoundId) ? !!this._savingThrowToggleState.get(compoundId) : true;
      toggles.push({ id: compoundId, label: String(effect?.name || 'Bonus'), checked: saved });
    };
    for (const it of (items || [])) {
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') addIfApplicable((it as any).item_id_suggestion || (it as any).id_suggestion, e); }
    }
    for (const sp of (spells || [])) {
      const effs = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      for (const e of effs) { if (e?.type === 'CHECK_BONUS') addIfApplicable((sp as any).id_suggestion, e); }
    }
    return toggles.sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));
  });
  onSavingThrowToggleChanged(evt: { id: string; checked: boolean }): void {
    if (!evt || !evt.id) return;
    this._savingThrowToggleState.set(evt.id, !!evt.checked);
  }
  savingThrowToggleStateForPanel(): { [id: string]: boolean } {
    const obj: { [id: string]: boolean } = {};
    this._savingThrowToggleState.forEach((v, k) => { obj[k] = v; });
    return obj;
  }
  private _lastEnabledToggleIdsForSavingThrows: string[] | null = null;
  onSavingThrowRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    this._lastEnabledToggleIdsForSavingThrows = Array.isArray(payload?.enabledToggleIds) ? payload.enabledToggleIds : null;
  }

  callSavingThrowModeDialog(abilityKey: 'str'|'dex'|'con'|'int'|'wis'|'cha', $event: MouseEvent): void {
    $event.preventDefault();
    this.selectedItem.set(abilityKey);
    this.confirmationService.confirm({
      target: $event.target as EventTarget,
      acceptVisible: false,
      rejectVisible: false,
      closable: true
    });
  }

  rollSavingThrow(abilityKey: 'str'|'dex'|'con'|'int'|'wis'|'cha', rollMode: string = RollStateEnum.NORMAL): void {
    const saveMod = this.savingThrowModifier(abilityKey);

    const card = this.playerCardStateService.playerCard$();
    const passiveSpells = Array.isArray(card?.spells) ? card!.spells.filter(s => s?.isPassive) : [];
    const halflingLuckyStacks = passiveSpells.reduce((sum, s) => sum + ((Array.isArray(s.effects) ? s.effects.filter(e => e?.type === 'HALFLING_LUCKY').length : 0)), 0);

    let d20Roll: number;
    let details: string;
    if (rollMode === RollStateEnum.ADVANTAGE || rollMode === RollStateEnum.DISADVANTAGE) {
      const r1 = Math.floor(Math.random() * 20) + 1;
      const r2 = Math.floor(Math.random() * 20) + 1;
      const a1 = this.applyHalflingLuckyToDieForChecks(r1, halflingLuckyStacks);
      const a2 = this.applyHalflingLuckyToDieForChecks(r2, halflingLuckyStacks);
      d20Roll = rollMode === RollStateEnum.ADVANTAGE ? Math.max(a1.value, a2.value) : Math.min(a1.value, a2.value);
      const trig = (a1.triggers || 0) + (a2.triggers || 0);
      const ann = trig > 0 ? ` (Halfling Lucky x${trig})` : '';
      details = `Rolls: [${this.formatLuckyDieDisplayForChecks(r1, a1)}, ${this.formatLuckyDieDisplayForChecks(r2, a2)}] -> Used ${d20Roll}${ann}`;
    } else {
      const initial = Math.floor(Math.random() * 20) + 1;
      const adjusted = this.applyHalflingLuckyToDieForChecks(initial, halflingLuckyStacks);
      d20Roll = adjusted.value;
      const ann = adjusted.triggers > 0 ? ` (Halfling Lucky x${adjusted.triggers})` : '';
      details = `Roll: ${this.formatLuckyDieDisplayForChecks(initial, adjusted)}${ann}`;
    }

    const { totalBonus, parts } = this.computeGlobalCheckBonus('savingThrow' as any);
    const final = d20Roll + saveMod + totalBonus;
    const modifierString = saveMod >= 0 ? `+ ${saveMod}` : `- ${Math.abs(saveMod)}`;
    const partsString = parts.length ? ' ' + parts.join(' ') : '';
    const abilityName = this.abilitiesMap[abilityKey] || abilityKey.toUpperCase();
    const resultDescription = `${abilityName} Save: ${final} (${details} ${modifierString}${partsString})`;

    this.emitRollResults.emit({
      type: `SAVING_THROW_${abilityKey.toUpperCase()}`,
      description: resultDescription
    });
    this.confirmationService.close();
  }

  // Initiative: d20 + Dex mod + initiative bonuses
  private _initiativeToggleState: Map<string, boolean> = new Map();
  private collectInitiativeCheckBonusEntries(): { sourceId: string; effect: any }[] {
    const entries: { sourceId: string; effect: any }[] = [];
    const card = this.playerCardStateService.playerCard$();
    const items = Array.isArray(card?.loot) ? (card!.loot as any[]) : [];
    const spells = Array.isArray(card?.spells) ? card!.spells : [];
    const appliesToInitiative = (effect: any) => {
      const raw = effect?.properties?.appliesTo;
      const list: string[] = Array.isArray(raw) ? raw : (typeof raw === 'string' && raw ? [raw] : []);
      return list.includes('initiative');
    };

    for (const it of (items || [])) {
      if ((it as any)?.equipped === false) continue;
      const effs = Array.isArray(it?.properties?.effects) ? it.properties.effects : [];
      for (const e of effs) {
        if (e?.type !== 'CHECK_BONUS') continue;
        if (!appliesToInitiative(e)) continue;
        entries.push({ sourceId: (it as any).item_id_suggestion || (it as any).id_suggestion, effect: e });
      }
    }

    for (const sp of (spells || [])) {
      const hasToggle = Array.isArray((sp as any)?.effects) && (sp as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
      const isPassive = !!(sp as any)?.isPassive;
      const isActive = (sp as any)?.isActive;

      if (hasToggle && (sp as any)?.isActive === false) {
        continue;
      }
      if (!hasToggle && !(sp as any)?.isPassive) {
        continue;
      }

      const effs = Array.isArray((sp as any)?.effects) ? (sp as any).effects : [];
      for (const e of effs) {
        if (e?.type !== 'CHECK_BONUS') continue;
        if (!appliesToInitiative(e)) continue;
        entries.push({ sourceId: (sp as any).id_suggestion, effect: e });
      }
    }

    return entries;
  }

  private isInitiativeToggleSavedOn(compoundId: string): boolean {
    return this._initiativeToggleState.has(compoundId) ? !!this._initiativeToggleState.get(compoundId) : true;
  }

  private refreshInitiativeEnabledToggleIdsFromState(): void {
    const entries = this.collectInitiativeCheckBonusEntries();
    if (!entries.length) {
      this._lastEnabledToggleIdsForInitiative = null;
      return;
    }
    const enabled: string[] = [];
    for (const { sourceId, effect } of entries) {
      const compoundId = `${sourceId}:${effect.id}`;
      const isSavedOn = this.isInitiativeToggleSavedOn(compoundId);
      if (isSavedOn) {
        enabled.push(compoundId);
      }
    }
    this._lastEnabledToggleIdsForInitiative = enabled;
  }

  readonly initiativeExtraToggles = computed(() => {
    type Toggle = { id: string; label: string; checked: boolean };
    const toggles: Toggle[] = [];
    const seen = new Set<string>();
    for (const { sourceId, effect } of this.collectInitiativeCheckBonusEntries()) {
      const compoundId = `${sourceId}:${effect.id}`;
      if (seen.has(compoundId)) continue;
      seen.add(compoundId);
      const saved = this.isInitiativeToggleSavedOn(compoundId);
      toggles.push({ id: compoundId, label: String(effect?.name || 'Bonus'), checked: saved });
    }
    return toggles.sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));
  });
  onInitiativeToggleChanged(evt: { id: string; checked: boolean }): void {
    if (!evt || !evt.id) return;
    this._initiativeToggleState.set(evt.id, !!evt.checked);
    this.refreshInitiativeEnabledToggleIdsFromState();
  }
  initiativeToggleStateForPanel(): { [id: string]: boolean } {
    const obj: { [id: string]: boolean } = {};
    this._initiativeToggleState.forEach((v, k) => { obj[k] = v; });
    return obj;
  }
  private _lastEnabledToggleIdsForInitiative: string[] | null = null;
  onInitiativeRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    this._lastEnabledToggleIdsForInitiative = Array.isArray(payload?.enabledToggleIds) ? payload.enabledToggleIds : null;
    this.rollInitiative(payload?.rollState || RollStateEnum.NORMAL);
  }
  callInitiativeModeDialog($event: MouseEvent): void {
    $event.preventDefault();
    this.confirmationService.confirm({
      target: $event.target as EventTarget,
      acceptVisible: false,
      rejectVisible: false,
      closable: true
    });
  }
  rollInitiative(rollMode: string = RollStateEnum.NORMAL): void {
    this.refreshInitiativeEnabledToggleIdsFromState();
    const abilityData = this.equipmentBonuses()?.statsBonuses || {};
    const dexMod = abilityData?.['dex'] ?? 0;
    const card = this.playerCardStateService.playerCard$();
    const passiveSpells = Array.isArray(card?.spells) ? card!.spells.filter(s => s?.isPassive) : [];
    const halflingLuckyStacks = passiveSpells.reduce((sum, s) => sum + ((Array.isArray(s.effects) ? s.effects.filter(e => e?.type === 'HALFLING_LUCKY').length : 0)), 0);
    let d20Roll: number;
    let details: string;
    if (rollMode === RollStateEnum.ADVANTAGE || rollMode === RollStateEnum.DISADVANTAGE) {
      const r1 = Math.floor(Math.random() * 20) + 1;
      const r2 = Math.floor(Math.random() * 20) + 1;
      const a1 = this.applyHalflingLuckyToDieForChecks(r1, halflingLuckyStacks);
      const a2 = this.applyHalflingLuckyToDieForChecks(r2, halflingLuckyStacks);
      d20Roll = rollMode === RollStateEnum.ADVANTAGE ? Math.max(a1.value, a2.value) : Math.min(a1.value, a2.value);
      const trig = (a1.triggers || 0) + (a2.triggers || 0);
      const ann = trig > 0 ? ` (Halfling Lucky x${trig})` : '';
      details = `Rolls: [${this.formatLuckyDieDisplayForChecks(r1, a1)}, ${this.formatLuckyDieDisplayForChecks(r2, a2)}] -> Used ${d20Roll}${ann}`;
    } else {
      const initial = Math.floor(Math.random() * 20) + 1;
      const adjusted = this.applyHalflingLuckyToDieForChecks(initial, halflingLuckyStacks);
      d20Roll = adjusted.value;
      const ann = adjusted.triggers > 0 ? ` (Halfling Lucky x${adjusted.triggers})` : '';
      details = `Roll: ${this.formatLuckyDieDisplayForChecks(initial, adjusted)}${ann}`;
    }
    const { totalBonus, parts } = this.computeGlobalCheckBonus('initiative' as any);
    const mod = dexMod + totalBonus;
    const final = d20Roll + mod;
    // Build modifier breakdown: show dex separately from CHECK_BONUS parts
    const dexString = dexMod >= 0 ? `+${dexMod} (Dex)` : `${dexMod} (Dex)`;
    const partsWithDex = [dexString, ...parts];
    const breakdownString = partsWithDex.join(' ');
    const resultDescription = `Initiative: ${final} (${details} ${breakdownString})`;
    this.emitRollResults.emit({ type: 'INITIATIVE', description: resultDescription });
    this.confirmationService.close();
  }

  private rollRawDice(notation: string, mode: RollMode = 'NORMAL'): void {
    if (!notation || typeof notation !== 'string') {
      return;
    }
    const trimmed = notation.trim();
    const m = trimmed.match(/^(\d+)[dD](\d+)(?:\s*([+-])\s*(\d+))?$/);
    if (!m) {
      const staticValue = parseInt(trimmed, 10);
      if (!isNaN(staticValue)) {
        this.emitRollResults.emit({ type: 'DICE', description: `Roll ${trimmed}: ${staticValue}` });
      }
      return;
    }
    const numDice = parseInt(m[1], 10);
    const die = parseInt(m[2], 10);
    let modifier = 0;
    if (m[3] && m[4]) {
      modifier = parseInt(m[4], 10);
      if (m[3] === '-') modifier = -modifier;
    }

    // For advantage/disadvantage, roll twice and pick best/worst
    const rollOnce = (): { rolls: number[]; sum: number } => {
      const rolls: number[] = [];
      let sum = 0;
      for (let i = 0; i < numDice; i++) {
        const r = Math.floor(Math.random() * die) + 1;
        rolls.push(r);
        sum += r;
      }
      return { rolls, sum };
    };

    let finalRolls: number[];
    let finalSum: number;
    let modeLabel = '';
    let extraInfo = '';

    if (mode === 'ADVANTAGE' || mode === 'DISADVANTAGE') {
      const roll1 = rollOnce();
      const roll2 = rollOnce();
      const total1 = roll1.sum + modifier;
      const total2 = roll2.sum + modifier;
      
      if (mode === 'ADVANTAGE') {
        modeLabel = ' (ADV)';
        if (total1 >= total2) {
          finalRolls = roll1.rolls;
          finalSum = roll1.sum;
          extraInfo = ` [${roll1.rolls.join('+')}=${roll1.sum} vs ~~${roll2.rolls.join('+')}=${roll2.sum}~~]`;
        } else {
          finalRolls = roll2.rolls;
          finalSum = roll2.sum;
          extraInfo = ` [~~${roll1.rolls.join('+')}=${roll1.sum}~~ vs ${roll2.rolls.join('+')}=${roll2.sum}]`;
        }
      } else {
        modeLabel = ' (DIS)';
        if (total1 <= total2) {
          finalRolls = roll1.rolls;
          finalSum = roll1.sum;
          extraInfo = ` [${roll1.rolls.join('+')}=${roll1.sum} vs ~~${roll2.rolls.join('+')}=${roll2.sum}~~]`;
        } else {
          finalRolls = roll2.rolls;
          finalSum = roll2.sum;
          extraInfo = ` [~~${roll1.rolls.join('+')}=${roll1.sum}~~ vs ${roll2.rolls.join('+')}=${roll2.sum}]`;
        }
      }
    } else {
      const result = rollOnce();
      finalRolls = result.rolls;
      finalSum = result.sum;
    }

    const total = finalSum + modifier;
    const modStr = modifier ? (modifier > 0 ? `+${modifier}` : String(modifier)) : '';
    const breakdown = `${finalRolls.join('+')}${modStr}`;
    const desc = `Roll${modeLabel} ${trimmed}: ${total} (${breakdown})${extraInfo}`;
    this.emitRollResults.emit({ type: 'DICE', description: desc });
  }

  private calculateArmorClass(
    allItems: InventoryItem[],
    statsBonuses: { [key: string]: number },
    allSpells: Spell[] = []
  ): number {
    const acLog = (...args: any[]) => { try { console.log('[AC]', ...args); } catch {} };
    const getEffects = (item: InventoryItem): any[] => {
      const propsEffects = (item as any)?.properties?.effects;
      const directEffects = (item as any)?.effects;
      if (Array.isArray(propsEffects)) return propsEffects;
      if (Array.isArray(directEffects)) return directEffects;
      return [];
    };

    const items = (allItems || []).filter(i => this.isItemEquipped(i));
    acLog('BEGIN calculateArmorClass', { itemsEquipped: items.length, spellsTotal: Array.isArray(allSpells) ? allSpells.length : 0 });
    const hasArmorEquipped = items.some(i => i?.type === 'ARMOR');
    const hasShieldEquipped = items.some(i => i?.type === 'SHIELD');
    const latestShieldAt: number | undefined = (() => {
      const times = items
        .filter(i => i?.type === 'SHIELD')
        .map(s => (s as any)?.equippedAt)
        .filter(t => typeof t === 'number') as number[];
      return times.length ? Math.max(...times) : undefined;
    })();
    // AC recalculation trace removed
    
    // Determine equipped-at timestamps for precedence
    const getShieldEquippedAt = (shieldItem: any): number | undefined => {
      const t = (shieldItem as any)?.equippedAt;
      return typeof t === 'number' ? t : undefined;
    };

    const getBaseEquippedAt = (candidateSource: 'ITEM' | 'ARMOR_ITEM' | 'SPELL' | 'OTHER_ITEM', container: any): number | undefined => {
      if (candidateSource === 'SPELL') {
        const t = (container as any)?.armorAsMainEquippedAt;
        return typeof t === 'number' ? t : undefined;
      }
      const t = (container as any)?.equippedAt;
      return typeof t === 'number' ? t : undefined;
    };

    const getAbilityMod = (abilityKey: string): number => {
    let maxDexCap = Infinity;
      const baseScore = this.playerCardForm.get(`abilities.${abilityKey}`)?.value ?? 0;
      const fallback = this.getAbilityModifier(baseScore);
      const precomputed = (typeof statsBonuses?.[abilityKey] === 'number') ? statsBonuses[abilityKey] : null;
      return (precomputed ?? fallback) as number;
    };

    // Ability add rule: cap == 0 → ignore; cap > 0 → positives are clamped to cap; negatives are fully applied
    const addWithCap = (mod: number, cap: number | undefined | null, allowNegative: boolean): number => {
      if (!cap || cap <= 0) return 0;
      if (mod < 0) return allowNegative ? mod : 0;
      return Math.min(mod, cap);
    };

    // Collect all ARMOR_CLASS effects from equipped items and passive spells
    type ArmorCandidate = {
      base: number;
      dexCap: number | undefined;
      conCap: number | undefined;
      wisCap: number | undefined;
      chaCap: number | undefined;
      isMainArmor: boolean;
      noArmorOnly: boolean;
      shieldAllowed: boolean;
      sourceKind: 'ITEM' | 'ARMOR_ITEM' | 'SPELL';
      sourceRef?: any;
    };

    const mainArmorCandidates: ArmorCandidate[] = [];
    
    
    // From items
    items.forEach(item => {
      const effects = getEffects(item);
      if (!Array.isArray(effects) || effects.length === 0) return;

      effects.filter(e => e?.type === 'ARMOR_CLASS').forEach(eff => {
        const props = eff?.properties || {};
        const isMainArmor = props?.isMainArmor === true || (item.type === 'ARMOR' && props?.isMainArmor !== false);
        const noArmorOnly = !!props?.noArmorOnly;
        const shieldAllowed = props?.shieldAllowed !== false;

        // Legacy mapping for maxDexBonus
        const legacyMaxDex = typeof props?.maxDexBonus === 'number' ? Number(props.maxDexBonus) : undefined;
        const dexCap = (typeof props?.dexBonusCap === 'number') ? Number(props.dexBonusCap) : legacyMaxDex;
        const conCap = (typeof props?.conBonusCap === 'number') ? Number(props.conBonusCap) : undefined;
        const wisCap = (typeof props?.wisBonusCap === 'number') ? Number(props.wisBonusCap) : undefined;
        const chaCap = (typeof props?.chaBonusCap === 'number') ? Number(props.chaBonusCap) : undefined;

        const acValue = Number(props?.acValue ?? 10);

        if (isMainArmor) {
          // AC candidate:ITEM trace removed
          mainArmorCandidates.push({
            base: acValue,
            dexCap,
            conCap,
            wisCap,
            chaCap,
            isMainArmor: true,
            noArmorOnly,
            shieldAllowed,
            sourceKind: item.type === 'ARMOR' ? 'ARMOR_ITEM' : 'ITEM',
            sourceRef: item
          });
          acLog('Candidate[ITEM]', {
            item: (item as any)?.item_id_suggestion || (item as any)?.id_suggestion || item?.name,
            base: acValue, caps: { dexCap, conCap, wisCap, chaCap }, flags: { noArmorOnly, shieldAllowed }
          });
        } else {
          // Flat adder handled in additive pass
        }
      });
    });

    // From passive spells (gate by TOGGLEABLE isActive)
    const allSpellList = Array.isArray(allSpells) ? allSpells : [];
    allSpellList.forEach(spell => {
      try {
        const hasToggle = Array.isArray((spell as any)?.effects) && (spell as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
        if (hasToggle && (spell as any)?.isActive === false) {
          return; // inactive spell contributes nothing
        }
      } catch {}
      const effects = Array.isArray((spell as any)?.effects) ? (spell as any).effects : [];
      effects.filter((e: any) => e?.type === 'ARMOR_CLASS').forEach((eff: any) => {
        const props = eff?.properties || {};
        const isMainArmor = props?.isMainArmor === true; // default for spells is explicit
        const noArmorOnly = !!props?.noArmorOnly;
        const shieldAllowed = props?.shieldAllowed !== false;
        const legacyMaxDex = typeof props?.maxDexBonus === 'number' ? Number(props.maxDexBonus) : undefined;
        const dexCap = (typeof props?.dexBonusCap === 'number') ? Number(props.dexBonusCap) : legacyMaxDex;
        const conCap = (typeof props?.conBonusCap === 'number') ? Number(props.conBonusCap) : undefined;
        const wisCap = (typeof props?.wisBonusCap === 'number') ? Number(props.wisBonusCap) : undefined;
        const chaCap = (typeof props?.chaBonusCap === 'number') ? Number(props.chaBonusCap) : undefined;
        const acValue = Number(props?.acValue ?? 10);

        // Skip main-armor AC from spells that are not currently marked as equipped
        const considerMain = (spell as any)?.armorAsMainEquipped !== false;

        if (isMainArmor && considerMain) {
          // AC candidate:SPELL trace removed
          mainArmorCandidates.push({
            base: acValue,
            dexCap,
            conCap,
            wisCap,
            chaCap,
            isMainArmor: true,
            noArmorOnly,
            shieldAllowed,
            sourceKind: 'SPELL',
            sourceRef: spell
          });
          acLog('Candidate[SPELL]', {
            spell: (spell as any)?.id_suggestion || (spell as any)?.name,
            base: acValue, caps: { dexCap, conCap, wisCap, chaCap }, flags: { noArmorOnly, shieldAllowed }
          });
        } else {
          // Flat adder handled in additive pass
        }
      });
    });

    // Validate candidates by conditions and compute their totals
    const dexMod = getAbilityMod('dex');
    const conMod = getAbilityMod('con');
    const wisMod = getAbilityMod('wis');
    const chaMod = getAbilityMod('cha');
    acLog('AbilityMods', { dexMod, conMod, wisMod, chaMod });

    const evaluated: Array<{ total: number; candidate: ArmorCandidate }> = [];
    mainArmorCandidates.forEach(c => {
      // Condition checks
      if (c.noArmorOnly && hasArmorEquipped) {
        acLog('Skip candidate due to noArmorOnly while armor equipped', c);
        return;
      }

      // Shield precedence: if a shield is already equipped AND this candidate forbids shields,
      // and the candidate was equipped AFTER the shield, ignore this candidate entirely.
      if (hasShieldEquipped && c.shieldAllowed === false) {
        const baseAt = getBaseEquippedAt(c.sourceKind, c.sourceRef);
        if (typeof latestShieldAt === 'number' && typeof baseAt === 'number' && baseAt > latestShieldAt) {
          acLog('Skip candidate due to shield precedence', { latestShieldAt, baseAt, candidate: c });
          return;
        }
      }

      let total = c.base;

      // Ability adds: negatives allowed when cap > 0
      const dexAdd = addWithCap(dexMod, c.dexCap, true);
      const conAdd = addWithCap(conMod, c.conCap, true);
      const wisAdd = addWithCap(wisMod, c.wisCap, true);
      const chaAdd = addWithCap(chaMod, c.chaCap, true);
      total += dexAdd + conAdd + wisAdd + chaAdd;
      acLog('Candidate total', { base: c.base, adds: { dexAdd, conAdd, wisAdd, chaAdd }, total, caps: { dexCap: c.dexCap, conCap: c.conCap, wisCap: c.wisCap, chaCap: c.chaCap } });

      evaluated.push({ total, candidate: c });
    });

    // Default base if no candidates
    let baseAc: number;
    let chosenBase: { total: number; candidate: ArmorCandidate } | null = null;
    if (evaluated.length > 0) {
      chosenBase = evaluated.reduce((best, cur) => (best == null || cur.total > best.total ? cur : best), null as any);
      baseAc = chosenBase.total;
      acLog('Chosen base', { baseAc, chosenFrom: evaluated.length, candidate: chosenBase?.candidate });
      // AC evaluated/chosenBase traces removed
    } else {
      // Fallback behavior: if any equipped ARMOR has legacy ARMOR_CLASS, compute using that with legacy/derived caps
      // Otherwise default to 10 + Dex (negatives allowed)
      const armorEffects: any[] = [];
      items.filter(i => i?.type === 'ARMOR').forEach(armorItem => {
        const eff = getEffects(armorItem).find(e => e?.type === 'ARMOR_CLASS');
        if (eff) armorEffects.push(eff);
      });

      if (armorEffects.length > 0) {
        // Choose highest acValue armor, apply dex using cap rule if provided; negatives allowed when cap > 0
        let best = 10;
        let bestDexCap: number | undefined = undefined;
        armorEffects.forEach(eff => {
          const props = eff?.properties || {};
          const acVal = Number(props?.acValue ?? 10);
          const legacyMaxDex = typeof props?.maxDexBonus === 'number' ? Number(props.maxDexBonus) : undefined;
          const dexCap = (typeof props?.dexBonusCap === 'number') ? Number(props.dexBonusCap) : legacyMaxDex;
          if (acVal > best) { best = acVal; bestDexCap = dexCap; }
        });
        const addDex = addWithCap(dexMod, bestDexCap, true);
        baseAc = best + addDex;
        acLog('Fallback armor base', { bestAcValue: best, legacyBestDexCap: bestDexCap, dexAdd: addDex, baseAc });
        // AC fallback armor base trace removed
      } else {
        baseAc = 10 + dexMod; // unarmored default, negatives allowed
        acLog('Fallback unarmored base', { dexMod, baseAc });
        // AC fallback unarmored base trace removed
      }
    }

    let totalAc = baseAc;

    // Additive AC effects from equipped items and passive spells
    const addBuffStatAndFlatFromContainer = (effects: any[], containerType: string | null, containerRef?: any) => {
      if (!Array.isArray(effects) || effects.length === 0) return;

      // ARMOR_CLASS as flat adder
      effects
        .filter(e => e?.type === 'ARMOR_CLASS')
        .forEach(eff => {
          const props = eff?.properties || {};
          const isMainArmor = !!props?.isMainArmor;
          // Flat adders stack regardless of container type
          if (!isMainArmor) {
            const add = Number(props?.acValue ?? 0);
            if (!Number.isNaN(add)) {
              // If this is a shield contribution and chosen base forbids shields, apply precedence
              const isShieldContainer = containerType === 'SHIELD';
              if (isShieldContainer && chosenBase && chosenBase.candidate && chosenBase.candidate.shieldAllowed === false) {
                const shieldAt = getShieldEquippedAt(containerRef);
                const baseAt = getBaseEquippedAt(chosenBase.candidate.sourceKind, chosenBase.candidate.sourceRef);
                const blocked = (typeof shieldAt === 'number' && typeof baseAt === 'number' && shieldAt > baseAt);
                if (!blocked) {
                  totalAc += add;
                  acLog('Add flat ARMOR_CLASS', { add, totalAc });
                }
              } else {
                totalAc += add;
                acLog('Add flat ARMOR_CLASS', { add, totalAc });
              }
            }
          }
        });

      // BUFF_STAT new model: properties.stat and properties.buffValue
      effects
        .filter(e => e?.type === 'BUFF_STAT')
        .forEach(eff => {
          const stat = String(eff?.properties?.stat || '').toLowerCase();
          const add = Number(eff?.properties?.buffValue ?? 0);
          if (stat === 'ac' && !Number.isNaN(add)) {
            const isShieldContainer = containerType === 'SHIELD';
            if (isShieldContainer && chosenBase && chosenBase.candidate && chosenBase.candidate.shieldAllowed === false) {
              const shieldAt = getShieldEquippedAt(containerRef);
              const baseAt = getBaseEquippedAt(chosenBase.candidate.sourceKind, chosenBase.candidate.sourceRef);
              const blocked = (typeof shieldAt === 'number' && typeof baseAt === 'number' && shieldAt > baseAt);
              if (!blocked) {
                totalAc += add;
                acLog('Add BUFF_STAT(ac)', { add, totalAc });
              }
            } else {
              totalAc += add;
              acLog('Add BUFF_STAT(ac)', { add, totalAc });
            }
          }
        });

      // MAGIC_BONUS adds to AC only for armor, shield, or accessory (items only)
      if (containerType === 'ARMOR' || containerType === 'SHIELD' || containerType === 'ACCESSORY') {
        effects
          .filter(e => e?.type === 'MAGIC_BONUS')
          .forEach(eff => {
            const add = Number(eff?.properties?.bonus ?? 0);
            if (!Number.isNaN(add)) {
              const isShieldContainer = containerType === 'SHIELD';
              if (isShieldContainer && chosenBase && chosenBase.candidate && chosenBase.candidate.shieldAllowed === false) {
                const shieldAt = getShieldEquippedAt(containerRef);
                const baseAt = getBaseEquippedAt(chosenBase.candidate.sourceKind, chosenBase.candidate.sourceRef);
                const blocked = (typeof shieldAt === 'number' && typeof baseAt === 'number' && shieldAt > baseAt);
                if (!blocked) {
                  totalAc += add;
                  acLog('Add MAGIC_BONUS', { add, totalAc });
                }
              } else {
                totalAc += add;
                acLog('Add MAGIC_BONUS', { add, totalAc });
              }
            }
          });
      }
    };

    // Items
    items.forEach(item => addBuffStatAndFlatFromContainer(getEffects(item), item.type, item));

    // Spells (treat containerType as null; MAGIC_BONUS not applicable); gate by TOGGLEABLE and passive/active rules
    const spellList = Array.isArray(allSpells) ? allSpells : [];
    spellList.forEach(spell => {
      try {
        const hasToggle = Array.isArray((spell as any)?.effects) && (spell as any).effects.some((e: any) => String(e?.type) === 'TOGGLEABLE');
        // Inactive toggled spells contribute nothing
        if (hasToggle && (spell as any)?.isActive === false) {
          return;
        }
        // Non-passive spells without a toggle do not contribute
        if (!hasToggle && !(spell as any)?.isPassive) {
          return;
        }
      } catch {}
      const effects = Array.isArray((spell as any)?.effects) ? (spell as any).effects : [];
      addBuffStatAndFlatFromContainer(effects, null, spell);
    });

    // Apply SHAPESHIFT AC floor if present
    try {
      const floors = this.playerCardStateService.shapeshiftFloors$();
      const floorAc = typeof floors?.armorClass === 'number' ? Number(floors.armorClass) : undefined;
      if (typeof floorAc === 'number') {
        totalAc = Math.max(totalAc, floorAc);
        acLog('Apply SHAPESHIFT floor', { floorAc, totalAc });
      }
    } catch {}

    acLog('END calculateArmorClass', { totalAc });
    return totalAc;
  }

  handleSpellCast($event: RollEvent): void {
    try { console.log('[PlayerCard][handleSpellCast]', { type: $event.type, description: $event.description, endsWithPeriod: $event.description.endsWith('.') }); } catch {}
    this.emitRollResults.emit({
      type: $event.type,
      description: $event.description
    });
  }

  handleSkillCheck($event: RollEvent): void {
    try { console.log('[PlayerCard][handleSkillCheck]', { type: $event.type, description: $event.description, endsWithPeriod: $event.description.endsWith('.') }); } catch {}
    this.emitRollResults.emit({
      type: $event.type,
      description: $event.description
    });
  }

  handleItemAdded(newItem: InventoryItem): void {
    this.playerCardStateService.addItemToInventory(newItem);
  }

  handleSpellAdded(newSpell: any): void {
    const currentCard = this.playerCardStateService.playerCard$();
    if (!currentCard) return;
    const currentSpells = Array.isArray(currentCard.spells) ? currentCard.spells : [];
    const exists = currentSpells.some(s => s.id_suggestion === newSpell.id_suggestion);
    if (exists) {
      return;
    }
    const updatedSpells = [...currentSpells, newSpell];
    this.playerCardStateService.updatePlayerCard({ ...currentCard, spells: updatedSpells });
  }
}

