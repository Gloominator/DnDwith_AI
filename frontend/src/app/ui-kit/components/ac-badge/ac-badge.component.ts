import { Component, Input } from '@angular/core';
import { CommonModule } from '@angular/common';

@Component({
  selector: 'ui-ac-badge',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './ac-badge.component.html',
  styleUrl: './ac-badge.component.scss'
})
export class AcBadgeComponent {
  @Input() ac: number = 10;
}
