package com.dndwithai.model.roll;

import lombok.AllArgsConstructor;
import lombok.Data;
import java.util.List;

@Data
@AllArgsConstructor
public class DiceRollResponse {
    private int total;
    private List<Integer> rolls;
    private String breakdown;
    private String requestId;
    private String serverTime;
}


