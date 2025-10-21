import { Component, OnInit, Output, EventEmitter, inject, DestroyRef, Input } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { RadioButtonModule } from 'primeng/radiobutton';
import { ButtonModule } from 'primeng/button';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { distinctUntilChanged, filter } from 'rxjs';
import { tap } from 'rxjs/operators';

export type RollState = 'NORMAL' | 'ADVANTAGE' | 'DISADVANTAGE';
export enum RollStateEnum {
  NORMAL = 'NORMAL',
  ADVANTAGE = 'ADVANTAGE',
  DISADVANTAGE = 'DISADVANTAGE'
}

export interface RollExtraToggle {
  id: string;
  label: string;
  checked: boolean;
  /** Optional group identifier; when provided, toggles with the same groupId behave as exclusive (only one checked at a time). */
  groupId?: string;
}

export interface RollEmitPayload {
  rollState: RollState;
  enabledToggleIds: string[];
}

@Component({
  selector: 'app-roll-options-panel',
  standalone: true,
  imports: [ CommonModule, ReactiveFormsModule, RadioButtonModule, ButtonModule ],
  templateUrl: './roll-options-panel.component.html',
  styleUrls: ['./roll-options-panel.component.scss']
})
export class RollOptionsPanelComponent implements OnInit {
  @Output() rollEmit = new EventEmitter<RollEmitPayload>();
  @Output() toggleChanged = new EventEmitter<{ id: string; checked: boolean }>();
  private destroyRef = inject(DestroyRef);
  rollForm: FormGroup;
  @Input() includeNormal: boolean = true;
  // New: effect-provided toggles
  @Input() toggles: RollExtraToggle[] = [];
  // Optional external state to initialize toggles; if provided, overrides incoming checked values
  @Input() initialToggleState: { [id: string]: boolean } | null = null;
  rollOptions = [
    { value: RollStateEnum.ADVANTAGE, text: 'Advantage' },
    { value: RollStateEnum.NORMAL, text: 'Normal' },
    { value: RollStateEnum.DISADVANTAGE, text: 'Disadvantage' }
  ];

  ngOnInit(): void {
    // Build options based on includeNormal input
    const options = [
      { value: RollStateEnum.ADVANTAGE, text: 'Advantage' }
    ];
    if (this.includeNormal) {
      options.push({ value: RollStateEnum.NORMAL, text: 'Normal' });
    }
    options.push({ value: RollStateEnum.DISADVANTAGE, text: 'Disadvantage' });
    this.rollOptions = options;

    this.rollForm = new FormGroup({
      rollState: new FormControl(RollStateEnum.NORMAL)
    });

    // Initialize toggles from provided initialToggleState if available
    if (this.initialToggleState && Array.isArray(this.toggles)) {
      this.toggles.forEach(t => {
        const saved = (this.initialToggleState as any)[t.id];
        if (typeof saved === 'boolean') {
          t.checked = saved;
        }
      });
    }
    this.watchValueChange();
  }

  onToggleClick(t: RollExtraToggle): void {
    const newState = !t.checked;
    // Enforce exclusivity for toggles that share a groupId
    if (t.groupId) {
      // Uncheck all others in the same group
      (this.toggles || []).forEach(x => {
        if (x !== t && x.groupId === t.groupId) x.checked = false;
      });
      t.checked = newState;
      // If user attempted to uncheck the only selected in the group, immediately re-check to keep one selected
      if (!t.checked) {
        // Re-check default (the same one) to ensure one remains selected
        t.checked = true;
      }
    } else {
      t.checked = newState;
    }
    this.toggleChanged.emit({ id: t.id, checked: t.checked });
  }

  private watchValueChange(): void {
    this.rollForm.valueChanges
      .pipe(
        filter(item => !!item),
        distinctUntilChanged(),
        tap(({rollState}) => {
          const enabledToggleIds = (this.toggles || []).filter(t => t.checked).map(t => t.id);
          this.rollEmit.emit({ rollState, enabledToggleIds });
        }),
        takeUntilDestroyed(this.destroyRef)
      )
      .subscribe()
  }
}
