package com.dndwithai.model.game;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SummaryResponse {
    private AdventureSummary summery; // Note: "summery" not "summary" - matches frontend expectation
}