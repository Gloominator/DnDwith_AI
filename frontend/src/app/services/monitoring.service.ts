import { Injectable, inject, signal, WritableSignal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environment/environment';
import { catchError } from 'rxjs/operators';
import { of } from 'rxjs';

export interface ErrorLogRow {
  id: number;
  createdAt: string | null;
  username: string | null;
  endpoint: string | null;
  httpMethod: string | null;
  errorType: string | null;
  errorMessage: string | null;
  sessionId: string | null;
  httpStatus: number | null;
}

@Injectable({ providedIn: 'root' })
export class MonitoringService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;

  private readonly rowsState: WritableSignal<ErrorLogRow[]> = signal<ErrorLogRow[]>([]);
  private readonly loadingState: WritableSignal<boolean> = signal<boolean>(false);
  private readonly errorState: WritableSignal<string | null> = signal<string | null>(null);

  rows$() { return this.rowsState.asReadonly(); }
  loading$() { return this.loadingState.asReadonly(); }
  error$() { return this.errorState.asReadonly(); }

  fetchRecent(limit: number = 50): void {
    this.loadingState.set(true);
    this.errorState.set(null);
    this.http.get<ErrorLogRow[]>(`${this.apiUrl}/internal-monitoring-xyz123/errors/rows`, { params: { limit } as any })
      .pipe(catchError(err => {
        this.errorState.set(err?.error?.message || 'Failed to load error logs');
        return of([] as ErrorLogRow[]);
      }))
      .subscribe(rows => {
        this.rowsState.set(rows || []);
        this.loadingState.set(false);
      });
  }
}


