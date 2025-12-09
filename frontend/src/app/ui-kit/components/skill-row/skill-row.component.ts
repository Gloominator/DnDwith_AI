import { Component, Input } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ProficiencyLabelComponent, ProficiencyState } from '../proficiency-label/proficiency-label.component';
import { TooltipIconComponent } from '../tooltip-icon/tooltip-icon.component';

@Component({
  selector: 'app-skill-row',
  standalone: true,
  imports: [CommonModule, ProficiencyLabelComponent, TooltipIconComponent],
  templateUrl: './skill-row.component.html',
  styleUrl: './skill-row.component.scss'
})
export class SkillRowComponent {
  @Input() proficiencyState: ProficiencyState = 'default';
  @Input() bonus: number = 0;
  @Input() skillName: string = '';
  @Input() tooltipTitle: string = '';
  @Input() tooltipDescription: string = '';

  get formattedBonus(): string {
    if (this.bonus === 0) {
      return '0';
    }
    return this.bonus > 0 ? `+${this.bonus}` : `${this.bonus}`;
  }
}