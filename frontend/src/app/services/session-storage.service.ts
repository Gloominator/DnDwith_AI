import { Injectable } from '@angular/core';

@Injectable({
  providedIn: 'root'
})
export class SessionStorageService {

  saveItemToSessionStorage(key: string, value: any): void {
    try { if (key === 'PLAYER_CARD_ID') { console.log('[SessionStorage] SET', { key, value: String(value) }); } } catch {}
    sessionStorage.setItem(key, value);
  }

  getItemFromSessionStorage(key: string): string | null {
    const v = sessionStorage.getItem(key);
    try { if (key === 'PLAYER_CARD_ID') { console.log('[SessionStorage] GET', { key, value: String(v), length: v ? v.length : 0 }); } } catch {}
    return v;
  }

  removeItem(key: string): void {
    sessionStorage.removeItem(key);
  }
}
