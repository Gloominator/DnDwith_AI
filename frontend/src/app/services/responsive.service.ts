import { Injectable, signal, computed, OnDestroy } from '@angular/core';
import { fromEvent, Subject } from 'rxjs';
import { debounceTime, takeUntil } from 'rxjs/operators';

/**
 * Service for responsive design detection in TypeScript.
 * Use this when you need to conditionally render components or change behavior based on screen size.
 * 
 * For styling, prefer SCSS mixins from _breakpoints.scss instead.
 * 
 * @example
 * // In component
 * readonly responsive = inject(ResponsiveService);
 * 
 * // In template
 * @if (responsive.isMobile()) {
 *   <mobile-menu />
 * } @else {
 *   <desktop-menu />
 * }
 */
@Injectable({ providedIn: 'root' })
export class ResponsiveService implements OnDestroy {
  // Breakpoint values (match SCSS tokens)
  private readonly MOBILE_SM = 320;
  private readonly MOBILE = 480;
  private readonly TABLET = 768;
  private readonly DESKTOP = 1024;
  private readonly DESKTOP_LG = 1200;
  private readonly WIDE = 1400;

  private readonly destroy$ = new Subject<void>();

  // Current viewport width
  readonly viewportWidth = signal(this.getViewportWidth());

  // Computed breakpoint signals
  readonly isMobileSm = computed(() => this.viewportWidth() < this.MOBILE);
  readonly isMobile = computed(() => this.viewportWidth() < this.TABLET);
  readonly isTablet = computed(() => 
    this.viewportWidth() >= this.TABLET && this.viewportWidth() < this.DESKTOP
  );
  readonly isTabletDown = computed(() => this.viewportWidth() < this.DESKTOP);
  readonly isTabletUp = computed(() => this.viewportWidth() >= this.TABLET);
  readonly isDesktop = computed(() => this.viewportWidth() >= this.DESKTOP);
  readonly isDesktopLg = computed(() => this.viewportWidth() >= this.DESKTOP_LG);
  readonly isWide = computed(() => this.viewportWidth() >= this.WIDE);

  // Touch device detection
  readonly isTouchDevice = signal(this.detectTouchDevice());

  // Current breakpoint name for debugging
  readonly currentBreakpoint = computed(() => {
    const width = this.viewportWidth();
    if (width < this.MOBILE) return 'mobile-sm';
    if (width < this.TABLET) return 'mobile';
    if (width < this.DESKTOP) return 'tablet';
    if (width < this.DESKTOP_LG) return 'desktop';
    if (width < this.WIDE) return 'desktop-lg';
    return 'wide';
  });

  constructor() {
    // Listen to window resize with debounce for performance
    fromEvent(window, 'resize')
      .pipe(
        debounceTime(100),
        takeUntil(this.destroy$)
      )
      .subscribe(() => {
        this.viewportWidth.set(this.getViewportWidth());
      });

    // Listen for orientation changes on mobile
    fromEvent(window, 'orientationchange')
      .pipe(takeUntil(this.destroy$))
      .subscribe(() => {
        // Small delay to let the browser update dimensions
        setTimeout(() => {
          this.viewportWidth.set(this.getViewportWidth());
        }, 100);
      });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  private getViewportWidth(): number {
    return window.innerWidth;
  }

  private detectTouchDevice(): boolean {
    return (
      'ontouchstart' in window ||
      navigator.maxTouchPoints > 0 ||
      // @ts-ignore - msMaxTouchPoints exists on older IE/Edge
      navigator.msMaxTouchPoints > 0
    );
  }
}
