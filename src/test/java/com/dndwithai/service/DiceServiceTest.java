package com.dndwithai.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DiceServiceTest {

    private final DiceService diceService = new DiceService();

    @Test
    void roll_parsesSimpleNotation() {
        DiceService.Result r = diceService.roll("1d6", "normal");
        assertNotNull(r);
        assertEquals(1, r.rolls().size());
        assertTrue(r.total() >= 1 && r.total() <= 6);
        assertTrue(r.breakdown().contains("1d6"));
    }

    @Test
    void roll_supportsModifier() {
        DiceService.Result r = diceService.roll("2d4+2", "normal");
        assertNotNull(r);
        assertEquals(2, r.rolls().size());
        assertTrue(r.total() >= 4 && r.total() <= 10);
        assertTrue(r.breakdown().contains("+2"));
    }

    @Test
    void roll_advantageOnlyForD20Single() {
        DiceService.Result r = diceService.roll("1d20", "adv");
        assertNotNull(r);
        assertEquals(2, r.rolls().size());
        assertTrue(r.total() >= 1 && r.total() <= 20);
        assertTrue(r.breakdown().contains("1d20"));
    }

    @Test
    void roll_invalidNotationThrows() {
        assertThrows(IllegalArgumentException.class, () -> diceService.roll("bad", "normal"));
        assertThrows(IllegalArgumentException.class, () -> diceService.roll("0d6", "normal"));
        assertThrows(IllegalArgumentException.class, () -> diceService.roll("1d0", "normal"));
    }
}


