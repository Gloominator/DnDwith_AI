package com.dndwithai.model.multiplayer;

/**
 * Status of a player's participation in a multiplayer game.
 */
public enum ParticipantStatus {
    /**
     * Player is currently connected to the game.
     */
    CONNECTED,
    
    /**
     * Player was in the game but lost connection (can rejoin).
     */
    DISCONNECTED,
    
    /**
     * Player voluntarily left the game.
     */
    LEFT
}
