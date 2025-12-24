import { Component, signal, OnInit, OnDestroy, ViewEncapsulation } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';

interface NavSection {
  title: string;
  items: NavItem[];
}

interface NavItem {
  label: string;
  route: string;
}

@Component({
  selector: 'app-ui-kit-showcase',
  standalone: true,
  imports: [CommonModule, RouterModule],
  templateUrl: './ui-kit-showcase.component.html',
  styleUrls: [
    '../styles/ui-kit.scss',
    './ui-kit-showcase.component.scss'
  ],
  encapsulation: ViewEncapsulation.None
})
export class UiKitShowcaseComponent implements OnInit, OnDestroy {
  sidebarCollapsed = signal(false);

  ngOnInit() {
    document.body.style.backgroundColor = '#15191B';
    document.body.style.margin = '0';
    document.body.style.padding = '0';
  }

  ngOnDestroy() {
    document.body.style.backgroundColor = '';
    document.body.style.margin = '';
    document.body.style.padding = '';
  }

  sections: NavSection[] = [
    {
      title: 'Foundation',
      items: [
        { label: 'Colors', route: '/ui-kit/colors' },
        { label: 'Typography', route: '/ui-kit/typography' },
        { label: 'Spacing', route: '/ui-kit/spacing' },
        { label: 'Icons', route: '/ui-kit/icons' },
        { label: 'Layout', route: '/ui-kit/layout' },
      ]
    },
    {
      title: 'Components',
      items: [
        { label: 'Buttons', route: '/ui-kit/buttons' },
        { label: 'Inputs', route: '/ui-kit/inputs' },
        { label: 'Cards', route: '/ui-kit/cards' },
        { label: 'Badges', route: '/ui-kit/badges' },
        { label: 'Modals', route: '/ui-kit/modals' },
        { label: 'Tooltips', route: '/ui-kit/tooltips' },
      ]
    },
    {
      title: 'Patterns',
      items: [
        { label: 'Forms', route: '/ui-kit/forms' },
        { label: 'Lists', route: '/ui-kit/lists' },
        { label: 'Tables', route: '/ui-kit/tables' },
      ]
    }
  ];

  toggleSidebar() {
    this.sidebarCollapsed.update(v => !v);
  }
}