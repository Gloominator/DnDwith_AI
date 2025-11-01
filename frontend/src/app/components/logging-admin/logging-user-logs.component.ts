import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { LoggingAdminService, LogFileDto, Page } from '../../api/logging-admin.service';

@Component({
  standalone: true,
  selector: 'app-logging-user-logs',
  imports: [CommonModule, FormsModule],
  templateUrl: './logging-user-logs.component.html',
  styleUrls: ['./logging-user-logs.component.scss']
})
export class LoggingUserLogsComponent {
  private api = inject(LoggingAdminService);
  private route = inject(ActivatedRoute);

  username = '';
  page?: Page<LogFileDto>;
  loading = true;
  error: string | null = null;
  category: string | '' = '';
  previewText: string | null = null;
  previewLogId: number | null = null;

  ngOnInit() {
    this.route.params.subscribe(p => {
      this.username = p['username'];
      this.load();
    });
  }

  load(page = 0) {
    this.loading = true;
    this.api.listUserLogs(this.username, page, 20, this.category || undefined).subscribe({
      next: (pg) => { this.page = pg; this.loading = false; },
      error: () => { this.error = 'Failed to load logs'; this.loading = false; }
    });
  }

  download(log: LogFileDto) {
    this.api.downloadLog(log.id).subscribe(blob => {
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      const name = log.pathOrKey.substring(log.pathOrKey.lastIndexOf('/') + 1);
      a.download = name;
      a.click();
      window.URL.revokeObjectURL(url);
    });
  }

  view(log: LogFileDto) {
    this.previewText = null;
    this.previewLogId = log.id;
    this.api.viewText(log.id).subscribe({
      next: (text) => { this.previewText = text; },
      error: () => { this.previewText = 'Failed to load preview. Try download instead.'; }
    });
  }

  closePreview() {
    this.previewText = null;
    this.previewLogId = null;
  }
}


