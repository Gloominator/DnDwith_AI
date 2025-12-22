import { Component, Input, Output, EventEmitter } from '@angular/core';
import { CommonModule } from '@angular/common';

@Component({
  selector: 'app-stat-block',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './stat-block.component.html',
  styleUrl: './stat-block.component.scss'
})
export class StatBlockComponent {
  @Input() statName: string = 'STR';
  @Input() statValue: number = 10;
  @Input() modifier: number = 0;

  @Output() modifierClick = new EventEmitter<void>();
  @Output() modifierRightClick = new EventEmitter<MouseEvent>();

  get formattedModifier(): string {
    if (this.modifier === 0) {
      return '0';
    }
    return this.modifier > 0 ? `+${this.modifier}` : `${this.modifier}`;
  }

  onModifierClick(): void {
    this.modifierClick.emit();
  }

  onModifierRightClick(event: MouseEvent): void {
    event.preventDefault();
    this.modifierRightClick.emit(event);
  }
}