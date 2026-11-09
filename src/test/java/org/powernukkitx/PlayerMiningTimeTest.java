package org.powernukkitx;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlayerMiningTimeTest {
    @Test
    void airAndWaterPenaltiesStack() {
        assertEquals(2.0, Player.applyMiningModifiers(2.0, false, false, 0, 0), 1e-9);
        assertEquals(10.0, Player.applyMiningModifiers(2.0, true, false, 0, 0), 1e-9);
        assertEquals(10.0, Player.applyMiningModifiers(2.0, false, true, 0, 0), 1e-9);
        assertEquals(50.0, Player.applyMiningModifiers(2.0, true, true, 0, 0), 1e-9);
    }

    @Test
    void firstLevelOfHasteAndFatigueAlreadyAffectsMiningTime() {
        assertEquals(1.0, Player.applyMiningModifiers(1.44, false, false, 1, 0), 1e-9);
        assertEquals(1.0, Player.applyMiningModifiers(0.21, false, false, 0, 1), 1e-9);
        assertEquals(2.0, Player.applyMiningModifiers(0.0882, false, false, 0, 2), 1e-9);
    }
}
