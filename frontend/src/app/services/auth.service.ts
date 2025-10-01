import { Injectable, inject, signal, WritableSignal } from '@angular/core';
import { HttpClient, HttpBackend } from '@angular/common/http';
import { Observable, BehaviorSubject, throwError, of } from 'rxjs';
import { tap, catchError, map } from 'rxjs/operators';
import { environment } from '../../environment/environment';
import { Router } from '@angular/router';

export interface AuthResponse {
  accessToken: string;
  refreshToken: string;
  username: string;
  userId: number;
}

export interface LoginRequest {
  username: string;
  password: string;
}

export interface User {
  username: string;
  userId: number;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private httpBackend = inject(HttpBackend);
  private router = inject(Router);
  private apiUrl = environment.apiUrl;
  private authHttp!: HttpClient; // raw client bypassing interceptors for auth endpoints

  private readonly ACCESS_TOKEN_KEY = 'access_token';
  private readonly REFRESH_TOKEN_KEY = 'refresh_token';
  private readonly USER_KEY = 'current_user';

  private currentUserSubject = new BehaviorSubject<User | null>(this.getUserFromStorage());
  public currentUser$ = this.currentUserSubject.asObservable();

  private isAuthenticatedSignal: WritableSignal<boolean> = signal(this.hasValidToken());

  constructor() {
    // Create raw HttpClient that bypasses interceptors to avoid DI cycles in interceptors
    this.authHttp = new HttpClient(this.httpBackend);
    // Attempt silent refresh on init if access token is invalid but a refresh token exists
    const token = this.getAccessToken();
    if (token && !this.isTokenValid(token) && this.getRefreshToken()) {
      try {
        console.debug('[Auth] Init: access expired, attempting silent refresh');
        this.refreshToken().subscribe({ next: () => console.debug('[Auth] Init: silent refresh success'), error: (e) => console.debug('[Auth] Init: silent refresh failed', e) });
      } catch {}
    }
  }

  login(username: string, password: string): Observable<AuthResponse> {
    console.debug('[Auth] Login request');
    return this.authHttp.post<AuthResponse>(`${this.apiUrl}/auth/login`, { username, password })
      .pipe(
        tap(response => this.handleAuthResponse(response)),
        catchError(error => {
          console.error('Login failed:', error);
          return throwError(() => error);
        })
      );
  }

  refreshToken(): Observable<AuthResponse> {
    const refreshToken = this.getRefreshToken();
    if (!refreshToken) {
      return throwError(() => new Error('No refresh token available'));
    }

    console.debug('[Auth] Refresh request started');
    return this.authHttp.post<AuthResponse>(`${this.apiUrl}/auth/refresh`, { refreshToken })
      .pipe(
        tap(response => {
          console.debug('[Auth] Refresh success, updating tokens');
          this.handleAuthResponse(response);
        }),
        catchError(error => {
          console.error('Token refresh failed:', error);
          this.logout();
          return throwError(() => error);
        })
      );
  }

  // Ensures a valid access token is available, attempting a silent refresh if needed
  ensureValidAccessToken(): Observable<boolean> {
    const token = this.getAccessToken();
    if (token && this.isTokenValid(token)) {
      console.debug('[Auth] ensureValidAccessToken: access token valid');
      return of(true);
    }
    const refresh = this.getRefreshToken();
    if (refresh) {
      console.debug('[Auth] ensureValidAccessToken: access invalid, trying refresh');
      return this.refreshToken().pipe(
        map(() => true),
        catchError(() => of(false))
      );
    }
    console.debug('[Auth] ensureValidAccessToken: no refresh token present');
    return of(false);
  }

  logout(): void {
    // Clear tokens and user info
    localStorage.removeItem(this.ACCESS_TOKEN_KEY);
    localStorage.removeItem(this.REFRESH_TOKEN_KEY);
    localStorage.removeItem(this.USER_KEY);
    
    // Clear saved games data (legacy)
    localStorage.removeItem('SAVED_GAMES');
    sessionStorage.clear();
    
    this.currentUserSubject.next(null);
    this.isAuthenticatedSignal.set(false);
    
    // Redirect to login
    this.router.navigate(['/login']);
  }

  getAccessToken(): string | null {
    return localStorage.getItem(this.ACCESS_TOKEN_KEY);
  }

  getRefreshToken(): string | null {
    return localStorage.getItem(this.REFRESH_TOKEN_KEY);
  }

  getCurrentUser(): User | null {
    return this.currentUserSubject.value;
  }

  isAuthenticated(): boolean {
    return this.isAuthenticatedSignal();
  }

  private handleAuthResponse(response: AuthResponse): void {
    // Store tokens
    localStorage.setItem(this.ACCESS_TOKEN_KEY, response.accessToken);
    localStorage.setItem(this.REFRESH_TOKEN_KEY, response.refreshToken);
    
    // Store user info
    const user: User = {
      username: response.username,
      userId: response.userId
    };
    localStorage.setItem(this.USER_KEY, JSON.stringify(user));
    
    this.currentUserSubject.next(user);
    this.isAuthenticatedSignal.set(true);
    console.debug('[Auth] Tokens and user stored; auth state set to true');
  }

  private getUserFromStorage(): User | null {
    const userJson = localStorage.getItem(this.USER_KEY);
    if (!userJson) return null;
    
    try {
      return JSON.parse(userJson);
    } catch {
      return null;
    }
  }

  private hasValidToken(): boolean {
    const token = this.getAccessToken();
    if (!token) return false;
    return this.isTokenValid(token);
  }

  private isTokenValid(token: string): boolean {
    try {
      const payload = this.decodeToken(token);
      const exp = payload.exp;
      if (!exp) return false;
      
      // Check if token is expired (with 30 second buffer)
      const now = Math.floor(Date.now() / 1000);
      return exp > (now + 30);
    } catch {
      return false;
    }
  }

  private decodeToken(token: string): any {
    try {
      const base64Url = token.split('.')[1];
      const base64 = base64Url.replace(/-/g, '+').replace(/_/g, '/');
      const jsonPayload = decodeURIComponent(
        atob(base64)
          .split('')
          .map(c => '%' + ('00' + c.charCodeAt(0).toString(16)).slice(-2))
          .join('')
      );
      return JSON.parse(jsonPayload);
    } catch (error) {
      throw new Error('Invalid token');
    }
  }
}
