package com.dndwithai.model.dto;

import com.dndwithai.model.game.AdventureSummary;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class CampaignResponse {

    private Long id;

    private String sessionId;

    private String name;

    private String adventureSlug;

    private String description;

    @JsonFormat(pattern = "yyyy.MM.dd HH.mm")
    private LocalDateTime createdAt;

    @JsonFormat(pattern = "yyyy.MM.dd HH.mm")
    private LocalDateTime lastPlayed;

    private String preferences;

    private String synopsis;

    private String playerNotes;

    private String storyNotes;

    private Boolean sessionZeroCompleted;

    private Boolean onboardingCompleted;

    private AdventureSummary adventureSummary;

    private Long activePlayerCardId;

    // No user information for security
}