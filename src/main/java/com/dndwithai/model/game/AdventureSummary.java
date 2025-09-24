package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AdventureSummary {
    // Aggregated strings (legacy + display)
    private String adventureHistory;
    private String keyRelationships;

    // v2 fields
    private Integer version; // 2
    private Integer lastSummarizedMessageIndex; // last index included in any history unit
    private List<AdventureUnit> historyUnits;
    private List<AdventureUnit> relationshipsUnits;

    public static AdventureSummary createEmptyV2() {
        AdventureSummary s = new AdventureSummary();
        s.version = 2;
        s.lastSummarizedMessageIndex = -1;
        s.historyUnits = new ArrayList<>();
        s.relationshipsUnits = new ArrayList<>();
        s.adventureHistory = "";
        s.keyRelationships = "";
        return s;
    }
}