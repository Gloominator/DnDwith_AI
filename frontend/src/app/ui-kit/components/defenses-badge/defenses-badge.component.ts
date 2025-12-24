import { Component, Input, computed, signal } from '@angular/core';
import { CommonModule } from '@angular/common';

export type DefenseKind = 'neutral' | 'vulnerable' | 'resistant' | 'immune';

export interface DefenseEntry {
  type: string;
  kind: DefenseKind;
}

@Component({
  selector: 'ui-defenses-badge',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './defenses-badge.component.html',
  styleUrl: './defenses-badge.component.scss'
})
export class DefensesBadgeComponent {
  @Input() set defenses(value: { [damageType: string]: DefenseKind } | null) {
    this._defenses.set(value || {});
  }

  private _defenses = signal<{ [damageType: string]: DefenseKind }>({});
  
  isHovered = false;
  isPinned = false;

  // Damage type emoji mapping
  private damageTypeEmoji: { [key: string]: string } = {
    'fire': '🔥',
    'cold': '❄️',
    'lightning': '⚡',
    'thunder': '💨',
    'acid': '🧪',
    'poison': '☠️',
    'necrotic': '💀',
    'radiant': '✨',
    'psychic': '🧠',
    'force': '💫',
    'slashing': '⚔️',
    'piercing': '🗡️',
    'bludgeoning': '🔨'
  };

  // Computed: filter out neutral defenses and group by kind
  readonly resistances = computed(() => {
    const defs = this._defenses();
    return Object.entries(defs)
      .filter(([_, kind]) => kind === 'resistant')
      .map(([type]) => type);
  });

  readonly vulnerabilities = computed(() => {
    const defs = this._defenses();
    return Object.entries(defs)
      .filter(([_, kind]) => kind === 'vulnerable')
      .map(([type]) => type);
  });

  readonly immunities = computed(() => {
    const defs = this._defenses();
    return Object.entries(defs)
      .filter(([_, kind]) => kind === 'immune')
      .map(([type]) => type);
  });

  readonly hasAnyDefense = computed(() => {
    return this.resistances().length > 0 || 
           this.vulnerabilities().length > 0 || 
           this.immunities().length > 0;
  });

  readonly resistCount = computed(() => this.resistances().length);
  readonly vulnCount = computed(() => this.vulnerabilities().length);
  readonly immuneCount = computed(() => this.immunities().length);

  get showPopup(): boolean {
    return this.isPinned || this.isHovered;
  }

  getEmoji(type: string): string {
    return this.damageTypeEmoji[type.toLowerCase()] || '🛡️';
  }

  formatTypeWithEmoji(type: string): string {
    const emoji = this.getEmoji(type);
    return `${emoji} ${this.capitalize(type)}`;
  }

  capitalize(str: string): string {
    return str.charAt(0).toUpperCase() + str.slice(1);
  }

  onMouseEnter(): void {
    this.isHovered = true;
  }

  onMouseLeave(): void {
    this.isHovered = false;
  }

  onClick(): void {
    this.isPinned = !this.isPinned;
  }

  onClickOutside(): void {
    if (this.isPinned) {
      this.isPinned = false;
    }
  }
}

