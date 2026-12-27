package com.gtnhrts.features.mining;

import com.gtnhrts.features.mining.VeinSurvey.Cell;
import com.gtnhrts.features.mining.VeinSurvey.Column;
import com.gtnhrts.features.mining.VeinSurvey.Ore;
import com.gtnhrts.features.mining.math.GtnhOreSimMath.VeinDef;
import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class VeinSurveyTest {
    private static final Ore COPPER = new Ore(35, "Copper", "铜", 0xEA9C48);
    private static final Ore IRON = new Ore(32, "Iron", "铁", 0xCBCBCB);
    private static final Ore SILVER = new Ore(54, "Silver", "银", 0xDDDDDE);

    private static VeinDef type(String name, int third) {
        return new VeinDef(name, "铜铁矿脉", 4, 70, 10, 2, 20,
                35, "铜", 0xEA9C48, 32, "铁", 0xCBCBCB, third, "夹层", 0, -1, "", 0);
    }

    @Test void permanentDiscoveryRequiresUnambiguousPrimaryAndSecondaryLayers() {
        var c = new Column();
        var mix = type("ore.mix.copper", 54);
        for (int i = 0; i < 8; i++) c.add(COPPER, i, 26 + i % 2, 7);
        assertNull(VeinSurvey.confirmedType(c.finish(), List.of(mix), true));
        for (int i = 0; i < 8; i++) c.add(IRON, i, 20 + i % 2, 7);
        assertEquals(mix.internalName, VeinSurvey.confirmedType(c.finish(), List.of(mix), true));
        assertNull(VeinSurvey.confirmedType(c.finish(), List.of(mix, type("other", 23)), true));
        c.add(SILVER, 1, 55, 1);
        assertEquals(mix.internalName, VeinSurvey.confirmedType(c.finish(), List.of(mix), true));
        for (int i = 0; i < 8; i++) c.add(SILVER, i, 56, 1);
        assertNull(VeinSurvey.confirmedType(c.finish(), List.of(mix), true));
    }

    @Test void includesTheOddCornerAtTheTopAndKeepsEachChunksOwnPeak() {
        var west = new Column();
        west.add(IRON, -16, 20, -1);
        west.add(COPPER, -2, 26, -1);
        var east = new Column();
        east.add(COPPER, 15, 28, -1);
        var hits = VeinSurvey.locate(Map.of(new Cell(-1, -1), west.finish(),
                new Cell(0, -1), east.finish()), List.of(type("copper", 54)), true);
        assertEquals(1, hits.size());
        var d = hits.get(0);
        assertEquals(new Cell(0, -1), d.cell());
        assertEquals(new BlockPos3(15, 28, -1), d.top());
        assertEquals(26, d.peaks().get(Cell.at(-1, -1)).y);
        assertEquals(20, d.low());
        assertEquals(3, d.blocks());
        assertEquals("铜铁矿脉", d.name());
        assertTrue(d.matches("铜 IRON"));
        assertFalse(d.matches("Silver"));
    }

    @Test void usesTheMeasuredTopEvenWhenTheVeinCouldExtendHigher() {
        var c = new Column();
        c.add(IRON, 1, 20, 1);
        c.add(COPPER, 2, 25, 2);
        c.add(COPPER, 9, 25, 8);
        var hit = VeinSurvey.locate(Map.of(new Cell(0, 0), c.finish()), List.of(type("mix", 54)), true).get(0);
        assertEquals(new BlockPos3(9, 25, 8), hit.top());
        assertEquals(3, hit.blocks());
    }

    @Test void keepsStackedLayersAndDisconnectedColumnsSeparateWithoutASeedOrVeinTable() {
        var a = new Column();
        a.add(IRON, -17, 0, 4);
        a.add(IRON, -17, 9, 5);
        a.add(IRON, -17, 255, 4);
        var b = new Column();
        b.add(IRON, 0, 9, 5);
        var results = VeinSurvey.locate(Map.of(Cell.at(-17, 4), a.finish(), Cell.at(0, 5), b.finish()), List.of(), false);
        assertEquals(4, results.size());
        assertTrue(results.stream().allMatch(d -> d.name().equals("铁") && d.blocks() == 1));
        assertTrue(VeinSurvey.locate(Map.of(), List.of(), false).isEmpty());
    }

    @Test void adjacentDifferentOreDoesNotRaiseTheHeightOfTheTarget() {
        var c = new Column();
        c.add(IRON, 6, 20, 4);
        c.add(COPPER, 7, 28, 4);
        c.add(SILVER, 6, 29, 4);
        var hits = VeinSurvey.locate(Map.of(new Cell(0, 0), c.finish()), List.of(type("mix", 54)), true);
        assertEquals(2, hits.size());
        assertEquals(28, hits.stream().filter(d -> d.matches("铜")).findFirst().orElseThrow().top().y);
        assertEquals(29, hits.stream().filter(d -> d.matches("银")).findFirst().orElseThrow().top().y);
    }

    @Test void aTieReportsOnlyTheObservedMaterials() {
        var c = new Column();
        c.add(IRON, 3, 20, 1);
        c.add(COPPER, 9, 27, 8);
        var hits = VeinSurvey.locate(Map.of(new Cell(0, 0), c.finish()),
                List.of(type("first", 54), type("second", 27)), true);
        assertEquals(2, hits.size());
        assertFalse(hits.stream().anyMatch(d -> d.name().contains("矿脉")));
    }

    @Test void aSparseEdgeTwoChunksAwayCanStillBeTheHighestOre() {
        var first = new Column();
        first.add(IRON, 7, 20, 7);
        first.add(IRON, 8, 20, 7);
        var middle = new Column();
        middle.add(IRON, 22, 21, 2);
        var edge = new Column();
        edge.add(IRON, 43, 28, 3);
        var found = VeinSurvey.locate(Map.of(new Cell(0, 0), first.finish(), new Cell(1, 0), middle.finish(),
                new Cell(2, 0), edge.finish()), List.of(), false);
        assertEquals(1, found.size());
        assertEquals(new BlockPos3(43, 28, 3), found.get(0).top());
    }

    @Test void tracksTheRemainingHighestBlockAfterMiningAndDropsUnloadedColumns() {
        var before = new Column();
        before.add(IRON, 0, 36, 8);
        before.add(IRON, 1, 37, 8);
        var after = new Column();
        after.add(IRON, 0, 36, 8);
        var chunk = new Cell(0, 0);
        assertEquals(37, VeinSurvey.locate(Map.of(chunk, before.finish()), List.of(), false).get(0).top().y);
        assertEquals(36, VeinSurvey.locate(Map.of(chunk, after.finish()), List.of(), false).get(0).top().y);
        assertTrue(VeinSurvey.locate(Map.of(chunk, List.of()), List.of(), false).isEmpty());
    }
}
