package com.dndwithai.model.charges;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class ChargesComputeResponse {
    private String max; // number as string or "unlimited"
}


