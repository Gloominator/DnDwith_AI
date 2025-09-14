import { Component, EventEmitter, inject, input, Output, signal, WritableSignal } from '@angular/core';
import { SplitButtonModule } from 'primeng/splitbutton';
import { MenuItem } from 'primeng/api';
import { DiceRollResponse, DiceRollerService } from './dice-roller.service';
import { finalize } from 'rxjs/operators';
import { ButtonModule } from 'primeng/button';


@Component({
  standalone: true,
  selector: 'app-dice-roller',
  imports: [SplitButtonModule, ButtonModule],
  templateUrl: 'dice-roller.component.html',
  styleUrls: ['./dice-roller.component.scss'],
})
export class DiceRollerComponent {
  selectedDie = signal<string>('1d20');
  styleClass = input<string>('');
  rollResult: WritableSignal<number> = signal(0);
  breakdown = signal<string>('');
  disabled = input(false);
  @Output() emitRollResults: EventEmitter<number> = new EventEmitter();

  readonly menuItems: MenuItem[] = this.buildMenu();
  private readonly diceRollerService: DiceRollerService = inject(DiceRollerService);

  roll() {
    this.diceRollerService.roll('normal')
      .pipe(finalize(() => {}))
      .subscribe({
        next: (res: DiceRollResponse) => {
          this.rollResult.set(res.total);
          this.breakdown.set(res.breakdown);
          this.emitRollResults.emit(res.total);
        },
        error: () => {
          // Leave previous result; could add a toast later
        }
      });
  }

  rollAdv() {
    this.diceRollerService.roll('adv')
      .pipe(finalize(() => {}))
      .subscribe({
        next: (res: DiceRollResponse) => {
          this.rollResult.set(res.total);
          this.breakdown.set(res.breakdown);
          this.emitRollResults.emit(res.total);
        },
        error: () => {}
      });
  }

  rollDis() {
    this.diceRollerService.roll('dis')
      .pipe(finalize(() => {}))
      .subscribe({
        next: (res: DiceRollResponse) => {
          this.rollResult.set(res.total);
          this.breakdown.set(res.breakdown);
          this.emitRollResults.emit(res.total);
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
