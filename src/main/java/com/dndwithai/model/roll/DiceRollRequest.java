package com.dndwithai.model.roll;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class DiceRollRequest {
    /**
     * Dice notation like "1d20", "2d6+3", "3d8-1". Whitespace is not allowed.
     */
    private String notation;

    /**
     * Optional mode: normal | adv | dis (advantage/disadvantage applies only to 1d20)
     */
    private String mode;

    /**
     * Optional session identifier to associate the roll with a session (for logging/auditing).
     */
    private String sessionId;
}


