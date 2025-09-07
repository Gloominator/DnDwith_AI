package com.dndwithai.model.game;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AdventureSummary {
    private String adventureHistory;
    private String keyRelationships;
    private String importantDecisions;
}