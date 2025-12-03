import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';

interface ColorToken {
  name: string;
  variable: string;
  value: string;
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
    { name: 'Primary', variable: '--ui-primary', value: '#0DDF9D', description: 'Main brand color' },
    { name: 'Primary Hover', variable: '--ui-primary-hover', value: '#1de9a7', description: 'Hover state' },
    { name: 'Primary Active', variable: '--ui-primary-active', value: '#0bc589', description: 'Active state' },
  ];

  backgroundColors: ColorToken[] = [
    { name: 'Primary BG', variable: '--ui-bg-primary', value: '#15191B', description: 'Main background' },
    { name: 'Secondary BG', variable: '--ui-bg-secondary', value: '#1a1d23', description: 'Cards, elevated' },
    { name: 'Tertiary BG', variable: '--ui-bg-tertiary', value: '#2a2d35', description: 'Nested elements' },
  ];

  textColors: ColorToken[] = [
    { name: 'Primary Text', variable: '--ui-text-primary', value: '#e8e6e0', description: 'Main text' },
    { name: 'Secondary Text', variable: '--ui-text-secondary', value: '#a8a6a0', description: 'Less emphasis' },
    { name: 'Tertiary Text', variable: '--ui-text-tertiary', value: '#6b6962', description: 'Muted text' },
    { name: 'Disabled Text', variable: '--ui-text-disabled', value: '#4a4842', description: 'Disabled state' },
  ];

  statusColors: ColorToken[] = [
    { name: 'Success', variable: '--ui-success', value: '#0DDF9D', description: 'Success states' },
    { name: 'Warning', variable: '--ui-warning', value: '#f7b731', description: 'Warning states' },
    { name: 'Error', variable: '--ui-error', value: '#ee5a6f', description: 'Error states' },
    { name: 'Info', variable: '--ui-info', value: '#4b7bec', description: 'Info states' },
  ];

  copyToClipboard(text: string) {
    navigator.clipboard.writeText(text);
  }
}