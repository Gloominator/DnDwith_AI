import { Component, effect, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../environment/environment';

@Component({
  standalone: true,
  selector: 'app-db-admin',
  imports: [CommonModule],
  template: `
  <div class="page">
    <h2>DB Admin</h2>
    <div class="filters">
      <label>Scope:
        <select [(ngModel)]="scope()" (ngModelChange)="load()">
          <option value="system">System</option>
          <option value="campaign">Campaign</option>
        </select>
      </label>
      <label>Type:
        <input [value]="type()" (input)="type.set(($event.target as HTMLInputElement).value); load()" placeholder="WEAPON|ARMOR|SPELL|ABILITY" />
      </label>
      <label>Search:
        <input [value]="q()" (input)="q.set(($event.target as HTMLInputElement).value); load()" placeholder="Search by name" />
      </label>
      <button (click)="load()">Refresh</button>
    </div>
    <div *ngIf="error()" class="error">{{error()}}</div>
    <table class="grid" *ngIf="items().length">
      <thead>
        <tr><th>Name</th><th>Suggestion</th><th>Type</th><th>Actions</th></tr>
      </thead>
      <tbody>
        <tr *ngFor="let it of items()">
          <td>{{it.name}}</td>
          <td>{{it.itemIdSuggestion}}</td>
          <td>{{it.type}}</td>
          <td>
            <button (click)="duplicate(it)">Duplicate</button>
            <button (click)="remove(it)">Delete</button>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  `,
  styles: [`
    .page{ padding:16px }
    .filters{ display:flex; gap:12px; align-items:center; margin-bottom:12px }
    .grid{ width:100%; border-collapse: collapse }
    .grid th,.grid td{ border:1px solid #ddd; padding:6px }
    .error{ color:#b00 }
  `]
})
export class DbAdminComponent {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;

  items = signal<any[]>([]);
  q = signal<string>('');
  type = signal<string>('');
  scope = signal<string>('system');
  error = signal<string>('');

  constructor(){
    this.load();
  }

  load(){
    const params: any = {};
    if (this.q()) params.q = this.q();
    if (this.type()) params.type = this.type();
    if (this.scope()) params.scope = this.scope();
    this.http.get<any>(`${this.apiUrl}/api/db/items`, { params }).subscribe({
      next: (res) => { this.items.set(res?.items || []); this.error.set(''); },
      error: (e) => { this.error.set('Failed to load items'); }
    });
  }

  duplicate(it:any){
    const newSuggestion = `${it.itemIdSuggestion}_copy`;
    this.http.post<any>(`${this.apiUrl}/api/db/items/${it.id}/duplicate`, null, { params: { newSuggestionId: newSuggestion }})
      .subscribe({ next: () => this.load(), error: () => this.error.set('Duplicate failed') });
  }

  remove(it:any){
    if (!confirm('Delete?')) return;
    this.http.delete<any>(`${this.apiUrl}/api/db/items/${it.id}`)
      .subscribe({ next: () => this.load(), error: (e) => this.error.set(e?.error?.message || 'Delete failed') });
  }
}


