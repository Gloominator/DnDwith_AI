import { Routes } from '@angular/router';
import { RouteNames } from './shared/const/route-names';

export const routes: Routes = [
  {
    path: '',
    redirectTo: RouteNames.startJourney,
    pathMatch: 'full'
  },
  {
    path: RouteNames.startJourney,
    loadComponent: () => import('./components/start-journey/start-journey.component')
      .then(m => m.StartJourneyComponent)
  },
  {
    path: RouteNames.campaign,
    loadComponent: () => import('./components/dnd-chat/dnd-chat.component')
      .then(m => m.DndChatComponent)
  },
  {
    path: RouteNames.sessionZeroQuiz,
    loadComponent: () => import('./components/session-zero-quiz/session-zero-quiz.component')
      .then(m => m.SessionZeroQuizComponent)
  },
  {
    path: RouteNames.sessionZeroChat,
    loadComponent: () => import('./components/dnd-chat/dnd-chat.component')
      .then(m => m.DndChatComponent)
  },
  {
    path: RouteNames.selectCharacter,
    loadComponent: () => import('./components/select-character/select-character.component')
      .then(m => m.SelectCharacterComponent)
  },
  { path: '**', redirectTo: RouteNames.startJourney }
];
