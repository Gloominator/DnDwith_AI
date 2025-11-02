import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environment/environment';

@Injectable({ providedIn: 'root' })
export class BugReportService {
  private http = inject(HttpClient);
  private base = environment.apiUrl + '/api/bug-report';

  send(payload: any): Observable<any> {
    return this.http.post(this.base, payload);
  }
}


