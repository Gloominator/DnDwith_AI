package com.dndwithai.model.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CampaignCreateRequest {

    private String sessionId; // Optional - will be generated if not provided

    @NotBlank(message = "Campaign name is required")
    private String name;

    private String adventureSlug;

    private String description;

    private String preferences;

    private String synopsis;
}