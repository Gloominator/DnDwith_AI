import { Component, Input } from '@angular/core';
import { CommonModule } from '@angular/common';

@Component({
  selector: 'ui-level-badge',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './level-badge.component.html',
  styleUrl: './level-badge.component.scss'
})
export class LevelBadgeComponent {
  @Input() level: number = 1;
}