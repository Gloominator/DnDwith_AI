import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { LoggingAdminService, AdminLogUserSummary, TariffPlan } from '../../api/logging-admin.service';
import { Dialog } from 'primeng/dialog';

@Component({
  standalone: true,
  selector: 'app-logging-admin',
  imports: [CommonModule, FormsModule, Dialog],
  templateUrl: './logging-admin.component.html',
  styleUrls: ['./logging-admin.component.scss']
})
export class LoggingAdminComponent {
  private api = inject(LoggingAdminService);
  private router = inject(Router);

  users: AdminLogUserSummary[] = [];
  loading = true;
  error: string | null = null;

  usageOpen = false;
  selectedUsername: string | null = null;
  usageSummary: { periodKey: string; totals: any; byAgent: Record<string, any>; rates: any; ttlSeconds: number; } | null = null;

  tariffOpen = false;
  tariffs: TariffPlan[] = [];
  selectedTariff: string | null = null;

  ngOnInit() {
    this.api.listUsers().subscribe({
      next: (rows) => { this.users = rows; this.loading = false; },
      error: (err) => { this.error = 'Failed to load users'; this.loading = false; }
    });
  }

  openUser(u: AdminLogUserSummary) {
    this.router.navigate(['/logging', u.username]);
  }

  openUsage(u: AdminLogUserSummary) {
    this.selectedUsername = u.username;
    this.usageOpen = true;
    this.usageSummary = null;
    this.api.getUserUsage(u.username).subscribe({
      next: (s) => { this.usageSummary = s; },
      error: () => { this.usageSummary = { periodKey: '', totals: { costUsd: 0 }, byAgent: {}, rates: {}, ttlSeconds: 0 } as any; }
    });
  }

  openTariff(u: AdminLogUserSummary) {
    this.selectedUsername = u.username;
    this.selectedTariff = u.tariff || null;
    this.tariffOpen = true;
    if (this.tariffs.length === 0) {
      this.api.listTariffs().subscribe({ next: (t) => { this.tariffs = t; }, error: () => {} });
    }
  }

  saveTariff() {
    if (!this.selectedUsername || !this.selectedTariff) { this.tariffOpen = false; return; }
    const username = this.selectedUsername;
    const tariff = this.selectedTariff;
    this.api.setUserTariff(username, tariff).subscribe({
      next: () => {
        // update local row
        this.users = this.users.map(u => u.username === username ? { ...u, tariff } : u);
        this.tariffOpen = false;
      },
      error: () => { this.tariffOpen = false; }
    });
  }
}


