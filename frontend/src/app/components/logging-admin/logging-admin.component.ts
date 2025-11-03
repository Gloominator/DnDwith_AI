import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Router } from '@angular/router';
import { LoggingAdminService, AdminLogUserSummary } from '../../api/logging-admin.service';
import { Dialog } from 'primeng/dialog';

@Component({
  standalone: true,
  selector: 'app-logging-admin',
  imports: [CommonModule, Dialog],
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
}


