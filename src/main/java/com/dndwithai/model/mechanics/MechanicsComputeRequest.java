package com.dndwithai.model.mechanics;

import lombok.Data;

import java.util.Map;

@Data
public class MechanicsComputeRequest {
    private Integer level;
    private Map<String, Integer> abilities; // keys: str, dex, con, int, wis, cha (optional)
}


