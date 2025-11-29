package com.dndwithai.model.request;

import com.dndwithai.model.ChatMessage;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

@Data
public class ChatRequest {
    private List<ChatMessage> messages;
    private String sessionId;
    // Session 0 mode flag
    private Boolean sessionZero;
    // New optional fields for player preferences caching flow
    private Boolean preferencesUpdated;
    private String preferences;
    // New optional fields for adventure synopsis caching (narrative-only)
    private Boolean synopsisUpdated;
    private String synopsis;
    // New optional fields for player story notes (sent to AI with "Player noted:" prefix)
    private Boolean storyNotesUpdated;
    private String storyNotes;
    // Client source-of-truth snapshot for editor agent
    private String currentPlayerCard;
    // Optional adventure summary
    @JsonAlias({"summery"})
    @JsonProperty("summary")
    private String summary;
}