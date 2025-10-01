import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../environment/environment';
import { Observable } from 'rxjs';

export interface MechanicsComputeResponse {
  abilityModifiers: { [key: string]: number };
  proficiencyBonus: number;
  maxSlotLevel: number;
  armorClass: number;
}

@Injectable({ providedIn: 'root' })
export class MechanicsService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;

  compute(level: number, abilities: { [key: string]: number }): Observable<MechanicsComputeResponse> {
    const body = {
      level: level ?? 1,
      abilities: abilities || {}
    };
    console.debug('[Mechanics] compute start', { level: body.level, abilities: Object.keys(body.abilities).length });
    return this.http.post<MechanicsComputeResponse>(`${this.apiUrl}/mechanics/compute`, body);
  }
}


