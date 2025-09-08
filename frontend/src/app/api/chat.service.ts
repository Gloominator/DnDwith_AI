import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, throwError } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { environment } from '../../environment/environment';
import { SessionStorageService } from '../services/session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';

export interface ChatMessage {
  role: string;
  content: string;
  hero?: any;
  id?: string;
  isEditing?: boolean;
}

@Injectable({
  providedIn: 'root',
})
export class ChatService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;
  private sessionService = inject(SessionStorageService);

  sendMessage(messages: ChatMessage[], options?: { preferencesUpdated?: boolean; preferences?: string }): Observable<ChatMessage> {
    const body: any = {
      messages,
      sessionId: this.sessionService.getItemFromSessionStorage(sessionStorageKeys.SESSION_ID)
    };
    if (options?.preferencesUpdated === true) {
      body.preferencesUpdated = true;
      body.preferences = options.preferences ?? '';
    }
    return this.http.post<ChatMessage>(`${this.apiUrl}/chat`, body).pipe(
      map(response => {
        if (!response.role) {
          return { ...response, role: 'assistant' };
        }
        return response;
      }),
      catchError(this.handleError)
    );
  }

  getSummarize(messages: ChatMessage[]): Observable<ChatMessage> {
    return this.http.post<ChatMessage>(`${this.apiUrl}/summarize`, { messages }).pipe(
      map(response => {
        if (!response.role) {
          return { ...response, role: 'assistant' };
        }
        return response;
      }),
      catchError(this.handleError)
    );
  }

  private handleError(error: HttpErrorResponse) {
    let errorMessage = 'An unknown error occurred!';
    if (error.error instanceof ErrorEvent) {
      errorMessage = `Error: ${error.error.message}`;
    } else {
      errorMessage = `Error Code: ${error.status}\nMessage: ${error.error?.error || error.message}`;
    }
    console.error(errorMessage);
    return throwError(() => ({ role: 'assistant', content: `Sorry, an error occurred: ${errorMessage}` } as ChatMessage));
  }
}
