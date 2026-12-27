package com.gtnhrts.production.execution.actions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoilerStartActionTest {
    @Test void primesOnlyTheEmptyPortionOfAConfirmedReservoir() {
        assertEquals(2, ReservoirStartAction.buckets(0));
        assertEquals(1, ReservoirStartAction.buckets(1000));
        assertEquals(0, ReservoirStartAction.buckets(2000));
        assertEquals(-1, ReservoirStartAction.buckets(-1));
        assertEquals(-1, ReservoirStartAction.buckets(1999));
        assertEquals(-1, ReservoirStartAction.buckets(3000));
    }

    @Test void repeatsOnlyAfterTheCurrentMachineReceivedSteamFromThePreviousCoal() {
        assertFalse(MachineProcessAction.needsBoilerCheck(8000, -1, 79));
        assertTrue(MachineProcessAction.needsBoilerCheck(8000, -1, 80));
        assertFalse(MachineProcessAction.needsBoilerCheck(8000, 8000, 80));
        assertFalse(MachineProcessAction.needsBoilerCheck(7900, 8000, 80));
        assertTrue(MachineProcessAction.needsBoilerCheck(10240, 8000, 80));
    }

    @Test void queriesTheGaugeBeforePreparingWaterOrFuel() {
        assertNull(BoilerStartAction.needed(-1, false, false, 2000));
        assertNull(BoilerStartAction.needed(150, true, true, 0));
        assertNull(BoilerStartAction.needed(50, true, false, 499));
        assertEquals(BoilerStartAction.Supply.NONE, BoilerStartAction.needed(150, true, false, 1000));
        assertEquals(BoilerStartAction.Supply.NONE, BoilerStartAction.needed(90, true, true, 800));
        assertEquals(BoilerStartAction.Supply.WATER_AND_FUEL, BoilerStartAction.needed(20, false, false, 999));
        assertEquals(BoilerStartAction.Supply.FUEL, BoilerStartAction.needed(20, false, false, 1000));
    }

    @Test void onlyLoadsEnoughOfEachIngredientForTheReservedBatches() {
        var copper = new MachineProcessAction.InputQuantity(13, 0);
        var redstone = new MachineProcessAction.InputQuantity(52, 0);
        assertEquals(1, copper.missing(1, 13));
        assertEquals(4, redstone.missing(1, 13));
        assertEquals(3, new MachineProcessAction.InputQuantity(52, 9).missing(3, 13));
        assertEquals(0, new MachineProcessAction.InputQuantity(52, 12).missing(3, 13));
        assertEquals(0, new MachineProcessAction.InputQuantity(52, 16).missing(3, 13));
        assertEquals(4, new MachineProcessAction.InputQuantity(52, 48).missing(13, 13));
    }

    @Test void rejectsAnUnsyncedGaugeAndHotOrFueledBoilers() {
        for (float f : new float[] {0, Float.NaN, -1f, 1.1f, Float.POSITIVE_INFINITY})
            assertFalse(BoilerStartAction.mayFill(BoilerStartAction.degrees(f), false, false));
        assertEquals(20, BoilerStartAction.degrees(.04f));
        assertFalse(BoilerStartAction.mayFill(BoilerStartAction.degrees(.2f), false, false));
        assertFalse(BoilerStartAction.mayFill(140, false, false));
        assertFalse(BoilerStartAction.mayFill(20, true, false));
        assertFalse(BoilerStartAction.mayFill(20, false, true));
        assertTrue(BoilerStartAction.mayFill(20, false, false));
    }
}
