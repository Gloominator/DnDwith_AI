import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { AppComponent } from './app/app.component';
import { environment } from './environment/environment';

// Suppress noisy dev-only logs/warnings
if (!environment.production) {
  const originalWarn = console.warn.bind(console);
  const originalLog = console.log.bind(console);
  const originalDebug = (console.debug ? console.debug.bind(console) : originalLog);

  // Common framework/library noise we do not want to see in dev
  const noisyWarnPatterns = [
    /AccordionTab is deprecated/i,
    /OverlayPanel is deprecated/i,
    /Dropdown component is deprecated/i,
    /The configured tracking expression/i
  ];
  const noisyLogPatterns = [
    /Angular is running in development mode\./i
  ];

  // App-specific tagged logs to suppress (e.g., [Hydrate], [Derived], etc.)
  const suppressedTagPatterns = [
    /^\[(Spell|PlayerCard|SkillsDisplay|Hydrate|Derived|Derived\/DB|TogglePersist|History|SessionStorage|AC|ATTACK_STAT_DEBUG|Restore|AutoSave|InventoryDisplay|ItemEditor|EffectEditor|Tags|Init|Reconcile|Store|Autosave|Auth|Boot|ECOMMERCE|INVENTORY_DEBUG|SelectCharacter|Session State|SpellEditor|ImmediateSave)\]/i,
    /^\[DBG]/i
  ];

  const shouldSuppress = (args: any[], extraPatterns: RegExp[] = []) => {
    const text = args.map(a => {
      try { return typeof a === 'string' ? a : JSON.stringify(a); } catch { return String(a); }
    }).join(' ');
    return (
      noisyWarnPatterns.some(r => r.test(text)) ||
      noisyLogPatterns.some(r => r.test(text)) ||
      suppressedTagPatterns.some(r => r.test(text)) ||
      extraPatterns.some(r => r.test(text))
    );
  };

  console.warn = (...args: any[]) => {
    if (shouldSuppress(args)) { return; }
    originalWarn(...args);
  };
  const noisyInfoPatterns = [
    // Temporarily enabled for debugging session/campaign overwrite issue:
    // /^\[Saves]/i,
    // /^\[SessionZeroQuiz]/i
  ];

  console.log = (...args: any[]) => {
    if (shouldSuppress(args, noisyInfoPatterns)) { return; }
    originalLog(...args);
  };
  console.debug = (...args: any[]) => {
    if (shouldSuppress(args)) { return; }
    originalDebug(...args);
  };
}

bootstrapApplication(AppComponent, appConfig)
  .catch((err) => console.error(err));
