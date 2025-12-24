import { Component, Input } from '@angular/core';
import { CommonModule } from '@angular/common';

@Component({
  selector: 'ui-hp-badge',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './hp-badge.component.html',
  styleUrl: './hp-badge.component.scss'
})
export class HpBadgeComponent {
  @Input() current: number = 0;
  @Input() max: number = 0;
  @Input() temp: number = 0;
}