package com.dndwithai.model.game;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class AdventureUnit {
    private String id;
    private long ts;
    private String text;
    private Range range;

    @Data
    @NoArgsConstructor
    public static class Range {
        private int startMessageIndex;
        private int endMessageIndex;
    }
}


