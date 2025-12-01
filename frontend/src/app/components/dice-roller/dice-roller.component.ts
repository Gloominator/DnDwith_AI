import { Component, EventEmitter, inject, input, Output, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { DiceRollResponse, DiceRollerService } from './dice-roller.service';
import { finalize } from 'rxjs/operators';
import { ButtonModule } from 'primeng/button';
import { ConfirmPopup, ConfirmPopupModule } from 'primeng/confirmpopup';
import { ConfirmationService } from 'primeng/api';
import { RollOptionsPanelComponent, RollState } from '../../shared/components/roll-options-panel/roll-options-panel.component';
import { OverlayPanelModule } from 'primeng/overlaypanel';

@Component({
  standalone: true,
  selector: 'app-dice-roller',
  imports: [
    CommonModule,
    FormsModule,
    ButtonModule,
    ConfirmPopup,
    ConfirmPopupModule,
    RollOptionsPanelComponent,
    OverlayPanelModule
  ],
  templateUrl: 'dice-roller.component.html',
  styleUrls: ['./dice-roller.component.scss'],
  providers: [ConfirmationService]
})
export class DiceRollerComponent {
  selectedDie = signal<string>('1d20');
  styleClass = input<string>('');
  rollResult: WritableSignal<number> = signal(0);
  disabled = input(false);
  @Output() emitRollResults: EventEmitter<{ [key: string]: string }> = new EventEmitter();

  readonly diceTypes = [4, 6, 8, 10, 12, 20, 100];
  dieCounters: { [sides: number]: number } = {};


  private readonly diceRollerService: DiceRollerService = inject(DiceRollerService);
  private confirmationService = inject(ConfirmationService);

  constructor() {
    // Initialize counters for each die type
    this.diceTypes.forEach(sides => {
      this.dieCounters[sides] = 1;
    });
  }

  roll() {
    this.diceRollerService.roll('normal')
      .pipe(finalize(() => {}))
      .subscribe({
        next: (res: DiceRollResponse) => {
          this.rollResult.set(res.total);
          const notation = this.selectedDie();
          const base = Array.isArray(res.rolls) ? res.rolls.join(', ') : String(res.total);
          const description = `Rolling ${notation}: ${base}`;
          this.emitRollResults.emit({ type: 'FREE_DICE_ROLL', description });
        },
        error: () => {}
      });
  }

  /** Quick roll 1dX when clicking the die name */
  quickRoll(sides: number): void {
    const notation = `1d${sides}`;
    this.diceRollerService.setSelectedDie(notation);
    this.diceRollerService.roll('normal')
      .pipe(finalize(() => {}))
      .subscribe({
        next: (res: DiceRollResponse) => {
          this.rollResult.set(res.total);
          const base = Array.isArray(res.rolls) ? res.rolls.join(', ') : String(res.total);
          const description = `Rolling ${notation}: ${base}`;
          this.emitRollResults.emit({ type: 'FREE_DICE_ROLL', description });
        },
        error: () => {}
      });
  }

  /** Set the selected die from the picker */
  setDie(sides: number): void {
    const count = this.dieCounters[sides] || 1;
    const notation = `${count}d${sides}`;
    this.selectedDie.set(notation);
    this.diceRollerService.setSelectedDie(notation);
  }

  /** Increment die count */
  increment(sides: number): void {
    if (this.dieCounters[sides] < 20) {
      this.dieCounters[sides]++;
    }
  }

  /** Decrement die count */
  decrement(sides: number): void {
    if (this.dieCounters[sides] > 1) {
      this.dieCounters[sides]--;
    }
  }

  /** Clamp input value to valid range */
  clampCount(sides: number): void {
    const val = this.dieCounters[sides];
    if (val == null || val < 1) {
      this.dieCounters[sides] = 1;
    } else if (val > 20) {
      this.dieCounters[sides] = 20;
    } else {
      this.dieCounters[sides] = Math.floor(val);
    }
  }

  callModeDialog($event: MouseEvent): void {
    $event.preventDefault();
    this.confirmationService.confirm({
      target: $event.target as EventTarget,
      acceptVisible: false,
      rejectVisible: false,
      closable: true
    });
  }

  onRollPanelEmit(payload: { rollState: RollState; enabledToggleIds: string[] }): void {
    const state = (payload?.rollState || 'NORMAL').toUpperCase();
    const mode = state === 'ADVANTAGE' ? 'adv' : state === 'DISADVANTAGE' ? 'dis' : 'normal';
    this.diceRollerService.roll(mode as 'normal'|'adv'|'dis')
      .pipe(finalize(() => {}))
      .subscribe({
        next: (res: DiceRollResponse) => {
          this.rollResult.set(res.total);
          const notation = this.selectedDie();
          let description = '';
          if (mode === 'adv' || mode === 'dis') {
            const a = res.rolls?.[0];
            const b = res.rolls?.[1];
            const chosen = res.total;
            description = `Rolling ${notation}: ${a}, ${b} -> ${chosen}`;
          } else {
            const base = Array.isArray(res.rolls) ? res.rolls.join(', ') : String(res.total);
            description = `Rolling ${notation}: ${base}`;
          }
          this.emitRollResults.emit({ type: 'FREE_DICE_ROLL', description });
          this.confirmationService.close();
        },
        error: () => {}
      });
  }
}
