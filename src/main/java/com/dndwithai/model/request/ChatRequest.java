package com.dndwithai.model.request;

import com.dndwithai.model.ChatMessage;
import lombok.Data;

import java.util.List;

@Data
public class ChatRequest {
    private List<ChatMessage> messages;
    private String sessionId;
    // New optional fields for player preferences caching flow
    private Boolean preferencesUpdated;
    private String preferences;
    // Client source-of-truth snapshot for editor agent
    private String currentPlayerCard;
    // Optional adventure summary (frontend uses key "summery")
    private String summery;
}