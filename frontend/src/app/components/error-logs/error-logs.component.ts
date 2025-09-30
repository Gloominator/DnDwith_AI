import { Component, effect, inject, OnInit, Signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { MonitoringService, ErrorLogRow } from '../../services/monitoring.service';

@Component({
  selector: 'app-error-logs',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './error-logs.component.html',
  styleUrls: ['./error-logs.component.scss']
})
export class ErrorLogsComponent implements OnInit {
  private monitoring = inject(MonitoringService);

  rows: Signal<ErrorLogRow[]> = this.monitoring.rows$();
  loading: Signal<boolean> = this.monitoring.loading$();
  error: Signal<string | null> = this.monitoring.error$();

  ngOnInit(): void {
    this.monitoring.fetchRecent(100);
  }
}


