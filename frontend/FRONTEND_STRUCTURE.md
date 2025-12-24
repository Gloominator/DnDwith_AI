# Frontend Structure Documentation

## Overview
Angular standalone components application with PrimeNG UI library. Uses signals for reactive state management.

---

## Directory Structure

```
frontend/src/
├── app/
│   ├── api/                    # HTTP API clients
│   ├── components/             # Feature components
│   ├── guards/                 # Route guards (auth)
│   ├── interceptors/           # HTTP interceptors
│   ├── resolvers/              # Route resolvers
│   ├── services/               # Business logic services
│   ├── shared/                 # Shared utilities
│   │   ├── components/         # Reusable UI components
│   │   ├── const/              # Constants
│   │   ├── directives/         # Custom directives
│   │   ├── interfaces/         # TypeScript interfaces
│   │   ├── prompts/            # AI prompts
│   │   └── utils/              # Utility functions
│   ├── ui-kit/                 # UI Kit (newly created)
│   │   ├── components/         # Reusable UI Kit components
│   │   ├── directives/         # UI Kit directives
│   │   └── pipes/              # UI Kit pipes
│   ├── app.component.*         # Root component
│   ├── app.config.ts           # App configuration
│   └── app.routes.ts           # Route definitions
├── styles.scss                 # Global styles
└── index.html                  # Entry HTML
```

---

## Current Components

### Feature Components (`/components`)

1. **app-header** - Main navigation header with theme toggle
2. **campaign-sammary** - Adventure summary display and editing
3. **db-admin** - Database admin panel
4. **dice-roller** - Dice rolling interface with history
5. **dnd-chat** - Main chat interface with AI (194KB - largest component)
6. **effect-editor** - Effect creation/editing for items/spells
7. **error-logs** - Error log viewer
8. **inventory-display** - Character inventory management
9. **logging-admin** - Admin logging interface
10. **login** - Authentication page
11. **player-card** - Character sheet display (90KB - complex)
12. **select-character** - Campaign/character selection screen
13. **session-zero-quiz** - Character creation wizard
14. **skills-display** - Skills list with proficiency management
15. **spellbook-display** - Spell list and management
16. **start-journey** - Adventure selection/start screen

### Shared Components (`/shared/components`)

1. **loading-indicator** - Typing animation for loading states
2. **roll-options-panel** - Dice roll configuration panel

---

## Current Styling System

### Global Theme (`styles.scss`)
- **649 lines** of comprehensive theming
- CSS variables system for light/dark modes
- PrimeNG component overrides

### Color System (CSS Variables)

**Light Mode:**
- `--app-bg`: #ffffff
- `--app-text`: #111827
- `--app-border`: #d1d5db
- `--app-surface`: #f8f9fa

**Dark Mode:**
- `--app-bg`: #0f172a (deep blue-gray)
- `--app-text`: #f1f5f9 (bright readable)
- `--app-border`: #475569
- `--app-surface`: #1e293b

### Theme Variables Categories
1. **Core backgrounds** - app-bg, app-surface, app-surface-alt
2. **Text colors** - text, text-secondary, text-muted, text-disabled
3. **Borders** - border, border-light, border-strong
4. **Interactive** - input-bg, button-bg, button-hover
5. **Cards/Panels** - card-bg, card-header-bg, panel-border
6. **Stats/Attributes** - stat-button-*, hp-box-*, gold-box-*
7. **Skills** - skill-header-bg, skill-hover-bg
8. **Inventory** - inventory-bg, inventory-item-hover
9. **Dice/Rolls** - dice-text-color, roll-token-bg
10. **Semantic colors** - success, error, warning, info

### PrimeNG Theme Config (`shared/const/custom-theme.ts`)
- Two presets: `MyPreset` (zinc) and `customPreset` (purple)
- Semantic color scheme for light/dark modes
- Based on PrimeNG Aura preset

---

## Existing Shared Resources

### Directives (`/shared/directives`)
1. **value-change-ripple-directive** - Visual feedback for field updates
2. **sticky-header** - Sticky header behavior

### Pipes (`/shared`)
1. **stat-bonus.pipe** - Formats stat bonuses (+/-N)

### Interfaces (`/shared/interfaces`)
1. **effects.interface** - Effect definitions and instances
2. **spell.interface** - Spell data structure
3. **inventory.interface** - Inventory items and bonuses
4. **player-card.interface** - Character sheet model
5. **dice-roll** - Dice roll events
6. **sammery** (summary) - Adventure synopsis

### Constants (`/shared/const`)
1. **custom-theme.ts** - PrimeNG theme presets
2. **skills.ts** - D&D skills dictionary
3. **route-names.ts** - Route path constants
4. **session-storage-keys.ts** - Storage key constants

### Utils (`/shared/utils`)
1. **normalization.util** - Data normalization
2. **tags.util** - Tag processing
3. **json-utils** - JSON utilities

---

## State Management Pattern

### Services
- **PlayerCardStateService** - Character sheet state (signals + computed)
- **RollRequestBusService** - Event bus for dice rolls
- **SessionStorageService** - Ephemeral UI state
- **PendingStatsService** - Pending character changes
- **PlayerPreferencesService** - User preferences
- **AdventureSynopsisService** - Campaign synopsis
- **EffectDefinitionsService** - Effect validation

### State Flow
1. Backend is source of truth
2. Frontend maintains optimistic updates
3. PlayerCard sent with every chat message (stateless backend)
4. Signals used for reactive UI updates

---

## UI Library Stack

### PrimeNG Components Used
- Card, Panel, Accordion
- Button, InputText, InputNumber, Checkbox, Select
- Dialog, Drawer, ConfirmPopup
- Tabs, Divider
- DataTable
- Toast, Tooltip
- OrderList, ListBox
- SpeedDial

### Icons
- PrimeIcons library

---

## Component Size Analysis

**Large Components (potential refactor targets):**
1. `dnd-chat.component.ts` - 194KB
2. `player-card.component.ts` - 90KB
3. `inventory-display.component.ts` - 68KB
4. `spellbook-display.component.ts` - 62KB

**Complex Feature Components:**
- Most have separate SCSS files (3-12KB)
- HTML templates range from 1-20KB
- Many have sub-components (editors)

---

## Current Gaps for UI Kit

### Missing Reusable Components
1. **Buttons** - No standardized button component (uses PrimeNG directly)
2. **Cards** - No custom card wrapper
3. **Forms** - No form field wrappers
4. **Typography** - No text/heading components
5. **Badges/Chips** - Defined in global styles only
6. **Icons** - No icon wrapper component
7. **Layout** - No grid/container components
8. **Modals** - No custom modal wrapper

### Styling Inconsistencies
1. Some components have inline styles
2. Mix of CSS variables and hard-coded colors
3. No standardized spacing system (tokens)
4. No component-specific SCSS modules shared across features

### Design System Needs
1. **Typography scale** - No defined font sizes/weights
2. **Spacing tokens** - No standardized spacing (4px, 8px, 16px, etc.)
3. **Border radius tokens** - Hard-coded values
4. **Shadow system** - No elevation tokens
5. **Animation tokens** - No standardized transitions/durations

---

## Recommendations for UI Kit Implementation

### Phase 1: Foundation
1. Create design tokens file (spacing, typography, shadows, radius)
2. Document color system formally
3. Create base typography components (H1-H6, Text, Caption)

### Phase 2: Core Components
1. Button (variants: primary, secondary, ghost, icon)
2. Input/Textarea/Select wrappers
3. Card wrapper with standardized header/body/footer
4. Badge/Chip component

### Phase 3: Complex Components
1. Modal/Dialog wrapper
2. Form field wrapper (label + input + error)
3. Layout components (Container, Grid, Stack)
4. Icon wrapper with size variants

### Phase 4: Specialized
1. Dice-related components (could extract from dice-roller)
2. Stat display components (from player-card)
3. Effect chips (from global styles)

---

## Notes
- Project uses **standalone components** (no NgModules)
- **Angular signals** for reactivity
- **PrimeNG** as base UI library (don't replace, wrap)
- **Dark mode** via CSS class `.dark-mode` on body
- Component styles are **scoped** (not global)
- Global styles in `styles.scss` should migrate to UI Kit

---

## Next Steps for UI Kit Creation
1. Analyze Figma design for design tokens
2. Create `/ui-kit/styles` folder for SCSS modules
3. Build foundational components (Button, Card, Input wrappers)
4. Document component API and usage
5. Gradually refactor existing components to use UI Kit