import { HttpInterceptorFn, HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { AuthService } from '../services/auth.service';
import { catchError, switchMap, throwError } from 'rxjs';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const authService = inject(AuthService);
  
  // Skip adding token for auth endpoints
  if (req.url.includes('/auth/')) {
    return next(req);
  }

  // Add Authorization header with Bearer token
  const token = authService.getAccessToken();
  if (token) {
    req = req.clone({
      setHeaders: {
        Authorization: `Bearer ${token}`
      }
    });
  }

  // Handle the request and catch 401 errors
  return next(req).pipe(
    catchError((error: HttpErrorResponse) => {
      // Don't treat 403 on saves/upsert as auth failure (campaign may have been deleted)
      const isSavesUpsert = req.url.includes('/saves/upsert');
      const shouldRetryAuth = (error.status === 401 || (error.status === 403 && !isSavesUpsert)) && !req.url.includes('/auth/refresh');
      
      if (shouldRetryAuth) {
        console.debug('[HTTP] Auth error status', error.status, 'for', req.url, '— attempting refresh');
        // Try to refresh token
        return authService.refreshToken().pipe(
          switchMap(() => {
            // Retry the request with new token
            const newToken = authService.getAccessToken();
            const retryReq = req.clone({
              setHeaders: {
                Authorization: `Bearer ${newToken}`
              }
            });
            console.debug('[HTTP] Retrying original request after refresh:', req.url);
            return next(retryReq);
          }),
          catchError((refreshError) => {
            // Refresh failed, logout user
            console.debug('[HTTP] Refresh failed for', req.url, refreshError);
            authService.logout();
            return throwError(() => refreshError);
          })
        );
      }
      
      // For saves/upsert 403, just log and pass through (don't logout)
      if (error.status === 403 && isSavesUpsert) {
        console.warn('[HTTP] 403 on saves/upsert (campaign may be deleted), not treating as auth failure');
      }
      
      return throwError(() => error);
    })
  );
};
