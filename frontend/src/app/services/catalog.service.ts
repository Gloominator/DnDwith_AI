import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environment/environment';

@Injectable({ providedIn: 'root' })
export class CatalogService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;

  getById(id: number): Observable<any> {
    return this.http.get<any>(`${this.apiUrl}/api/items/${id}/dto`);
  }

  getBySuggestion(suggestionId: string, campaignId: string | number, playerCardId: number): Observable<any> {
    return this.http.get<any>(`${this.apiUrl}/api/items/by-suggestion/${encodeURIComponent(suggestionId)}/dto`, {
      params: { campaignId: String(campaignId), playerCardId: String(playerCardId) }
    });
  }
}


