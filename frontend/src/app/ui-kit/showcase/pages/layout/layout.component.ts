import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';

@Component({
  selector: 'app-layout',
  standalone: true,
  imports: [CommonModule, RouterModule],
  templateUrl: './layout.component.html',
  styleUrls: ['./layout.component.scss']
})
export class LayoutComponent {
  backgroundHtmlCode = `<div class="page-container">
  <div class="page-bg-image"></div>
  <div class="page-content">
    <!-- Your content here -->
  </div>
</div>`;

  backgroundCssCode = `.page-container {
  position: relative;
  min-height: 100vh;
  background: var(--ui-bg-primary);
}

.page-bg-image {
  position: absolute;
  top: 0;
  left: 50%;
  transform: translateX(-50%);
  width: 100%;
  max-width: 1200px;
  height: 100%;
  background-image: url('/assets/bg-image.png');
  background-repeat: no-repeat;
  background-position: center top;
  background-size: contain;
  opacity: 0.6;
  pointer-events: none;
  z-index: 0;
}

.page-content {
  position: relative;
  z-index: 1;
  padding: var(--ui-space-8);
}`;

  sidebarHtmlCode = `<div class="layout-container">
  <aside class="sidebar">
    <div class="sidebar-header">Menu</div>
    <nav class="sidebar-nav">
      <a class="nav-link">Item 1</a>
      <a class="nav-link">Item 2</a>
    </nav>
  </aside>
  <main class="main-content">
    <!-- Your content here -->
  </main>
</div>`;

  sidebarCssCode = `.layout-container {
  display: flex;
  min-height: 100vh;
  background: var(--ui-bg-primary);
}

.sidebar {
  width: 250px;
  background: var(--ui-bg-secondary);
  border-right: 2px solid var(--ui-border-default);
  padding: var(--ui-space-6);
  position: sticky;
  top: 0;
  height: 100vh;
  overflow-y: auto;
}

.sidebar-header {
  font-size: var(--ui-text-lg);
  font-weight: var(--ui-weight-semibold);
  color: var(--ui-primary);
  margin-bottom: var(--ui-space-6);
}

.sidebar-nav {
  display: flex;
  flex-direction: column;
  gap: var(--ui-space-2);
}

.nav-link {
  padding: var(--ui-space-3);
  color: var(--ui-text-primary);
  text-decoration: none;
  border-radius: var(--ui-radius-base);
  transition: all var(--ui-transition-fast);
}

.nav-link:hover {
  color: var(--ui-primary-hover);
  background: var(--ui-bg-tertiary);
}

.nav-link.active {
  color: #FFFFFF;
  background: var(--ui-bg-tertiary);
}

.main-content {
  flex: 1;
  padding: var(--ui-space-8);
}`;
}