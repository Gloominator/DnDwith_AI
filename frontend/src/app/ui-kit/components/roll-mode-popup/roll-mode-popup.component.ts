import { Component, EventEmitter, Output, Input, HostListener, ElementRef, inject } from '@angular/core';
import { CommonModule } from '@angular/common';

export type RollMode = 'NORMAL' | 'ADVANTAGE' | 'DISADVANTAGE';

@Component({
  selector: 'ui-roll-mode-popup',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './roll-mode-popup.component.html',
  styleUrl: './roll-mode-popup.component.scss'
})
export class RollModePopupComponent {
  private elementRef = inject(ElementRef);

  @Input() visible = false;
  @Input() positionX = 0;
  @Input() positionY = 0;

  @Output() modeSelected = new EventEmitter<RollMode>();
  @Output() closed = new EventEmitter<void>();

  selectMode(mode: RollMode): void {
    this.modeSelected.emit(mode);
  }

  @HostListener('document:click', ['$event'])
  onDocumentClick(event: MouseEvent): void {
    if (this.visible && !this.elementRef.nativeElement.contains(event.target)) {
      this.closed.emit();
    }
  }

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.visible) {
      this.closed.emit();
    }
  }
}

