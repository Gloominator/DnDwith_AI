package com.dndwithai.model.multiplayer;

import java.util.List;

/**
 * DTO for parsing the multiplayer narrative agent's response.
 * The agent returns a message for all players and individual edit requests per player.
 */
public record MultiplayerNarrativeResponse(
        String message,
        List<PlayerEditRequest> editRequests
) {
    
    /**
     * An edit request for a specific player.
     */
    public record PlayerEditRequest(
            String playerId,      // Participant ID as string
            String editRequest    // Natural language edit instructions
    ) {
        /**
         * Parse playerId as Long.
         * @return The participant ID as Long, or null if parsing fails
         */
        public Long getParticipantId() {
            if (playerId == null || playerId.isBlank()) {
                return null;
            }
            try {
                return Long.parseLong(playerId.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        
        /**
         * Check if this edit request has actual content.
         */
        public boolean hasEditContent() {
            return editRequest != null 
                    && !editRequest.isBlank() 
                    && !"none".equalsIgnoreCase(editRequest.trim());
        }
    }
    
    /**
     * Create an empty response (for error cases).
     */
    public static MultiplayerNarrativeResponse empty(String errorMessage) {
        return new MultiplayerNarrativeResponse(errorMessage, List.of());
    }
}
