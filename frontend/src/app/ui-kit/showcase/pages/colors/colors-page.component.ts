import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';

interface ColorToken {
  name: string;
  variable: string;
  description?: string;
}

@Component({
  selector: 'app-colors-page',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './colors-page.component.html',
  styleUrl: './colors-page.component.scss'
})
export class ColorsPageComponent {
  brandColors: ColorToken[] = [
    { name: 'Primary', variable: '--ui-primary', description: 'Main brand color' },
    { name: 'Primary Hover', variable: '--ui-primary-hover', description: 'Hover state' },
    { name: 'Primary Active', variable: '--ui-primary-active', description: 'Active state' },
  ];

  backgroundColors: ColorToken[] = [
    { name: 'Primary BG', variable: '--ui-bg-primary', description: 'Main background' },
    { name: 'Secondary BG', variable: '--ui-bg-secondary', description: 'Cards, elevated' },
    { name: 'Tertiary BG', variable: '--ui-bg-tertiary', description: 'Nested elements' },
  ];

  textColors: ColorToken[] = [
    { name: 'Primary Text', variable: '--ui-text-primary', description: 'Main text' },
    { name: 'Secondary Text', variable: '--ui-text-secondary', description: 'Secondary text' },
    { name: 'Tertiary Text', variable: '--ui-text-tertiary', description: 'Muted text' },
    { name: 'Quaternary Text', variable: '--ui-text-quaternary', description: 'Very muted text' },
    { name: 'Disabled Text', variable: '--ui-text-disabled', description: 'Disabled state' },
  ];

  statusColors: ColorToken[] = [
    { name: 'Success', variable: '--ui-success', description: 'Success states' },
    { name: 'Warning', variable: '--ui-warning', description: 'Warning states' },
    { name: 'Error', variable: '--ui-error', description: 'Error states' },
    { name: 'Info', variable: '--ui-info', description: 'Info states' },
  ];

  getComputedColor(variable: string): string {
    if (typeof window === 'undefined') {
      return '';
    }
    const value = getComputedStyle(document.documentElement).getPropertyValue(variable).trim();
    return value || 'N/A';
  }

  copyToClipboard(text: string) {
    navigator.clipboard.writeText(text);
  }
}