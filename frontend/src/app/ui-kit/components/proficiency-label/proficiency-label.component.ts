import { Component, Input } from '@angular/core';
import { CommonModule } from '@angular/common';

export type ProficiencyState = 'default' | 'proficiency' | 'expertise' | 'half';

@Component({
  selector: 'app-proficiency-label',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './proficiency-label.component.html',
  styleUrl: './proficiency-label.component.scss'
})
export class ProficiencyLabelComponent {
  @Input() state: ProficiencyState = 'default';
}
