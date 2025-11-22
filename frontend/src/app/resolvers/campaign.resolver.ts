import { inject } from '@angular/core';
import { Router, ResolveFn } from '@angular/router';
import { MessageService } from 'primeng/api';
import { EMPTY, of } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { SavedGamesService } from '../services/saved-games.service';
import { SessionStorageService } from '../services/session-storage.service';
import { sessionStorageKeys } from '../shared/const/session-storage-keys';
import { RouteNames } from '../shared/const/route-names';

export interface CampaignResolverData {
  mode: 'load' | 'create';
  campaignId: string | null;
  data: any;
}

export const campaignResolver: ResolveFn<CampaignResolverData> = (route) => {
  const campaignId = route.paramMap.get('campaignId');
  const savedGames = inject(SavedGamesService);
  const session = inject(SessionStorageService);
  const router = inject(Router);
  const messageService = inject(MessageService);

  if (!campaignId || campaignId === 'new') {
    return of({
      mode: 'create',
      campaignId: null,
      data: null
    });
  }

  return savedGames.read(campaignId).pipe(
    map((save) => {
      try {
        savedGames.syncFromRoute(save?.id ? String(save.id) : null, save?.sessionId ? String(save.sessionId) : null);
        if (typeof save?.adventureSlug === 'string') {
          session.saveItemToSessionStorage(sessionStorageKeys.ADVENTURE_SLUG, save.adventureSlug);
        }
      } catch (err) {
        console.warn('[CampaignResolver] Failed to sync session storage', err);
      }
      const routePath = route.routeConfig?.path || '';
      if (routePath.startsWith(RouteNames.campaign)) {
        messageService.add({ severity: 'success', summary: 'Campaign loaded', life: 1500 });
      }

      return {
        mode: 'load' as const,
        campaignId: String(save?.id ?? campaignId),
        data: save
      };
    }),
    catchError((err) => {
      const msg = err?.status === 403
        ? 'That campaign belongs to another account'
        : err?.status === 404
          ? 'Campaign not found or was deleted'
          : 'Failed to load campaign';
      messageService.add({ severity: 'error', summary: msg });
      router.navigate(['/start-journey']);
      return EMPTY;
    })
  );
};

