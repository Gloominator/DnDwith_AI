import { Routes } from '@angular/router';
import { RouteNames } from './shared/const/route-names';
import { authGuard } from './guards/auth.guard';
import { campaignResolver } from './resolvers/campaign.resolver';

export const routes: Routes = [
  {
    path: '',
    redirectTo: RouteNames.startJourney,
    pathMatch: 'full'
  },
  {
    path: 'login',
    loadComponent: () => import('./components/login/login.component')
      .then(m => m.LoginComponent)
  },
  {
    path: `${RouteNames.campaign}/:campaignId`,
    loadComponent: () => import('./components/dnd-chat/dnd-chat.component')
      .then(m => m.DndChatComponent),
    canActivate: [authGuard],
    resolve: { campaign: campaignResolver }
  },
  {
    path: RouteNames.startJourney,
    loadComponent: () => import('./components/start-journey/start-journey.component')
      .then(m => m.StartJourneyComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.campaign,
    loadComponent: () => import('./components/dnd-chat/dnd-chat.component')
      .then(m => m.DndChatComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.sessionZeroQuiz,
    loadComponent: () => import('./components/session-zero-quiz/session-zero-quiz.component')
      .then(m => m.SessionZeroQuizComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.sessionZeroChat,
    loadComponent: () => import('./components/dnd-chat/dnd-chat.component')
      .then(m => m.DndChatComponent),
    canActivate: [authGuard]
  },
  {
    path: 'session-zero/play/:campaignId',
    loadComponent: () => import('./components/dnd-chat/dnd-chat.component')
      .then(m => m.DndChatComponent),
    canActivate: [authGuard],
    resolve: { campaign: campaignResolver }
  },
  {
    path: RouteNames.selectCharacter,
    loadComponent: () => import('./components/select-character/select-character.component')
      .then(m => m.SelectCharacterComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.newCharacter,
    loadComponent: () => import('./components/dnd-chat/dnd-chat.component')
      .then(m => m.DndChatComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.errorLogs,
    loadComponent: () => import('./components/error-logs/error-logs.component')
      .then(m => m.ErrorLogsComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.db,
    loadComponent: () => import('./components/db-admin/db-admin.component')
      .then(m => m.DbAdminComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.logging,
    loadComponent: () => import('./components/logging-admin/logging-admin.component')
      .then(m => m.LoggingAdminComponent),
    canActivate: [authGuard]
  },
  {
    path: `${RouteNames.logging}/:username`,
    loadComponent: () => import('./components/logging-admin/logging-user-logs.component')
      .then(m => m.LoggingUserLogsComponent),
    canActivate: [authGuard]
  },
  {
    path: 'ui-kit',
    loadComponent: () => import('./ui-kit/showcase/ui-kit-showcase.component')
      .then(m => m.UiKitShowcaseComponent),
    children: [
      {
        path: '',
        redirectTo: 'colors',
        pathMatch: 'full'
      },
      {
        path: 'colors',
        loadComponent: () => import('./ui-kit/showcase/pages/colors/colors-page.component')
          .then(m => m.ColorsPageComponent)
      },
      {
        path: 'inputs',
        loadComponent: () => import('./ui-kit/showcase/pages/inputs/inputs.component')
          .then(m => m.InputsComponent)
      },
      {
        path: 'layout',
        loadComponent: () => import('./ui-kit/showcase/pages/layout/layout.component')
          .then(m => m.LayoutComponent)
      },
      {
        path: 'buttons',
        loadComponent: () => import('./ui-kit/showcase/pages/buttons/buttons.component')
          .then(m => m.ButtonsComponent)
      }
    ]
  },
  {
    path: 'ui-kit-demo',
    children: [
      {
        path: 'layout',
        loadComponent: () => import('./ui-kit/showcase/demo/layout-demo/layout-demo.component')
          .then(m => m.LayoutDemoComponent)
      }
    ]
  },
  {
    path: RouteNames.createScript,  
    loadComponent: () => import('./components/script-creator-quiz/script-creator-quiz.component')
      .then(m => m.ScriptCreatorQuizComponent),
    canActivate: [authGuard]
  },
  // Multiplayer routes
  {
    path: RouteNames.joinGame,
    loadComponent: () => import('./components/multiplayer/join-game/join-game.component')
      .then(m => m.JoinGameComponent),
    canActivate: [authGuard]
  },
  {
    path: RouteNames.myCharacters,
    loadComponent: () => import('./components/multiplayer/my-characters/my-characters.component')
      .then(m => m.MyCharactersComponent),
    canActivate: [authGuard]
  },
  {
    path: `${RouteNames.joinGameWithId}/:gameId`,
    loadComponent: () => import('./components/multiplayer/character-select-multiplayer/character-select-multiplayer.component')
      .then(m => m.CharacterSelectMultiplayerComponent),
    canActivate: [authGuard]
  },
  // Multiplayer guest Session 0 route
  {
    path: `${RouteNames.multiplayerSession0}/:gameId/:participantId/session-zero`,
    loadComponent: () => import('./components/multiplayer/guest-session-zero/guest-session-zero.component')
      .then(m => m.GuestSessionZeroComponent),
    canActivate: [authGuard]
  },
  { path: '**', redirectTo: RouteNames.startJourney }
];
