import { Component, EventEmitter, inject, input, Output, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { SplitButtonModule } from 'primeng/splitbutton';
import { MenuItem } from 'primeng/api';
import { DiceRollResponse, DiceRollerService } from './dice-roller.service';
import { finalize } from 'rxjs/operators';
import { ButtonModule } from 'primeng/button';
import { ConfirmPopup, ConfirmPopupModule } from 'primeng/confirmpopup';
import { ConfirmationService } from 'primeng/api';
import { RollOptionsPanelComponent, RollState } from '../../shared/components/roll-options-panel/roll-options-panel.component';


@Component({
  standalone: true,
  selector: 'app-dice-roller',
  imports: [CommonModule, SplitButtonModule, ButtonModule, ConfirmPopup, ConfirmPopupModule, RollOptionsPanelComponent],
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

  readonly menuItems: MenuItem[] = this.buildMenu();
  private readonly diceRollerService: DiceRollerService = inject(DiceRollerService);
  private confirmationService = inject(ConfirmationService);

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
        error: () => {
          // Leave previous result; could add a toast later
        }
      });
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

  private buildMenu(): MenuItem[] {
    const dice = [4, 6, 8, 10, 12, 20, 100];
    const mult = [1, 2, 3];

    return dice.map(sides => ({
      label: `d${sides}`,
      items: mult.map(n => ({
        label: `${n}d${sides}`,
        command: () => {
          const notation = `${n}d${sides}` as const;
          this.selectedDie.set(notation);
          this.diceRollerService.setSelectedDie(notation);
        },
      })) as MenuItem[],
    })) as MenuItem[];
  }
}
