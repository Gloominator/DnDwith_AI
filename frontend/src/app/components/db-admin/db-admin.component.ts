import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../environment/environment';

@Component({
  standalone: true,
  selector: 'app-db-admin',
  imports: [CommonModule, FormsModule],
  template: `
  <div class="page">
    <h2>DB Admin</h2>
    <div class="filters">
      <label>Scope:
        <select [(ngModel)]="scope" (ngModelChange)="load()">
          <option value="system">System</option>
          <option value="campaign">Campaign</option>
        </select>
      </label>
      <label>Type:
        <input [(ngModel)]="type" (ngModelChange)="load()" placeholder="WEAPON|ARMOR|SPELL|ABILITY" />
      </label>
      <label>Search:
        <input [(ngModel)]="q" (ngModelChange)="load()" placeholder="Search by name" />
      </label>
      <button (click)="load()">Refresh</button>
      <button (click)="addNew()">Add</button>
      <button (click)="openBulk()">Bulk Import</button>
    </div>
    <div *ngIf="error" class="error">{{error}}</div>
    <table class="grid" *ngIf="items.length">
      <thead>
        <tr>
          <th (click)="sort('name')" style="cursor:pointer">Name <span *ngIf="sortBy==='name'">{{ sortDir==='asc' ? '▲' : '▼' }}</span></th>
          <th (click)="sort('id')" style="cursor:pointer">DB ID <span *ngIf="sortBy==='id'">{{ sortDir==='asc' ? '▲' : '▼' }}</span></th>
          <th>Suggestion</th>
          <th>Type</th>
          <th>Actions</th>
        </tr>
      </thead>
      <tbody>
        <tr *ngFor="let it of items">
          <td>{{it.name}}</td>
          <td>{{it.id}}</td>
          <td>{{it.itemIdSuggestion}}</td>
          <td>{{it.type}}</td>
          <td>
            <button (click)="edit(it)">Edit</button>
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

  items: any[] = [];
  q: string = '';
  type: string = '';
  scope: string = 'system';
  error: string = '';
  sortBy: 'name' | 'id' | '' = '';
  sortDir: 'asc' | 'desc' = 'asc';

  constructor(){ this.load(); }

  load(){
    const params: any = {};
    if (this.q) params.q = this.q;
    if (this.type) params.type = this.type;
    if (this.scope) params.scope = this.scope;
    this.http.get<any>(`${this.apiUrl}/api/db/items`, { params }).subscribe({
      next: (res) => { this.items = res?.items || []; this.applySort(); this.error = ''; },
      error: () => { this.error = 'Failed to load items'; }
    });
  }

  sort(field: 'name' | 'id'){
    if (this.sortBy === field) {
      this.sortDir = this.sortDir === 'asc' ? 'desc' : 'asc';
    } else {
      this.sortBy = field;
      this.sortDir = 'asc';
    }
    this.applySort();
  }

  private applySort(){
    if (!this.sortBy) return;
    const dir = this.sortDir === 'asc' ? 1 : -1;
    const key = this.sortBy;
    this.items = [...this.items].sort((a,b) => {
      const av = a?.[key];
      const bv = b?.[key];
      if (key === 'name') {
        return String(av || '').localeCompare(String(bv || '')) * dir;
      }
      const an = Number(av) || 0;
      const bn = Number(bv) || 0;
      return (an - bn) * dir;
    });
  }

  openBulk(){
    const raw = prompt('Paste items/spells (raw JSON or Google Sheets-quoted objects, multiple allowed):');
    if (!raw) return;
    let arr: any[] = this.parseBulk(raw);
    if (!arr.length) { this.error = 'Invalid JSON'; return; }
    // Normalize samples: spells use id_suggestion and flat effects; items use item_id_suggestion
    const items = arr.map(x => {
      if (!x || typeof x !== 'object') return null;
      const isSpell = x.type === 'SPELL' || x.type === 'ABILITY';
      if (isSpell) {
        return {
          itemIdSuggestion: x.id_suggestion || x.item_id_suggestion || x.name?.toLowerCase()?.replace(/[^a-z0-9_-]/g,'_'),
          name: x.name,
          type: x.type,
          description: x.description,
          template: x.template,
          properties: {
            level: x.level,
            isPassive: x.isPassive,
            castType: x.castType,
            effects: x.effects || (x.properties?.effects || []),
            tags: Array.isArray(x?.tags) ? x.tags : (Array.isArray(x?.properties?.tags) ? x.properties.tags : [])
          }
        };
      } else {
        return {
          itemIdSuggestion: x.item_id_suggestion || x.id_suggestion || x.name?.toLowerCase()?.replace(/[^a-z0-9_-]/g,'_'),
          name: x.name,
          type: x.type,
          description: x.description,
          template: x.template,
          properties: x.properties || { effects: [] }
        };
      }
    }).filter(Boolean);

    const scope = this.scope || 'system';
    const payload = { scope, campaignId: undefined, items } as any;
    this.http.post<any>(`${this.apiUrl}/api/db/items/bulk`, payload)
      .subscribe({ next: () => this.load(), error: () => this.error = 'Bulk import failed' });
  }

  private parseBulk(raw: string): any[] {
    const out: any[] = [];
    const trimmed = (raw || '').trim();
    if (!trimmed) return out;
    // 1) Try direct JSON first
    try {
      const parsed = JSON.parse(trimmed);
      if (Array.isArray(parsed)) return parsed;
      if (parsed && typeof parsed === 'object') return [parsed];
    } catch {}
    // 2) Extract Google Sheets style: each object is quoted, inner quotes doubled
    try {
      const re = /"\s*(\{[\s\S]*?\})\s*"/g; // matches "{ ... }"
      let m: RegExpExecArray | null;
      while ((m = re.exec(trimmed)) !== null) {
        const inner = m[1].replace(/""/g, '"');
        try { out.push(JSON.parse(inner)); } catch {}
      }
      if (out.length) return out;
    } catch {}
    // 3) One big quoted blob containing multiple objects: remove outer quotes, unescape, then split at "}\s*\n*\s*\"\{"
    try {
      let s = trimmed;
      if (s.startsWith('"') && s.endsWith('"')) s = s.slice(1, -1);
      s = s.replace(/""/g, '"');
      // insert commas between end/start of objects when separated by quotes or newlines
      s = s.replace(/}"\s*\n*\s*"\{/g, '},{');
      // also handle objects back-to-back without quotes: }{ -> },{
      s = s.replace(/}\s*{\s*/g, '},{');
      const maybeArray = s.trim().startsWith('[') ? s : `[${s}]`;
      const parsed = JSON.parse(maybeArray);
      if (Array.isArray(parsed)) return parsed;
    } catch {}
    return out;
  }

  duplicate(it:any){
    const newSuggestion = `${it.itemIdSuggestion}_copy`;
    this.http.post<any>(`${this.apiUrl}/api/db/items/${it.id}/duplicate`, null, { params: { newSuggestionId: newSuggestion }})
      .subscribe({ next: () => this.load(), error: () => this.error = 'Duplicate failed' });
  }

  remove(it:any){
    if (!confirm('Delete?')) return;
    this.http.delete<any>(`${this.apiUrl}/api/db/items/${it.id}`)
      .subscribe({ next: () => this.load(), error: (e) => this.error = (e?.error?.message || 'Delete failed') });
  }

  addNew(){
    // Minimal prompt-driven add (system scope by default)
    const name = prompt('Name:'); if (!name) return;
    const suggestion = prompt('Suggestion ID:'); if (!suggestion) return;
    const type = prompt('Type (e.g., WEAPON|ARMOR|SPELL|ABILITY):') || 'OTHER';
    const body = { itemIdSuggestion: suggestion, name, type, description: '', template: '', properties: { effects: [] }};
    this.http.post<any>(`${this.apiUrl}/api/db/items/system`, body)
      .subscribe({ next: () => this.load(), error: () => this.error = 'Add failed' });
  }

  edit(it:any){
    const name = prompt('Name:', it.name) ?? it.name;
    const type = prompt('Type:', it.type) ?? it.type;
    const description = prompt('Description:', it.description || '') ?? it.description;
    const template = prompt('Template:', it.template || '') ?? it.template;
    const itemType = it.itemType || 'SYSTEM';
    const propertiesStr = prompt('Properties JSON (effects, tags etc):', JSON.stringify(it.properties || { effects: [], tags: [] })) || JSON.stringify(it.properties || { effects: [], tags: [] });
    let properties: any = it.properties || { effects: [] };
    try { properties = JSON.parse(propertiesStr); } catch {}
    const body = { name, type, description, template, properties, itemType };
    this.http.put<any>(`${this.apiUrl}/api/db/items/${it.id}`, body)
      .subscribe({ next: () => this.load(), error: () => this.error = 'Update failed' });
  }
}


