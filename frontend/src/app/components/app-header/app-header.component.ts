import { Component, signal, WritableSignal } from '@angular/core';
import { ButtonModule } from 'primeng/button';
import { CommonModule } from '@angular/common';
import { StickyHeaderDirective } from '../../shared/directives/sticky-header.directive';
import { Drawer } from 'primeng/drawer';
import { ChatService } from '../../api/chat.service';

@Component({
  selector: 'app-header',
  standalone: true,
  imports: [CommonModule, ButtonModule, StickyHeaderDirective, Drawer ],
  templateUrl: './app-header.component.html',
  styleUrls: ['./app-header.component.scss']
})
export class AppHeaderComponent {
  isSidebarVisible: boolean = false;
  activeSection: WritableSignal<string> = signal('HOME');
  usageOpen: boolean = false;
  usage = signal<{ tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; narrative?: { tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; }, editor?: { tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; }, summary?: { tokensSentWithoutCache: number; tokensCachedImplicit: number; tokensCachedExplicit: number; modelOutputTokens: number; } } | null>(null);
  meta = signal<{ ttlSeconds: number; inputUsdPerMillion: number; outputUsdPerMillion: number; explicitCacheIngestUsdPerMillion: number; explicitCacheStorageUsdPerMillionPerHour: number; } | null>(null);

  constructor(private chatService: ChatService) {}

  toggleMenu(): void {
    this.isSidebarVisible = !this.isSidebarVisible;
  }

  selectSection(section: string, $event: MouseEvent): void {
    this.activeSection.set(section);
    $event.preventDefault();
  }

  toggleProfile() {
    // Implement profile actions here if needed
  }

  toggleUsagePanel() {
    this.usageOpen = !this.usageOpen;
    if (this.usageOpen) {
      this.refreshUsage();
      this.chatService.getUsageMeta().subscribe(m => this.meta.set(m));
    }
  }

  refreshUsage() {
    this.chatService.getUsage().subscribe(u => this.usage.set(u as any));
  }

  resetUsage() {
    this.chatService.resetUsage().subscribe(() => this.refreshUsage());
  }

  // ===== Cost estimator (Gemini paid tier) =====
  private static readonly INPUT_RATE_PER_MILLION_FALLBACK = 0.30; // fallback
  private static readonly OUTPUT_RATE_PER_MILLION_FALLBACK = 2.50; // fallback
  private static readonly EXPLICIT_CACHE_RATE_PER_MILLION_FALLBACK = 0.075; // fallback
  private static readonly EXPLICIT_CACHE_STORAGE_RATE_PER_MILLION_PER_HOUR_FALLBACK = 1.00; // fallback

  private cost(tokens: number, ratePerMillion: number): number {
    if (!tokens || tokens <= 0) return 0;
    return (tokens / 1_000_000) * ratePerMillion;
  }

  inputCost(): number {
    const u = this.usage();
    const m = this.meta();
    const rate = m?.inputUsdPerMillion ?? AppHeaderComponent.INPUT_RATE_PER_MILLION_FALLBACK;
    return this.cost(u?.tokensSentWithoutCache ?? 0, rate);
  }

  outputCost(): number {
    const u = this.usage();
    const m = this.meta();
    const rate = m?.outputUsdPerMillion ?? AppHeaderComponent.OUTPUT_RATE_PER_MILLION_FALLBACK;
    return this.cost(u?.modelOutputTokens ?? 0, rate);
  }

  explicitCacheCost(): number {
    const u = this.usage();
    const m = this.meta();
    const rate = m?.explicitCacheIngestUsdPerMillion ?? AppHeaderComponent.EXPLICIT_CACHE_RATE_PER_MILLION_FALLBACK;
    return this.cost(u?.tokensCachedExplicit ?? 0, rate);
  }

  explicitCacheStorageCost(): number {
    const u = this.usage();
    const m = this.meta();
    const perHour = m?.explicitCacheStorageUsdPerMillionPerHour ?? AppHeaderComponent.EXPLICIT_CACHE_STORAGE_RATE_PER_MILLION_PER_HOUR_FALLBACK;
    const ttlSeconds = m?.ttlSeconds ?? 3 * 60 * 60;
    const hours = ttlSeconds / 3600;
    return this.cost((u?.tokensCachedExplicit ?? 0), perHour * hours);
  }

  totalCost(): number {
    return this.inputCost() + this.outputCost() + this.explicitCacheCost() + this.explicitCacheStorageCost();
  }
}
