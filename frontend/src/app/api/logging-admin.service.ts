import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environment/environment';

export interface AdminLogUserSummary {
  username: string;
  logsCount: number;
  lastLogAt: string | null;
  tariff: string | null; // stub
  tokenUsage: number | null; // stub
}

export interface TariffPlan { name: string; limitUsd: number; }

export interface LogFileDto {
  id: number;
  username: string;
  sessionId?: string;
  category: string;
  agent?: string;
  cacheMode?: string;
  createdAt: string;
  sizeBytes?: number;
  pathOrKey: string;
  extra?: any;
}

export interface Page<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  size: number;
  number: number;
}

@Injectable({ providedIn: 'root' })
export class LoggingAdminService {
  private http = inject(HttpClient);
  private base = environment.apiUrl + '/api/logs';

  listUsers(): Observable<AdminLogUserSummary[]> {
    return this.http.get<AdminLogUserSummary[]>(`${this.base}/users`);
  }

  listUserLogs(username: string, page = 0, size = 20, category?: string): Observable<Page<LogFileDto>> {
    const params: any = { page, size };
    if (category) params.category = category;
    return this.http.get<Page<LogFileDto>>(`${this.base}/${encodeURIComponent(username)}`, { params });
  }

  downloadLog(id: number): Observable<Blob> {
    return this.http.get(`${this.base}/download/${id}`, { responseType: 'blob' });
  }

  viewText(id: number): Observable<string> {
    return this.http.get(`${this.base}/text/${id}`, { responseType: 'text' });
  }

  getUserUsage(username: string): Observable<{ periodKey: string; totals: any; byAgent: Record<string, any>; rates: any; ttlSeconds: number; }> {
    return this.http.get<{ periodKey: string; totals: any; byAgent: Record<string, any>; rates: any; ttlSeconds: number; }>(`${this.base}/usage/${encodeURIComponent(username)}`);
  }

  listTariffs(): Observable<TariffPlan[]> {
    return this.http.get<TariffPlan[]>(`${this.base}/tariffs`);
  }

  setUserTariff(username: string, tariff: string): Observable<{ username: string; tariff: string; tariffStartAt: string; tariffCycleCostUsd: number; }> {
    return this.http.post<{ username: string; tariff: string; tariffStartAt: string; tariffCycleCostUsd: number; }>(`${this.base}/users/${encodeURIComponent(username)}/tariff`, { tariff });
  }

  createUser(payload: { username: string; password: string; confirmPassword: string; admin: boolean; }): Observable<{ username: string; }> {
    return this.http.post<{ username: string; }>(`${this.base}/users`, payload);
  }
}


