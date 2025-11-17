import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { environment } from '../../environment/environment';
import { catchError, of } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class ClientLogService {
  private http = inject(HttpClient);
  private base = `${environment.apiUrl}/api/client-log`;

  log(tag: string, payload: any, sessionId?: string, message?: string): void {
    const body = {
      tag,
      sessionId,
      payload,
      message
    };
    this.http.post(this.base, body)
      .pipe(catchError(() => of(null)))
      .subscribe();
  }
}

