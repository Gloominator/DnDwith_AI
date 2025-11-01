import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Router } from '@angular/router';
import { LoggingAdminService, AdminLogUserSummary } from '../../api/logging-admin.service';

@Component({
  standalone: true,
  selector: 'app-logging-admin',
  imports: [CommonModule],
  templateUrl: './logging-admin.component.html',
  styleUrls: ['./logging-admin.component.scss']
})
export class LoggingAdminComponent {
  private api = inject(LoggingAdminService);
  private router = inject(Router);

  users: AdminLogUserSummary[] = [];
  loading = true;
  error: string | null = null;

  ngOnInit() {
    this.api.listUsers().subscribe({
      next: (rows) => { this.users = rows; this.loading = false; },
      error: (err) => { this.error = 'Failed to load users'; this.loading = false; }
    });
  }

  openUser(u: AdminLogUserSummary) {
    this.router.navigate(['/logging', u.username]);
  }
}


