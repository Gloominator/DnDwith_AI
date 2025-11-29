package com.dndwithai.model.save;

import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.game.AdventureSummary;
import com.dndwithai.model.game.AdventureSummaryLenientDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import lombok.Data;

import java.util.List;

@Data
public class SaveData {
    private String id;                // campaign ID (database ID)
    private String sessionId;         // frontend session identifier
    private String name;              // display name (e.g., "Wizard of Oz — Tin Woodman — 2025-09-19")
    private String adventureSlug;     // e.g., "Wizard of Oz"
    private long createdAt;           // epoch millis
    private long lastPlayed;          // epoch millis

    // Snapshots (copy per save)
    private String preferences;       // player preferences text
    private String synopsis;          // adventure synopsis text
    private String playerCardJson;    // JSON string (player card)
    private String playerNotes;       // personal notes (not shown to DM)
    private String storyNotes;        // story notes for DM (sent to AI context)

    // Accept legacy string or object; always expose as object in new format
    @JsonDeserialize(using = AdventureSummaryLenientDeserializer.class)
    private AdventureSummary adventureSummary;

    // Message history (full)
    private List<ChatMessage> messages;
}


