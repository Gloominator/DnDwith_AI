import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../environment/environment';
import { DialogModule } from 'primeng/dialog';
import { TabsModule } from 'primeng/tabs';
import { VoiceSamplesService, VoiceSampleInfo } from '../../services/voice-samples.service';

@Component({
  standalone: true,
  selector: 'app-db-admin',
  imports: [CommonModule, FormsModule, DialogModule, TabsModule],
  template: `
  <div class="page">
    <h2>DB Admin</h2>
    
    <p-tabs [value]="activeTab" (valueChange)="onTabChange($event)">
      <p-tablist>
        <p-tab value="items">Items</p-tab>
        <p-tab value="voices">Voice Samples</p-tab>
      </p-tablist>
      
      <p-tabpanels>
        <!-- Items Tab -->
        <p-tabpanel value="items">
          <div class="tab-content">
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
              <label style="display:flex; align-items:center; gap:6px">
                <input type="checkbox" [(ngModel)]="skipDeleteConfirm" (ngModelChange)="saveSkipDeletePref($event)"/>
                No delete confirm
              </label>
              <button (click)="load()">Refresh</button>
              <button (click)="addNew()">Add</button>
              <button (click)="openBulk()">Bulk Import</button>
            </div>
            <div *ngIf="success" class="success">{{success}}</div>
            <div *ngIf="error" class="error">{{error}}</div>
            <div *ngIf="bulkFailedNames.length" class="error" style="margin-top:4px">
              <div>error in:</div>
              <ul class="error-list">
                <li *ngFor="let n of bulkFailedNames">{{n}}</li>
              </ul>
            </div>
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
        </p-tabpanel>

        <!-- Voice Samples Tab -->
        <p-tabpanel value="voices">
          <div class="tab-content">
            <div class="filters">
              <button (click)="loadVoiceSamples()">Refresh</button>
            </div>
            <div *ngIf="voiceSuccess" class="success">{{voiceSuccess}}</div>
            <div *ngIf="voiceError" class="error">{{voiceError}}</div>
            
            <table class="grid voice-grid" *ngIf="voiceSamples().length">
              <thead>
                <tr>
                  <th>Voice Name</th>
                  <th>Description</th>
                  <th>Sample</th>
                  <th>Actions</th>
                </tr>
              </thead>
              <tbody>
                <tr *ngFor="let voice of voiceSamples()">
                  <td class="voice-name">{{voice.name}}</td>
                  <td class="voice-desc">{{voice.description}}</td>
                  <td class="voice-status">
                    <span *ngIf="voice.hasSample" class="has-sample">✓ Uploaded</span>
                    <span *ngIf="!voice.hasSample" class="no-sample">—</span>
                  </td>
                  <td class="voice-actions">
                    <!-- Play button -->
                    <button 
                      *ngIf="voice.hasSample"
                      (click)="togglePlayVoice(voice.name)"
                      class="action-btn play-btn"
                      [class.playing]="voiceSamplesService.isPlaying(voice.name)">
                      {{ voiceSamplesService.isPlaying(voice.name) ? '⏹' : '▶' }}
                    </button>
                    
                    <!-- Upload button -->
                    <label class="action-btn upload-btn">
                      {{ voice.hasSample ? '↻' : '↑' }}
                      <input 
                        type="file" 
                        accept="audio/wav,audio/*"
                        (change)="onFileSelected($event, voice.name)"
                        style="display:none" />
                    </label>
                    
                    <!-- Delete button -->
                    <button 
                      *ngIf="voice.hasSample"
                      (click)="deleteVoiceSample(voice.name)"
                      class="action-btn delete-btn">
                      ✕
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </p-tabpanel>
      </p-tabpanels>
    </p-tabs>
  </div>

  <p-dialog
    header="{{ jsonMode === 'add' ? 'Add Item (JSON)' : 'Edit Item (JSON)' }}"
    [(visible)]="showJsonDialog"
    [modal]="true"
    [appendTo]="'body'"
    [resizable]="true"
    [maximizable]="true"
    [style]="{ width: '70vw' }">
    <div>
      <small>Paste or edit the full item JSON. For add, object should include at least name, type, description, template, properties.</small>
      <div style="margin-top:8px">
        <textarea
          [(ngModel)]="jsonText"
          style="width:100%; height:55vh; font-family: monospace; font-size: 12px; white-space: pre;"
        ></textarea>
      </div>
      <div *ngIf="jsonError" class="error" style="margin-top:6px">{{ jsonError }}</div>
      <div style="display:flex; justify-content:flex-end; gap:8px; margin-top:10px">
        <button (click)="closeJsonDialog()">Cancel</button>
        <button (click)="saveJson()">Save</button>
      </div>
    </div>
  </p-dialog>
  `,
  styles: [`
    .page{ padding:16px }
    .tab-content { padding-top: 16px; }
    .filters{ display:flex; gap:12px; align-items:center; margin-bottom:12px }
    .grid{ width:100%; border-collapse: collapse }
    .grid th,.grid td{ border:1px solid #ddd; padding:6px }
    .error{ color:#b00 }
    .success{ color:#070 }
    .error-list{ margin:4px 0 0 16px; }
    
    /* Voice samples specific styles */
    .voice-grid .voice-name { font-weight: 600; }
    .voice-grid .voice-desc { color: #666; font-size: 0.9em; }
    .voice-grid .voice-status { text-align: center; }
    .voice-grid .has-sample { color: #070; }
    .voice-grid .no-sample { color: #999; }
    .voice-grid .voice-actions { 
      display: flex; 
      gap: 6px; 
      justify-content: center;
    }
    
    .action-btn {
      width: 32px;
      height: 32px;
      border: 1px solid #ccc;
      border-radius: 4px;
      background: #f5f5f5;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      font-size: 14px;
    }
    .action-btn:hover { background: #e5e5e5; }
    
    .play-btn { color: #070; }
    .play-btn.playing { background: #d4edda; border-color: #28a745; }
    
    .upload-btn { color: #007bff; }
    .upload-btn:hover { background: #e7f1ff; }
    
    .delete-btn { color: #dc3545; }
    .delete-btn:hover { background: #f8d7da; }
  `]
})
export class DbAdminComponent {
  private http = inject(HttpClient);
  voiceSamplesService = inject(VoiceSamplesService);
  private apiUrl = environment.apiUrl;

  // Tab state
  activeTab: string = 'items';

  // Items tab state
  items: any[] = [];
  q: string = '';
  type: string = '';
  scope: string = 'system';
  error: string = '';
  sortBy: 'name' | 'id' | '' = '';
  sortDir: 'asc' | 'desc' = 'asc';
  success: string = '';
  bulkFailedNames: string[] = [];

  showJsonDialog: boolean = false;
  jsonText: string = '';
  jsonError: string = '';
  jsonMode: 'add' | 'edit' = 'add';
  editTargetId: number | null = null;
  skipDeleteConfirm: boolean = false;

  // Voice samples tab state
  voiceSamples = this.voiceSamplesService.voiceSamples;
  voiceError: string = '';
  voiceSuccess: string = '';

  constructor(){
    try { this.skipDeleteConfirm = localStorage.getItem('db.skipDeleteConfirm') === '1'; } catch {}
    this.load();
  }

  onTabChange(tab: string | number) {
    this.activeTab = String(tab);
    if (tab === 'voices' && this.voiceSamples().length === 0) {
      this.loadVoiceSamples();
    }
  }

  // ============ Items Tab Methods ============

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
    // reset messages
    this.success = '';
    this.error = '';
    this.bulkFailedNames = [];
    let arr: any[] = this.parseBulk(raw);
    if (!arr.length) { this.error = 'Invalid JSON'; return; }
    // Normalize samples: spells use id_suggestion and flat effects; items use item_id_suggestion
    const clientSkipped: string[] = [];
    const items = arr.map(x => {
      if (!x || typeof x !== 'object') { clientSkipped.push('(Invalid JSON object)'); return null; }
      const isSpell = x.type === 'SPELL' || x.type === 'ABILITY';
      if (isSpell) {
        const mapped = {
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
        if (!mapped?.name) { clientSkipped.push('(Unnamed spell/ability)'); return null; }
        return mapped;
      } else {
        const mapped = {
          itemIdSuggestion: x.item_id_suggestion || x.id_suggestion || x.name?.toLowerCase()?.replace(/[^a-z0-9_-]/g,'_'),
          name: x.name,
          type: x.type,
          description: x.description,
          template: x.template,
          properties: x.properties || { effects: [] }
        };
        if (!mapped?.name) { clientSkipped.push('(Unnamed item)'); return null; }
        return mapped;
      }
    }).filter(Boolean);

    const scope = this.scope || 'system';
    const payload = { scope, campaignId: undefined, items } as any;
    this.http.post<any>(`${this.apiUrl}/api/db/items/bulk`, payload)
      .subscribe({ next: (res) => { 
        const created = Number(res?.created ?? 0);
        const failed = Number(res?.failed ?? 0);
        this.bulkFailedNames = [...clientSkipped];
        if (failed > 0) {
          // We cannot know which ones failed on the server; mark as unknown entries
          for (let i = 0; i < failed; i++) this.bulkFailedNames.push('Unknown (server validation)');
          this.error = `Bulk import: created ${created}, failed ${failed}`;
        } else {
          this.error = '';
        }
        const totalRequested = items.length + clientSkipped.length;
        const totalSucceeded = created;
        this.success = totalSucceeded > 0 && failed === 0 && clientSkipped.length === 0
          ? `Bulk import complete: created ${totalSucceeded}`
          : (totalSucceeded > 0 ? `Bulk import partial: created ${totalSucceeded}` : '');
        this.load();
      }, error: () => { this.error = 'Bulk import failed'; this.success = ''; } });
  }

  private parseBulk(raw: string): any[] {
    const results: any[] = [];
    const trimmed = (raw || '').trim();
    if (!trimmed) return results;
    // 1) Direct JSON (array or single object)
    try {
      const parsed = JSON.parse(trimmed);
      if (Array.isArray(parsed)) return parsed;
      if (parsed && typeof parsed === 'object') return [parsed];
    } catch {}
    // 2) Normalize Google Sheets style outer quotes ("..." with doubled quotes inside)
    let s = trimmed;
    if (s.startsWith('"') && s.endsWith('"')) s = s.slice(1, -1);
    s = s.replace(/""/g, '"');
    // 3) Brace-balanced extraction of JSON objects
    let inString = false;
    let escape = false;
    let depth = 0;
    let start = -1;
    for (let i = 0; i < s.length; i++) {
      const ch = s[i];
      if (inString) {
        if (escape) { escape = false; continue; }
        if (ch === '\\') { escape = true; continue; }
        if (ch === '"') { inString = false; continue; }
        continue;
      } else {
        if (ch === '"') { inString = true; continue; }
        if (ch === '{') {
          if (depth === 0) start = i;
          depth++;
          continue;
        }
        if (ch === '}') {
          depth--;
          if (depth === 0 && start !== -1) {
            const chunk = s.slice(start, i + 1);
            try { results.push(JSON.parse(chunk)); } catch {}
            start = -1;
          }
          continue;
        }
      }
    }
    if (results.length) return results;
    // 4) Fallback: try line-by-line JSON objects
    const lines = s.split(/\r?\n/).map(x => x.trim()).filter(Boolean);
    for (const line of lines) {
      try {
        const obj = JSON.parse(line);
        if (obj && typeof obj === 'object') results.push(obj);
      } catch {}
    }
    return results;
  }

  duplicate(it:any){
    const newSuggestion = `${it.itemIdSuggestion}_copy`;
    this.http.post<any>(`${this.apiUrl}/api/db/items/${it.id}/duplicate`, null, { params: { newSuggestionId: newSuggestion }})
      .subscribe({ next: () => this.load(), error: () => this.error = 'Duplicate failed' });
  }

  remove(it:any){
    if (!this.skipDeleteConfirm) {
      if (!confirm('Delete?')) return;
    }
    this.http.delete<any>(`${this.apiUrl}/api/db/items/${it.id}`)
      .subscribe({ next: () => this.load(), error: (e) => this.error = (e?.error?.message || 'Delete failed') });
  }

  addNew(){
    this.jsonMode = 'add';
    this.editTargetId = null;
    const skeleton = { itemIdSuggestion: '', name: '', type: this.type || 'OTHER', description: '', template: '', properties: { effects: [] } } as any;
    this.jsonText = JSON.stringify(skeleton, null, 2);
    this.jsonError = '';
    this.showJsonDialog = true;
  }

  edit(it:any){
    this.jsonMode = 'edit';
    this.editTargetId = it?.id ?? null;
    const body = { name: it.name, type: it.type, description: it.description || '', template: it.template || '', properties: it.properties || { effects: [] }, itemType: it.itemType || 'SYSTEM' };
    this.jsonText = JSON.stringify(body, null, 2);
    this.jsonError = '';
    this.showJsonDialog = true;
  }

  closeJsonDialog(){
    this.showJsonDialog = false;
    this.jsonError = '';
  }

  saveJson(){
    this.jsonError = '';
    let obj: any;
    try {
      obj = JSON.parse(this.jsonText || '{}');
    } catch (e:any) {
      this.jsonError = 'Invalid JSON';
      return;
    }
    if (!obj || typeof obj !== 'object' || Array.isArray(obj)) {
      this.jsonError = 'JSON must be a single object.';
      return;
    }
    if (this.jsonMode === 'add') {
      const scope = this.scope || 'system';
      this.http.post<any>(`${this.apiUrl}/api/db/items/${scope}`, obj)
        .subscribe({
          next: () => { this.showJsonDialog = false; this.load(); },
          error: (e) => { this.jsonError = (e?.error?.message || 'Add failed'); }
        });
    } else {
      if (!this.editTargetId) { this.jsonError = 'Missing target id'; return; }
      this.http.put<any>(`${this.apiUrl}/api/db/items/${this.editTargetId}`, obj)
        .subscribe({
          next: () => { this.showJsonDialog = false; this.load(); },
          error: (e) => { this.jsonError = (e?.error?.message || 'Update failed'); }
        });
    }
  }

  saveSkipDeletePref(on: boolean){
    try { localStorage.setItem('db.skipDeleteConfirm', on ? '1' : '0'); } catch {}
  }

  // ============ Voice Samples Tab Methods ============

  loadVoiceSamples() {
    this.voiceError = '';
    this.voiceSuccess = '';
    this.voiceSamplesService.listVoiceSamples().subscribe({
      next: () => {},
      error: () => { this.voiceError = 'Failed to load voice samples'; }
    });
  }

  togglePlayVoice(voiceName: string) {
    if (this.voiceSamplesService.isPlaying(voiceName)) {
      this.voiceSamplesService.stopPlayback();
    } else {
      this.voiceSamplesService.playSample(voiceName);
    }
  }

  onFileSelected(event: Event, voiceName: string) {
    const input = event.target as HTMLInputElement;
    if (!input.files?.length) return;

    const file = input.files[0];
    this.voiceError = '';
    this.voiceSuccess = '';

    this.voiceSamplesService.uploadVoiceSample(voiceName, file).subscribe({
      next: (res) => {
        this.voiceSuccess = `Uploaded sample for ${voiceName}`;
        this.voiceSamplesService.updateCacheForVoice(voiceName, true);
        // Clear input so same file can be re-selected
        input.value = '';
      },
      error: (err) => {
        this.voiceError = err?.error?.error || `Failed to upload sample for ${voiceName}`;
        input.value = '';
      }
    });
  }

  deleteVoiceSample(voiceName: string) {
    if (!confirm(`Delete sample for ${voiceName}?`)) return;

    this.voiceError = '';
    this.voiceSuccess = '';

    // Stop playback if this voice is playing
    if (this.voiceSamplesService.isPlaying(voiceName)) {
      this.voiceSamplesService.stopPlayback();
    }

    this.voiceSamplesService.deleteVoiceSample(voiceName).subscribe({
      next: () => {
        this.voiceSuccess = `Deleted sample for ${voiceName}`;
        this.voiceSamplesService.updateCacheForVoice(voiceName, false);
      },
      error: (err) => {
        this.voiceError = err?.error?.error || `Failed to delete sample for ${voiceName}`;
      }
    });
  }
}