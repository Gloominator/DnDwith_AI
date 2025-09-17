import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../environment/environment';
import { Observable } from 'rxjs';

export interface DiceRollResponse {
  total: number;
  rolls: number[];
  breakdown: string;
  requestId: string;
  serverTime: string;
}

@Injectable({
  providedIn: 'root'
})
export class DiceRollerService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;
  private selectedDie: string = '1d20';

  roll(mode: 'normal' | 'adv' | 'dis' = 'normal'): Observable<DiceRollResponse> {
    const body = { notation: this.selectedDie, mode } as const;
    return this.http.post<DiceRollResponse>(`${this.apiUrl}/rolls`, body);
  }

  setSelectedDie(notation: string): void {
    this.selectedDie = notation;
  }

  getSelectedDie(): string {
    return this.selectedDie;
  }
}
