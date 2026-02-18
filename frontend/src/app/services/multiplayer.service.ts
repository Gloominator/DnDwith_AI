import { Injectable, inject, signal, WritableSignal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, catchError, of, tap } from 'rxjs';
import { environment } from '../../environment/environment';

export interface MultiplayerGame {
  gameId: number;
  name: string;
  hostName: string;
  adventureSlug?: string;
  playerCount: number;
  maxPlayers: number;
  hasPassword: boolean;
}

export interface MultiplayerGameDetails extends MultiplayerGame {
  players: MultiplayerPlayer[];
  synopsis?: string;
}

export interface MultiplayerPlayer {
  odPlayerId: number;
  userId: number;
  playerName: string;
  characterName?: string;
  isHost: boolean;
  isReady: boolean;
  status: 'CONNECTED' | 'DISCONNECTED' | 'LEFT';
}

export interface MultiplayerCharacter {
  id: number;
  name: string;
  race?: string;
  class?: string;
  background?: string;
  level: number;
  lastPlayedGameId?: number;
  lastPlayedAt?: string;
}

export interface JoinGameResult {
  success: boolean;
  participantId: number;
  gameState: {
    gameId: number;
    synopsis: string;
    preferences: string;
  };
}

export interface GameState {
  players: MultiplayerPlayer[];
  hostConnected: boolean;
}

/**
 * Service for managing multiplayer games and the character library.
 */
@Injectable({
  providedIn: 'root'
})
export class MultiplayerService {
  private http = inject(HttpClient);
  private apiUrl = environment.apiUrl;

  // State signals for reactive updates
  private _currentGame: WritableSignal<MultiplayerGameDetails | null> = signal(null);
  private _myCharacters: WritableSignal<MultiplayerCharacter[]> = signal([]);
  private _joinableGames: WritableSignal<MultiplayerGame[]> = signal([]);

  // Public readonly signals
  readonly currentGame = this._currentGame.asReadonly();
  readonly myCharacters = this._myCharacters.asReadonly();
  readonly joinableGames = this._joinableGames.asReadonly();

  // ==================== GAME MANAGEMENT ====================

  /**
   * Open a campaign for multiplayer play.
   */
  openForMultiplayer(gameId: number, multiplayerName: string, password?: string): Observable<any> {
    return this.http.post(`${this.apiUrl}/multiplayer/open`, {
      gameId,
      multiplayerName,
      password
    });
  }

  /**
   * Close a campaign for multiplayer.
   */
  closeMultiplayer(gameId: number): Observable<any> {
    return this.http.post(`${this.apiUrl}/multiplayer/close`, { gameId });
  }

  /**
   * List joinable multiplayer games.
   */
  listJoinableGames(search?: string): Observable<MultiplayerGame[]> {
    const params = search ? { search } : {};
    return this.http.get<MultiplayerGame[]>(`${this.apiUrl}/multiplayer/games`, { params }).pipe(
      tap(games => this._joinableGames.set(games)),
      catchError(err => {
        console.error('[Multiplayer] Failed to list games:', err);
        return of([]);
      })
    );
  }

  /**
   * Refresh the joinable games list.
   */
  refreshJoinableGames(): void {
    this.listJoinableGames().subscribe();
  }

  /**
   * Get game details for join screen.
   */
  getGameDetails(gameId: number): Observable<MultiplayerGameDetails> {
    return this.http.get<MultiplayerGameDetails>(`${this.apiUrl}/multiplayer/game/${gameId}`).pipe(
      tap(game => this._currentGame.set(game))
    );
  }

  // ==================== JOIN / LEAVE ====================

  /**
   * Join a multiplayer game.
   */
  joinGame(gameId: number, characterId: number, password?: string): Observable<JoinGameResult> {
    return this.http.post<JoinGameResult>(`${this.apiUrl}/multiplayer/join`, {
      gameId,
      characterId,
      password
    });
  }

  /**
   * Leave a multiplayer game.
   */
  leaveGame(gameId: number): Observable<any> {
    return this.http.post(`${this.apiUrl}/multiplayer/leave`, { gameId }).pipe(
      tap(() => this._currentGame.set(null))
    );
  }

  /**
   * Kick a player from a game (host only).
   */
  kickPlayer(gameId: number, userId: number): Observable<any> {
    return this.http.post(`${this.apiUrl}/multiplayer/kick`, { gameId, userId });
  }

  // ==================== GAME STATE ====================

  /**
   * Get current game state (for reconnection sync).
   */
  getGameState(gameId: number): Observable<GameState> {
    return this.http.get<GameState>(`${this.apiUrl}/multiplayer/state/${gameId}`);
  }

  /**
   * Set ready status.
   */
  setReady(gameId: number, ready: boolean): Observable<{ success: boolean; allReady: boolean }> {
    return this.http.post<{ success: boolean; allReady: boolean }>(
      `${this.apiUrl}/multiplayer/ready`,
      { gameId, ready }
    );
  }

  // ==================== CHARACTER LIBRARY ====================

  /**
   * List all multiplayer characters for the current user.
   */
  listMyCharacters(): Observable<MultiplayerCharacter[]> {
    return this.http.get<MultiplayerCharacter[]>(`${this.apiUrl}/characters/multiplayer`).pipe(
      tap(chars => this._myCharacters.set(chars)),
      catchError(err => {
        console.error('[Multiplayer] Failed to list characters:', err);
        return of([]);
      })
    );
  }

  /**
   * Refresh the character list.
   */
  refreshMyCharacters(): void {
    this.listMyCharacters().subscribe();
  }

  /**
   * Get a specific multiplayer character.
   */
  getCharacter(id: number): Observable<MultiplayerCharacter> {
    return this.http.get<MultiplayerCharacter>(`${this.apiUrl}/characters/multiplayer/${id}`);
  }

  /**
   * Save a new multiplayer character.
   */
  createCharacter(character: Partial<MultiplayerCharacter> | { playerCardJson: string }): Observable<any> {
    return this.http.post(`${this.apiUrl}/characters/multiplayer`, character).pipe(
      tap(() => this.refreshMyCharacters())
    );
  }

  /**
   * Update a multiplayer character.
   */
  updateCharacter(id: number, character: Partial<MultiplayerCharacter> | { playerCardJson: string }): Observable<any> {
    return this.http.put(`${this.apiUrl}/characters/multiplayer/${id}`, character).pipe(
      tap(() => this.refreshMyCharacters())
    );
  }

  /**
   * Delete a multiplayer character.
   */
  deleteCharacter(id: number): Observable<any> {
    return this.http.delete(`${this.apiUrl}/characters/multiplayer/${id}`).pipe(
      tap(() => this.refreshMyCharacters())
    );
  }

  /**
   * Copy a campaign character to the multiplayer library.
   */
  copyCharacterToLibrary(sourceCharacterId: number): Observable<any> {
    return this.http.post(`${this.apiUrl}/characters/multiplayer/copy`, { sourceCharacterId }).pipe(
      tap(() => this.refreshMyCharacters())
    );
  }

  /**
   * Update the current user's multiplayer character in a game (guest auto-save path).
   */
  updateMyCharacterInGame(gameId: number, playerCardJson: string): Observable<{ success: boolean; playerCardId?: number }> {
    return this.http.patch<{ success: boolean; playerCardId?: number }>(
      `${this.apiUrl}/multiplayer/game/${gameId}/my-character`,
      { playerCardJson }
    );
  }

  // ==================== STATE MANAGEMENT ====================

  /**
   * Clear current game state (on leave/disconnect).
   */
  clearCurrentGame(): void {
    this._currentGame.set(null);
  }
}
