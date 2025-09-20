package com.dndwithai.model.save;

import com.dndwithai.model.ChatMessage;
import lombok.Data;

import java.util.List;

@Data
public class SaveData {
    private String id;                // chatId / saveId (UUID)
    private String name;              // display name (e.g., "Wizard of Oz — Tin Woodman — 2025-09-19")
    private String adventureSlug;     // e.g., "Wizard of Oz"
    private long createdAt;           // epoch millis
    private long lastPlayed;          // epoch millis

    // Snapshots (copy per save)
    private String preferences;       // player preferences text
    private String synopsis;          // adventure synopsis text
    private String playerCardJson;    // JSON string (player card)
    private String adventureSummary;  // JSON string of summary object

    // Message history (full)
    private List<ChatMessage> messages;
}


