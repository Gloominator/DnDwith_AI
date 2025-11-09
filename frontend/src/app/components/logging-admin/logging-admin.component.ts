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

  // Create user dialog
  createOpen = false;
  newUsername = '';
  newPassword = '';
  newConfirm = '';
  newAdmin = false;
  createError: string | null = null;
  createLoading = false;

  ngOnInit() {
    this.fetchUsers();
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

  openCreate() {
    this.createOpen = true;
    this.createError = null;
    this.newUsername = '';
    this.newPassword = '';
    this.newConfirm = '';
    this.newAdmin = false;
  }

  submitCreate() {
    this.createError = null;
    const u = (this.newUsername || '').trim();
    const p = this.newPassword || '';
    const c = this.newConfirm || '';
    if (u.length < 3 || u.length > 20) { this.createError = 'Username must be 3–20 chars'; return; }
    if (p.length < 6) { this.createError = 'Password must be at least 6 chars'; return; }
    if (p !== c) { this.createError = 'Passwords do not match'; return; }
    this.createLoading = true;
    this.api.createUser({ username: u, password: p, confirmPassword: c, admin: !!this.newAdmin }).subscribe({
      next: () => {
        this.createLoading = false;
        this.createOpen = false;
        this.fetchUsers();
      },
      error: (err) => {
        this.createLoading = false;
        try {
          const msg = err?.error?.error || 'Failed to create user';
          this.createError = String(msg);
        } catch {
          this.createError = 'Failed to create user';
        }
      }
    });
  }

  private fetchUsers() {
    this.loading = true;
    this.api.listUsers().subscribe({
      next: (rows) => { this.users = rows; this.loading = false; },
      error: () => { this.error = 'Failed to load users'; this.loading = false; }
    });
  }
}


