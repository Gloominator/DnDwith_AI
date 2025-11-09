import { Component, Input, Output, EventEmitter, OnInit, OnChanges, SimpleChanges, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule, ReactiveFormsModule, FormBuilder, FormGroup, Validators } from '@angular/forms';
import { OrderListModule } from 'primeng/orderlist';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { InputNumberModule } from 'primeng/inputnumber';
import { DropdownModule } from 'primeng/dropdown';
import { CheckboxModule } from 'primeng/checkbox';
import { TextareaModule } from 'primeng/textarea';
import { DialogModule } from 'primeng/dialog';
import { CardModule } from 'primeng/card';
import { DividerModule } from 'primeng/divider';
import { ChipModule } from 'primeng/chip';
import { AccordionModule } from 'primeng/accordion';
import { MenuModule } from 'primeng/menu';
import { TooltipModule } from 'primeng/tooltip';
import { ConfirmationService, MenuItem } from 'primeng/api';
import { ListboxModule } from 'primeng/listbox';
import { ConfirmPopupModule } from 'primeng/confirmpopup';
import { ElementRef, HostListener, ViewChild } from '@angular/core';
import { MultiSelectModule } from 'primeng/multiselect';

import { Effect, EffectType, ItemWithEffects, SpellWithEffects } from '../../shared/interfaces/effects.interface';
import { skillsDictionary } from '../../shared/const/skills';
import { EffectDefinitionsService } from '../../services/effect-definitions.service';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import { effectiveItemTags } from '../../shared/utils/tags.util';

@Component({
  selector: 'app-effect-editor',
  standalone: true,
  imports: [
    CommonModule, FormsModule, ReactiveFormsModule,
    OrderListModule, ButtonModule, InputTextModule, InputNumberModule,
    DropdownModule, MultiSelectModule, CheckboxModule, TextareaModule, DialogModule,
    CardModule, DividerModule, ChipModule, AccordionModule, MenuModule, TooltipModule,
    ListboxModule, ConfirmPopupModule
  ],
  templateUrl: './effect-editor.component.html',
  styleUrls: ['./effect-editor.component.scss']
})
export class EffectEditorComponent implements OnInit, OnChanges {
  @Input() item: ItemWithEffects | SpellWithEffects | null = null;
  @Input() isSpell: boolean = false;
  @Output() itemChanged = new EventEmitter<ItemWithEffects | SpellWithEffects>();
  @Output() save = new EventEmitter<void>();
  @Output() cancel = new EventEmitter<void>();
  @Output() delete = new EventEmitter<void>();

  private effectDefinitionsService = inject(EffectDefinitionsService);
  private fb = inject(FormBuilder);
  private sanitizer = inject(DomSanitizer);
  private confirmationService = inject(ConfirmationService);

  // Component state
  @ViewChild('deleteButton') deleteButton?: ElementRef<HTMLElement>;
  effects: Effect[] = [];
  selectedEffects: Effect[] = [];
  editingEffect: Effect | null = null;
  showAddEffectDialog = false;
  selectedEffectType: EffectType | null = null;
  effectForm: FormGroup = this.fb.group({});
  highlightedCardId: string | null = null;

  // SHAPESHIFT skills editor state
  shapeshiftSkillsRows: Array<{ key: string; mod: number }> = [];
  readonly shapeshiftSkillOptions: Array<{ label: string; value: string }> = Object
    .entries(skillsDictionary)
    .map(([label, value]) => ({ label, value }))
    .sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));

  // Picker (searchable list) state
  showEffectPicker = false;
  effectPickerOptions: Array<{ type: EffectType; label: string; description: string }> = [];
  pickerFilterText = '';
  pickerScrollTop = 0;
  @ViewChild('pickerContainer') pickerContainer?: ElementRef<HTMLElement>;
  @ViewChild('effectListbox') effectListbox?: any;

  // Form for item/spell basic properties
  itemForm: FormGroup = this.fb.group({
    name: ['', Validators.required],
    description: [''],
    template: [''],
    type: [''],
    quantity: [1],
    level: [0],
    isPassive: [false],
    castType: ['utility'],
    tags: [''] // comma or space separated entry for explicit tags
  });

  // Menu options for adding effects
  addEffectMenuItems: MenuItem[] = [];

  // Preview
  previewHtml: SafeHtml = '';
  editableTemplate: string = '';
  // For chip coloring: explicit vs inferred
  explicitTagSet: Set<string> | null = null;
  // Tags shown as chips (explicit + inferred)
  displayTags: string[] = [];
  // Cache of inferred tags for current item to keep chips updated while typing
  private inferredTagCache: string[] = [];

  // Drag state
  private dragEffectId: string | null = null;

  ngOnInit(): void {
    this.setupAddEffectMenu();
    // Build flat list of effect options for the picker (no categories)
    const types = this.effectDefinitionsService.getAvailableEffectTypes();
    this.effectPickerOptions = types.map(t => {
      const def = this.effectDefinitionsService.getEffectDefinition(t);
      return { type: t, label: def.name, description: def.description };
    });

    // Normalize level: any negative input maps to -1
    const levelControl = this.itemForm.get('level');
    if (levelControl) {
      levelControl.valueChanges.subscribe((v: any) => {
        if (typeof v === 'number' && v < 0) {
          levelControl.setValue(-1, { emitEvent: false });
        }
      });
    }

    // Keep explicit/inferred distinction live while user edits tags
    const tagsControl = this.itemForm.get('tags');
    if (tagsControl) {
      tagsControl.valueChanges.subscribe((raw: any) => {
        const explicit = String(raw || '')
          .split(/[\,\s]+/)
          .map(s => s.trim())
          .filter(Boolean);
        this.explicitTagSet = new Set(explicit);
        const merged = Array.from(new Set([...(explicit || []), ...(this.inferredTagCache || [])]));
        this.displayTags = merged;
      });
    }
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['item'] && this.item) {
      this.loadItem();
    }
  }

  private loadItem(): void {
    if (!this.item) return;

    // Fallback for DB-loaded spells/abilities where effects live under properties.effects
    // Prefer top-level effects when present; otherwise read from properties.effects
    const effectsInputTop = Array.isArray((this.item as any)?.effects) ? (this.item as any).effects : [];
    const effectsInputProps = Array.isArray((this.item as any)?.properties?.effects) ? (this.item as any).properties.effects : [];
    const effectsInput = effectsInputTop.length ? effectsInputTop : effectsInputProps;
    this.effects = [...effectsInput].sort((a, b) => (a?.order || 0) - (b?.order || 0));
    
    // Initialize editable template string for rendering/preview purposes
    this.editableTemplate = (this.item as any)?.template || '';
    // Compose tag preview: explicit from item (spell.tags or item.properties.tags) + inferred runtime
    const explicitTags: string[] = this.isSpell
      ? (Array.isArray((this.item as any)?.tags) ? (this.item as any).tags : [])
      : (Array.isArray((this.item as any)?.properties?.tags) ? (this.item as any).properties.tags : []);
    const inferredTags: string[] = this.isSpell
      ? []
      : effectiveItemTags(this.item as any);
    this.inferredTagCache = inferredTags;
    this.displayTags = Array.from(new Set([...(explicitTags || []), ...(inferredTags || [])]));
    this.explicitTagSet = new Set((explicitTags || []).map(x => String(x).trim()));

    this.itemForm.patchValue({
      name: this.item.name,
      description: this.item.description,
      template: this.item.template,
      type: this.item.type,
      quantity: 'quantity' in this.item ? (this.item as any).quantity : 1,
      level: this.isSpell ? (((this.item as any).level ?? 0) < 0 ? -1 : (this.item as any).level ?? 0) : 0,
      isPassive: this.isSpell ? (this.item as any).isPassive ?? false : false,
      castType: this.isSpell ? (this.item as any).castType ?? 'utility' : 'utility',
      // Show only explicit in the input; chips will include inferred for context
      tags: (explicitTags || []).join(', ')
    });

    this.updatePreview();
  }

  private setupAddEffectMenu(): void {
    const allEffects = this.effectDefinitionsService.getAvailableEffectTypes();

    this.addEffectMenuItems = allEffects.map(type => ({
      label: this.effectDefinitionsService.getEffectDefinition(type).name,
      command: () => this.startAddingEffect(type)
    }));
  }

  // --- Picker flow ---
  openEffectPicker(event?: MouseEvent): void {
    event?.stopPropagation();
    this.showEffectPicker = true;
    setTimeout(() => this.restorePickerUIState(), 0);
  }

  closeEffectPicker(): void {
    // Persist current filter and scroll before closing
    const container = this.pickerContainer?.nativeElement;
    if (container) {
      const listWrapper = container.querySelector('.p-listbox-list-wrapper') as HTMLElement | null;
      if (listWrapper) this.pickerScrollTop = listWrapper.scrollTop;
      const inputEl = container.querySelector('input.p-inputtext') as HTMLInputElement | null;
      if (inputEl) this.pickerFilterText = inputEl.value;
    }
    this.showEffectPicker = false;
  }

  private restorePickerUIState(): void {
    const container = this.pickerContainer?.nativeElement;
    if (!container) return;
    const inputEl = container.querySelector('input.p-inputtext') as HTMLInputElement | null;
    if (inputEl && this.pickerFilterText) {
      inputEl.value = this.pickerFilterText;
      const evt = new Event('input', { bubbles: true });
      inputEl.dispatchEvent(evt);
    }
    const listWrapper = container.querySelector('.p-listbox-list-wrapper') as HTMLElement | null;
    if (listWrapper && this.pickerScrollTop > 0) {
      listWrapper.scrollTop = this.pickerScrollTop;
    }
  }

  onPickerInput(event: Event): void {
    const target = event.target as HTMLElement;
    if (target && target.tagName === 'INPUT') {
      this.pickerFilterText = (target as HTMLInputElement).value;
    }
  }

  onPickEffect(option: { type: EffectType }): void {
    if (!option) return;
    // Save current UI state before opening dialog
    const container = this.pickerContainer?.nativeElement;
    const listWrapper = container?.querySelector('.p-listbox-list-wrapper') as HTMLElement | null;
    if (listWrapper) this.pickerScrollTop = listWrapper.scrollTop;
    const inputEl = container?.querySelector('input.p-inputtext') as HTMLInputElement | null;
    if (inputEl) this.pickerFilterText = inputEl.value;
    // Start editing selected effect
    this.startAddingEffect(option.type);
  }

  // Close picker on outside click / Esc
  @HostListener('document:click', ['$event'])
  handleDocumentClick(ev: MouseEvent): void {
    if (!this.showEffectPicker) return;
    const container = this.pickerContainer?.nativeElement;
    if (container && !container.contains(ev.target as Node)) {
      this.closeEffectPicker();
    }
  }

  @HostListener('document:keydown.escape')
  handleEscape(): void {
    if (this.showEffectPicker) this.closeEffectPicker();
  }

  startAddingEffect(type: EffectType): void {
    this.selectedEffectType = type;
    this.editingEffect = this.createNewEffect(type);
    this.buildEffectForm(this.editingEffect);
    this.showAddEffectDialog = true;
    try {
      if (type === 'ATTACK_STAT') {
        const def = this.effectDefinitionsService.getEffectDefinition(type);
        const opts = (def?.fields || []).find(f => f.key === 'attackStat')?.options || [];
        console.log('[ATTACK_STAT_DEBUG][EffectEditor.startAddingEffect] options at open=', opts);
      }
    } catch {}
  }

  editEffect(effect: Effect): void {
    this.editingEffect = { ...effect };
    this.selectedEffectType = effect.type;
    this.buildEffectForm(this.editingEffect);
    this.showAddEffectDialog = true;
  }

  private createNewEffect(type: EffectType): Effect {
    const definition = this.effectDefinitionsService.getEffectDefinition(type);
    const maxOrder = Math.max(...this.effects.map(e => e.order), 0);

    const base: Effect = {
      id: this.generateEffectId(),
      name: definition.name,
      type: type,
      description: definition.description,
      properties: {},
      isSystemEffect: definition.isSystemEffect,
      order: maxOrder + 1
    };

    // Provide sensible defaults for CHARGES effect
    if (type === 'CHARGES') {
      base.properties = {
        label: 'Charges',
        sharedAcrossStack: true,
        resetCondition: 'long_rest',
        mode: 'fixed',
        max: 1,
        uiMode: 'auto'
      };
    }

    // Prefill DAMAGE custom template default so the editor shows the standard template immediately
    if (type === 'DAMAGE') {
      (base.properties as any).customTemplate = '+{{DAMAGE}}{{TYPE_SUFFIX}}';
    }

    return base;
  }

  private buildEffectForm(effect: Effect): void {
    const definition = this.effectDefinitionsService.getEffectDefinition(effect.type);
    try {
      if (effect.type === 'ATTACK_STAT') {
        const f = Array.isArray(definition?.fields) ? definition.fields.find(x => x?.key === 'attackStat') : undefined;
        console.log('[ATTACK_STAT_DEBUG][EffectEditor.buildEffectForm] field.options=', Array.isArray(f?.options) ? f?.options : f);
      }
    } catch {}
    const formControls: any = {
      name: [effect.name, Validators.required]
    };

    // Helper: read nested value via dotted key (e.g., "match.anyOf", "child.type")
    const getNested = (obj: any, path: string) => {
      try {
        if (!obj || !path) return undefined;
        const parts = path.split('.');
        let cur = obj;
        for (const p of parts) {
          if (cur == null) return undefined;
          cur = cur[p as keyof typeof cur];
        }
        return cur;
      } catch { return undefined; }
    };

    definition.fields.forEach(field => {
      let value = getNested(effect.properties, field.key);
      if (value === undefined || value === null) value = '';
      const validators = field.required ? [Validators.required] : [];

      // Prefill default for DAMAGE.customTemplate when missing so the field is not empty in-editor
      if (effect.type === 'DAMAGE' && field.key === 'customTemplate') {
        const current = typeof value === 'string' ? value.trim() : '';
        if (!current) value = '+{{DAMAGE}}{{TYPE_SUFFIX}}';
      }

      // Coerce CHECK_BONUS.appliesTo and CHECK_BONUS.skills to arrays for the form
      if (effect.type === 'CHECK_BONUS' && (field.key === 'appliesTo' || field.key === 'skills')) {
        if (Array.isArray(value)) {
          // ok
        } else if (typeof value === 'string' && value) {
          value = [value];
        } else {
          value = [];
        }
      }

      // Render convenience for ADD_CHILD_EFFECT text fields representing arrays/objects
      // - match.anyOf / match.allOf / match.noneOf are arrays in data; show CSV in editor
      // - child.properties is an object; show JSON string in editor
      if (effect.type === 'ADD_CHILD_EFFECT') {
        if (field.key === 'match.anyOf' || field.key === 'match.allOf' || field.key === 'match.noneOf') {
          if (Array.isArray(value)) {
            value = value.join(', ');
          }
        }
        if (field.key === 'child.properties') {
          try {
            value = value && typeof value === 'object' ? JSON.stringify(value) : (typeof value === 'string' ? value : '');
          } catch { value = ''; }
        }
      }

      // Render convenience for ADD_CHILD_ENTITY: inline object as JSON
      if (effect.type === 'ADD_CHILD_ENTITY') {
        if (field.key === 'inline') {
          try {
            value = value && typeof value === 'object' ? JSON.stringify(value) : (typeof value === 'string' ? value : '');
          } catch { value = ''; }
        }
      }

      formControls[field.key] = [value, validators];
    });

    // Scaling controls for DAMAGE/HEALING
    if (effect.type === 'DAMAGE' || effect.type === 'HEALING') {
      const slotScaling = (effect.properties && (effect.properties as any).slotScaling) || {};
      formControls['perSlotDice'] = [slotScaling.perSlotDice ?? ''];
      formControls['separateRoll'] = [!!slotScaling.separateRoll];

      // Level scaling managed via a serialized JSON string for simplicity
      const levelScaling = (effect.properties && (effect.properties as any).levelScaling);
      const steps = Array.isArray(levelScaling) ? levelScaling : [];
      formControls['levelScalingSteps'] = [JSON.stringify(steps)];
    }

    this.effectForm = this.fb.group(formControls);

    // Initialize SHAPESHIFT skills rows from effect when editing
    if (effect.type === 'SHAPESHIFT') {
      try {
        const arr = Array.isArray((effect?.properties as any)?.skills) ? (effect.properties as any).skills : [];
        this.shapeshiftSkillsRows = arr
          .map((r: any) => ({ key: String(r?.key || '').toLowerCase(), mod: Number(r?.mod ?? 0) }))
          .filter(r => !!r.key && Number.isFinite(r.mod));
        // De-duplicate by key keeping highest mod
        const byKey: { [k: string]: number } = {};
        for (const r of this.shapeshiftSkillsRows) {
          byKey[r.key] = (typeof byKey[r.key] === 'number') ? Math.max(byKey[r.key], r.mod) : r.mod;
        }
        this.shapeshiftSkillsRows = Object.keys(byKey).map(k => ({ key: k, mod: byKey[k] }));
      } catch { this.shapeshiftSkillsRows = []; }
    }

    // Additional validation: if DAMAGE has menuToggleEnabled true, require non-empty menuToggleLabel
    if (effect.type === 'DAMAGE') {
      this.effectForm.valueChanges.subscribe(val => {
        const enabled = !!val['menuToggleEnabled'];
        const labelCtrl = this.effectForm.get('menuToggleLabel');
        if (labelCtrl) {
          if (enabled) {
            labelCtrl.setValidators([Validators.required]);
          } else {
            labelCtrl.clearValidators();
          }
          labelCtrl.updateValueAndValidity({ emitEvent: false });
        }
      });
      // Initialize the validator state based on initial value
      const initEnabled = !!this.effectForm.get('menuToggleEnabled')?.value;
      const initLabelCtrl = this.effectForm.get('menuToggleLabel');
      if (initLabelCtrl) {
        if (initEnabled) {
          initLabelCtrl.setValidators([Validators.required]);
        } else {
          initLabelCtrl.clearValidators();
        }
        initLabelCtrl.updateValueAndValidity({ emitEvent: false });
      }
    }

    try {
      if (effect.type === 'ATTACK_STAT') {
        const opts = (definition?.fields || []).find(f => f.key === 'attackStat')?.options || [];
        const ctrl = this.effectForm.get('attackStat');
        console.log('[ATTACK_STAT_DEBUG][EffectEditor.afterFormBuild] currentValue=', ctrl?.value, 'options=', opts);
      }
    } catch {}
  }

  saveEffect(): void {
    if (this.effectForm.invalid || !this.editingEffect) return;

    const formValue = this.effectForm.value;
    const definition = this.effectDefinitionsService.getEffectDefinition(this.editingEffect.type);
    try {
      if (this.editingEffect.type === 'ATTACK_STAT') {
        const f = Array.isArray(definition?.fields) ? definition.fields.find(x => x?.key === 'attackStat') : undefined;
        console.log('[ATTACK_STAT_DEBUG][EffectEditor.saveEffect] saving value=', formValue?.['attackStat'], 'available options=', Array.isArray(f?.options) ? f?.options : f);
      }
    } catch {}

    // Helper: set nested value via dotted key
    const setNested = (obj: any, path: string, val: any) => {
      try {
        if (!obj || !path) return;
        const parts = path.split('.');
        let cur = obj;
        for (let i = 0; i < parts.length - 1; i++) {
          const p = parts[i];
          if (cur[p] == null || typeof cur[p] !== 'object') cur[p] = {};
          cur = cur[p];
        }
        cur[parts[parts.length - 1]] = val;
      } catch {}
    };

    // Update effect properties
    this.editingEffect.name = formValue.name;
    definition.fields.forEach(field => {
      let val = formValue[field.key];
      // Enforce lowercase for specific keys
      if (this.editingEffect!.type === 'ATTACK_STAT' && field.key === 'attackStat' && typeof val === 'string') {
        val = val.toLowerCase();
      }
      if (this.editingEffect!.type === 'DAMAGE' && field.key === 'damageType' && typeof val === 'string') {
        val = val.toLowerCase();
      }
      if (this.editingEffect!.type === 'SAVE_THROW' && field.key === 'saveAbility' && typeof val === 'string') {
        val = val.toLowerCase();
      }
      // CHECK_BONUS coercions
      if (this.editingEffect!.type === 'CHECK_BONUS') {
        if (field.key === 'appliesTo' || field.key === 'skills') {
          if (Array.isArray(val)) {
            // keep
          } else if (typeof val === 'string' && val) {
            val = [val];
          } else {
            val = [];
          }
        }
        if (field.key === 'abilityMod' && typeof val === 'string' && val) {
          val = String(val).toLowerCase();
        }
        if (field.key === 'flat') {
          const num = typeof val === 'number' ? val : Number(val);
          if (Number.isFinite(num)) {
            if (num < 0) {
              console.warn('[EffectEditor] CHECK_BONUS.flat cannot be negative; clamped to 0');
            }
            val = Math.max(0, Math.floor(num));
          } else {
            val = undefined;
          }
        }
      }
      // Parse/normalize ADD_CHILD_EFFECT specific UI values
      if (this.editingEffect!.type === 'ADD_CHILD_EFFECT') {
        if (field.key === 'match.anyOf' || field.key === 'match.allOf' || field.key === 'match.noneOf') {
          const raw = typeof val === 'string' ? val : '';
          const arr = raw.split(/[\,\s]+/).map(s => s.trim()).filter(Boolean).map(s => s.toLowerCase());
          val = arr;
        }
        if (field.key === 'child.properties') {
          try {
            val = typeof val === 'string' && val.trim() ? JSON.parse(val) : {};
          } catch { val = {}; }
        }
      }

      // Parse ADD_CHILD_ENTITY.inline JSON into object
      if (this.editingEffect!.type === 'ADD_CHILD_ENTITY') {
        if (field.key === 'inline') {
          try {
            val = typeof val === 'string' && val.trim() ? JSON.parse(val) : undefined;
          } catch { val = undefined; }
        }
      }

      // Write to nested path or flat key
      if (field.key.includes('.')) {
        setNested(this.editingEffect!.properties, field.key, val);
      } else {
        this.editingEffect!.properties[field.key] = val;
      }
    });

    // Persist SHAPESHIFT skills rows from custom UI (override any text field value)
    if (this.editingEffect.type === 'SHAPESHIFT') {
      const rows = Array.isArray(this.shapeshiftSkillsRows) ? this.shapeshiftSkillsRows : [];
      const cleaned = rows
        .map(r => ({ key: String(r?.key || '').toLowerCase(), mod: Number(r?.mod ?? 0) }))
        .filter(r => !!r.key && Number.isFinite(r.mod));
      (this.editingEffect.properties as any).skills = cleaned;
    }

    // Persist scaling for DAMAGE/HEALING
    if (this.editingEffect.type === 'DAMAGE' || this.editingEffect.type === 'HEALING') {
      const perSlotDice = formValue['perSlotDice'];
      const separateRoll = !!formValue['separateRoll'];
      const stepsStr = formValue['levelScalingSteps'];
      const stepsParsed = (() => {
        try { return JSON.parse(stepsStr || '[]'); } catch { return []; }
      })();

      if ((perSlotDice && typeof perSlotDice === 'string') || separateRoll) {
        (this.editingEffect.properties as any).slotScaling = { perSlotDice: perSlotDice ? String(perSlotDice) : '', separateRoll };
      } else {
        delete (this.editingEffect.properties as any).slotScaling;
      }

      if (Array.isArray(stepsParsed) && stepsParsed.length) {
        (this.editingEffect.properties as any).levelScaling = stepsParsed;
      } else {
        delete (this.editingEffect.properties as any).levelScaling;
      }
    }

    // Add or update effect in list
    const existingIndex = this.effects.findIndex(e => e.id === this.editingEffect!.id);
    if (existingIndex >= 0) {
      const prev = this.effects[existingIndex];
      // Preserve derived-effect userEdited flag if present
      const gb = (prev as any)?.grantedBy;
      if (gb && (gb as any).isDerivedEffect) {
        (this.editingEffect as any).grantedBy = { ...(gb as any), userEdited: true };
      }
      this.effects[existingIndex] = this.editingEffect;
    } else {
      this.effects.push(this.editingEffect);
      const newEffectDefinition = this.effectDefinitionsService.getEffectDefinition(this.editingEffect.type);
      if (!newEffectDefinition.isSystemEffect) {
        this.addEffectToTemplate(this.editingEffect.id);
      }
    }

    this.updatePreview();
    this.closeEffectDialog();
    this.showEffectPicker = false;
    this.emitItemChanged();
  }

  // --- SHAPESHIFT skill rows UI actions ---
  addShapeshiftSkillRow(): void {
    this.shapeshiftSkillsRows = [...(this.shapeshiftSkillsRows || []), { key: 'acrobatics', mod: 0 }];
  }

  removeShapeshiftSkillRow(idx: number): void {
    if (idx < 0 || idx >= (this.shapeshiftSkillsRows || []).length) return;
    const next = [...this.shapeshiftSkillsRows];
    next.splice(idx, 1);
    this.shapeshiftSkillsRows = next;
  }

  addEditingEffectToChat(): void {
    if (!this.editingEffect) return;

    const placeholder = `{{${this.editingEffect.id}}}`;
    if (!this.editableTemplate.includes(placeholder)) {
      this.editableTemplate = (this.editableTemplate || '{{name}}') + ` ${placeholder}`;
      this.updatePreview();
      this.emitItemChanged();
    }
  }

  removeEffect(effect: Effect): void {
    this.effects = this.effects.filter(e => e.id !== effect.id);
    // Also remove its placeholder from the editable template to avoid leftover [id] tags
    this.editableTemplate = this.removeEffectPlaceholder(this.editableTemplate, effect.id);
    this.updatePreview();
    this.emitItemChanged();
  }

  closeEffectDialog(): void {
    this.showAddEffectDialog = false;
    this.editingEffect = null;
    this.selectedEffectType = null;
    // If dialog is cancelled/closed, return to list view
    if (this.showEffectPicker) {
      this.showEffectPicker = false;
    }
  }

  onEffectReorder(): void {
    // Update order numbers after reordering; do not rewrite the user template here
    this.effects.forEach((effect, index) => {
      effect.order = index + 1;
    });

    this.updatePreview();
    this.emitItemChanged();
  }

  onTemplateChange(): void {
    this.updatePreview();
    this.emitItemChanged();
  }

  private updatePreview(): void {
    const template = this.editableTemplate || this.generateDefaultTemplate();
    const itemName = this.itemForm.get('name')?.value || '';

    // First, replace the item name placeholder
    let processedTemplate = template.replace(/\{\{name\}\}/g, itemName);

    // Collect placeholders for debugging
    const placeholders = Array.from(processedTemplate.matchAll(/\{\{([^}]+)\}\}/g)).map(m => m[1].trim());
    
    // Then, replace effect placeholders with chips
    const allowedChipTypes = new Set<EffectType>(['D20_ROLL','PROFICIENCY','ATTACK_STAT','DAMAGE','SAVE_THROW','DEFENSE','TOOLS','EXPLODING_D8']);
    const newPreviewHtml = processedTemplate.replace(/\{\{([^}]+)\}\}/g, (match, effectId) => {
      const trimmedId = (effectId as string).trim();
      const effect = this.effects.find(e => e.id === trimmedId);
      if (!effect) {
        return `<span class=\"missing-effect\">[${trimmedId}]</span>`;
      }

      const definition = this.effectDefinitionsService.getEffectDefinition(effect.type);
      if (definition.isSystemEffect) {
        return '';
      }

      const output = definition.outputTemplate ? definition.outputTemplate(effect.properties) : '';
      if (!output) {
        return '';
      }

      // Make dice notation blue
      const styledOutput = output.replace(/(\d+d\d+(?:[+\-]\d+)?)/g, '<span class=\"dice-text\">$1</span>');
      if (allowedChipTypes.has(effect.type)) {
        return `<span class=\"effect-chip\" data-effect-id=\"${effect.id}\" draggable=\"true\" contenteditable=\"false\">${styledOutput}</span>`;
      }
      // Non-whitelisted effects render inline text only (no chip)
      return `<span data-effect-id=\"${effect.id}\" contenteditable=\"false\">${styledOutput}</span>`;
    });

    this.previewHtml = this.sanitizer.bypassSecurityTrustHtml(newPreviewHtml);
  }

  // Helper for template: split explicit tags input safely (Angular template cannot use regex literals)
  splitTagsInput(input: any): string[] {
    try {
      const raw = typeof input === 'string' ? input : '';
      return raw.split(/[\,\s]+/).map(s => s.trim()).filter(Boolean);
    } catch {
      return [];
    }
  }

  private generateDefaultTemplate(): string {
    if (this.isSpell) {
      return `{{name}} ${this.effects.filter(e => !e.isSystemEffect).map(e => `{{${e.id}}}`).join(' and ')}.`;
    } else {
      // For weapons, create a more comprehensive template
      const nonSystemEffects = this.effects.filter(e => !e.isSystemEffect);
      const attackStatEffect = this.effects.find(e => e.type === 'ATTACK_STAT');
      const proficiencyEffect = this.effects.find(e => e.type === 'PROFICIENCY');
      const damageEffect = this.effects.find(e => e.type === 'DAMAGE');
      const magicBonusEffect = this.effects.find(e => e.type === 'MAGIC_BONUS');

      let template = '{{name}}';

      if (magicBonusEffect) {
        template += ' {{magic_bonus}}';
      }

      if (attackStatEffect) {
        template += ' {{attack_stat}}';
      }

      if (proficiencyEffect) {
        template += ' ({{proficiency}})';
      }

      if (damageEffect) {
        template += ' deals {{damage}}';
      }

      // Add any other non-system effects
      const otherEffects = nonSystemEffects.filter(e =>
        e.type !== 'ATTACK_STAT' && e.type !== 'PROFICIENCY' && e.type !== 'DAMAGE' && e.type !== 'MAGIC_BONUS'
      );

      if (otherEffects.length > 0) {
        template += ` and ${otherEffects.map(e => `{{${e.id}}}`).join(' and ')}`;
      }

      
      return template;
    }
  }

  getEffectDefinition(type: EffectType) {
    return this.effectDefinitionsService.getEffectDefinition(type);
  }

  getDropdownOptions(field: any): any[] {
    if (!field.options) return [];
    return field.options.map((opt: string) => ({ label: opt, value: opt }));
  }

  private generateEffectId(): string {
    return `effect_${Date.now()}_${Math.random().toString(36).substr(2, 9)}`;
  }

  // --- New methods for interactive preview ---

  onPreviewInput(event: Event): void {
    const element = event.target as HTMLElement;
    this.editableTemplate = this.htmlToTemplate(element);
    // Live update while typing can be expensive, so we only update on blur.
    // If live updates are needed, this is where you'd call emitItemChanged().
  }

  onPreviewBlur(event: FocusEvent): void {
    const element = event.target as HTMLElement;
    this.editableTemplate = this.htmlToTemplate(element);
    this.emitItemChanged();
  }

  onPreviewHover(event: MouseEvent): void {
    const target = event.target as HTMLElement;
    const chip = target.closest('.effect-chip');
    if (chip) {
      this.highlightedCardId = chip.getAttribute('data-effect-id');
    }
  }

  onPreviewHoverEnd(event: MouseEvent): void {
    this.highlightedCardId = null;
  }

  onPreviewClick(event: MouseEvent): void {
    const target = event.target as HTMLElement;
    const chip = target.closest('.effect-chip');
    if (chip) {
      event.preventDefault();
      const effectId = chip.getAttribute('data-effect-id');
      const effect = this.effects.find(e => e.id === effectId);
      if (effect) {
        this.editEffect(effect);
      }
    }
  }

  onPreviewDragStart(event: DragEvent): void {
    const target = event.target as HTMLElement | null;
    const chip = target?.closest('.effect-chip') as HTMLElement | null;
    if (!chip) return;
    const effectId = chip.getAttribute('data-effect-id');
    if (!effectId) return;
    this.dragEffectId = effectId;
    event.dataTransfer?.setData('text/plain', effectId);
    event.dataTransfer?.setDragImage(chip, chip.offsetWidth / 2, chip.offsetHeight / 2);
  }

  onPreviewDragOver(event: DragEvent): void {
    if (!this.dragEffectId) return;
    event.preventDefault();
  }

  onPreviewDrop(event: DragEvent): void {
    if (!this.dragEffectId) return;
    event.preventDefault();

    const dropPosition = this.computeDropInsertionIndex(event);
    if (dropPosition == null) {
      this.dragEffectId = null;
      return;
    }

    // Move placeholder in the template
    this.editableTemplate = this.movePlaceholderInTemplate(this.editableTemplate, this.dragEffectId, dropPosition);
    this.dragEffectId = null;
    this.updatePreview();
    this.emitItemChanged();
  }

  private htmlToTemplate(element: HTMLElement): string {
    let template = '';
    element.childNodes.forEach(node => {
      if (node.nodeType === Node.TEXT_NODE) {
        template += node.textContent;
      } else if (node.nodeType === Node.ELEMENT_NODE) {
        const el = node as HTMLElement;
        if (el.classList.contains('effect-chip')) {
          const effectId = el.getAttribute('data-effect-id');
          if (effectId) {
            template += `{{${effectId}}}`;
          }
        } else {
          // Preserve inline text from other spans
          template += el.textContent || '';
        }
      }
    });
    return template;
  }

  private emitItemChanged(): void {
    if (!this.item) return;

    const formValue = this.itemForm.value;
    // Parse explicit tags: split by comma or whitespace, snake_case normalization happens in inference
    const tags: string[] = String(formValue.tags || '')
      .split(/[,\s]+/)
      .map(s => s.trim())
      .filter(Boolean);
    this.explicitTagSet = new Set(tags);
    // Clamp any negative level to -1
    const normalizedLevel = typeof formValue.level === 'number' && formValue.level < 0 ? -1 : formValue.level;
    const updatedItem = {
      ...this.item,
      id_suggestion: this.item.id_suggestion,
      name: formValue.name,
      description: formValue.description,
      template: this.editableTemplate,
      type: formValue.type,
      effects: this.effects,
      ...(this.isSpell ? {
        level: normalizedLevel,
        isPassive: formValue.isPassive,
        castType: formValue.castType,
        tags
      } : { quantity: formValue.quantity, properties: { ...(this.item as any)?.properties, tags } })
    };

    try {
      const gb: any = (updatedItem as any)?.grantedBy;
      if (gb && gb.isDerived) {
        // Do not drop the derived metadata; ensure userEdited is sticky once the user edits
        (updatedItem as any).grantedBy = { ...gb, userEdited: true };
        console.log('[EffectEditor][Changed] Editing derived entity -> mark userEdited; keep key', gb?.key);
      }
    } catch {}

    this.itemChanged.emit(updatedItem);
  }

  onSave(): void {
    if (this.itemForm.invalid) return;
    try {
      const raw = this.itemForm.get('tags')?.value;
      console.log('[EffectEditor] onSave rawInput=', raw);
    } catch {}
    this.emitItemChanged();
    try {
      const tagsAfterEmit = Array.from(this.explicitTagSet || []);
      console.log('[EffectEditor] onSave tagsAfterEmit=', tagsAfterEmit);
    } catch {}
    this.save.emit();
  }

  onCancel(): void {
    this.cancel.emit();
  }

  private addEffectToTemplate(effectId: string): void {
    const newPlaceholder = ` {{${effectId}}}`;
    this.editableTemplate += newPlaceholder;
    this.updatePreview();
    this.emitItemChanged();
  }

  // Reassign placeholders logic kept for future but not used on reorder anymore
  private remapPlaceholdersToNewOrder(): void {
    const template = this.editableTemplate || this.generateDefaultTemplate();
    if (!template) return;
    // (No-op in step 1; placeholder remapping will not be invoked on reorder.)
  }

  // ---- Drag-and-drop helpers ----
  private computeDropInsertionIndex(event: DragEvent): number | null {
    const container = event.currentTarget as HTMLElement | null;
    if (!container) return null;

    // Build a linear model of nodes (text or chips)
    const parts: Array<{ kind: 'text'; node: Node } | { kind: 'chip'; el: HTMLElement; effectId: string }> = [];
    container.childNodes.forEach(n => {
      if (n.nodeType === Node.TEXT_NODE) {
        parts.push({ kind: 'text', node: n });
      } else if (n.nodeType === Node.ELEMENT_NODE) {
        const el = n as HTMLElement;
        const id = el.classList.contains('effect-chip') ? el.getAttribute('data-effect-id') : null;
        if (id) parts.push({ kind: 'chip', el, effectId: id });
        else parts.push({ kind: 'text', node: n });
      }
    });

    // Determine index by comparing mouse x against chip midpoints; fallback to end
    const mouseX = event.clientX;
    let insertionIndex = parts.length; // default at end

    for (let i = 0; i < parts.length; i++) {
      const p = parts[i];
      if (p.kind === 'chip') {
        const rect = p.el.getBoundingClientRect();
        const mid = rect.left + rect.width / 2;
        if (mouseX < mid) { insertionIndex = i; break; }
        insertionIndex = i + 1;
      }
    }

    return insertionIndex;
  }

  private movePlaceholderInTemplate(template: string, effectId: string, insertionIndex: number): string {
    // Tokenize template into alternating text and placeholders
    const tokens: Array<{ type: 'text'; value: string } | { type: 'ph'; id: string }> = [];
    const regex = /\{\{([^}]+)\}\}/g;
    let last = 0; let m: RegExpExecArray | null;
    while ((m = regex.exec(template)) !== null) {
      if (m.index > last) tokens.push({ type: 'text', value: template.slice(last, m.index) });
      tokens.push({ type: 'ph', id: m[1].trim() });
      last = regex.lastIndex;
    }
    if (last < template.length) tokens.push({ type: 'text', value: template.slice(last) });

    // Remove all instances of the placeholder (keep first occurrence index for relative moves if needed)
    const remaining = tokens.filter(t => !(t.type === 'ph' && t.id === effectId));

    // Build positions array of slots between tokens (0..n)
    // insertionIndex corresponds to position among token items, snapping to between tokens
    const clampedIndex = Math.max(0, Math.min(insertionIndex, remaining.length));

    // Insert placeholder token at the clamped index
    remaining.splice(clampedIndex, 0, { type: 'ph', id: effectId });

    // Rebuild template
    return remaining.map(t => (t.type === 'text' ? t.value : `{{${t.id}}}`)).join('');
  }

  confirmRemoveEffect(event: MouseEvent, effect: Effect): void {
    this.confirmationService.confirm({
      target: event.target as EventTarget,
      key: 'effect-delete',
      message: 'Remove this effect?',
      acceptLabel: 'Yes',
      rejectLabel: 'No',
      acceptButtonStyleClass: 'p-button-danger p-button-sm',
      rejectButtonStyleClass: 'p-button-text p-button-sm',
      icon: 'pi pi-exclamation-triangle',
      accept: () => this.removeEffect(effect)
    });
  }

  onConfirmDeleteClick(event: MouseEvent): void {
    this.openDeleteConfirmation(event.target as EventTarget);
  }

  private openDeleteConfirmation(target?: EventTarget): void {
    const anchor: EventTarget | undefined = target || (this.deleteButton ? (this.deleteButton.nativeElement as unknown as EventTarget) : undefined);
    this.confirmationService.confirm({
      target: anchor,
      key: 'editor-delete',
      message: this.isSpell ? 'Delete this spell?' : 'Delete this item?',
      acceptLabel: 'Yes',
      rejectLabel: 'No',
      acceptButtonStyleClass: 'p-button-danger p-button-sm',
      rejectButtonStyleClass: 'p-button-text p-button-sm',
      icon: 'pi pi-exclamation-triangle',
      accept: () => this.delete.emit()
    });
  }

  @HostListener('document:keydown', ['$event'])
  onKeyDownDeleteShortcut(event: KeyboardEvent): void {
    if (event.key !== 'Delete') return;
    const targetEl = event.target as HTMLElement | null;
    if (!targetEl) return;
    const tag = targetEl.tagName?.toLowerCase();
    const isTyping = targetEl.isContentEditable || tag === 'input' || tag === 'textarea';
    if (isTyping) return;
    this.openDeleteConfirmation();
  }

  // --- Helpers for placeholder cleanup ---
  private escapeRegExp(text: string): string {
    return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  }

  private removeEffectPlaceholder(template: string, effectId: string): string {
    if (!template) return template;
    const idPattern = this.escapeRegExp(effectId);
    const placeholderRegex = new RegExp(`\\{\\{\\s*${idPattern}\\s*\\}}`, 'g');
    let result = template.replace(placeholderRegex, '');
    // Normalize whitespace around punctuation and collapse doubles
    result = result
      .replace(/\s{2,}/g, ' ')
      .replace(/\s+([,.!?;:])/g, '$1')
      .replace(/\(\s+/g, '(')
      .replace(/\s+\)/g, ')')
      .trim();
    return result;
  }
}
