package com.gtnhrts.ui.island;

import com.gtnhrts.production.execution.JobProgress;
import com.gtnhrts.ui.island.MuoniumIslandBridge.RtsSummarySnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProductionPanelTest {
    private final TaskHudPreview preview = new TaskHudPreview();
    private final TaskIslandPanel panel = new TaskIslandPanel();
    private final IslandLayout.Slot slot = new IslandLayout.Slot(810, 140, 368, 180);

    private double show(RtsSummarySnapshot summary, TaskHudDetails details) {
        return panel.prepare(summary, details, slot, "", "info");
    }

    @Test void pageStaysOnTheLastThreeStepsThroughProgressAndPauseAndWrapsWithTheArrows() {
        double overview = show(preview.sample, preview.details);
        assertTrue(panel.click(914, 185, 0));
        double first = show(preview.sample, preview.details);
        assertTrue(panel.click(1150, 185, 0));
        double last = show(preview.sample, preview.details);
        assertTrue(last < first);
        var paused = new RtsSummarySnapshot(preview.sample.title, "Collecting another part", "", "",
                RtsSummarySnapshot.MODE_CRAFTING, true, true, .5);
        panel.hide();
        assertEquals(last, show(paused, preview.details));
        assertTrue(panel.click(1102, 185, 0));
        assertEquals(first, show(paused, preview.details));
        assertTrue(panel.click(1102, 185, 0));
        assertEquals(last, show(paused, preview.details));
        var next = new RtsSummarySnapshot("Another order", "Load", "", "", RtsSummarySnapshot.MODE_CRAFTING, true, 0);
        assertEquals(overview, show(next, preview.details));
    }

    @Test void keyboardVisitsEveryMachineAndClampsWhenOneFinishes() {
        assertFalse(panel.advanceProductionPage());
        show(preview.sample, preview.details);
        assertTrue(panel.click(990, 185, 0));
        double first = show(preview.sample, preview.details);
        assertTrue(panel.advanceProductionPage());
        assertEquals(first, show(preview.sample, preview.details));
        var job = preview.details.production();
        var fewer = new JobProgress(job.done(), job.focus(), job.operation(), job.stages(), job.upcoming(),
                job.machines().subList(0, 1), job.remainingTicks(), false, false);
        var update = new TaskHudDetails("Pause", List.of(), null, fewer, "", "");
        assertEquals(first, show(preview.sample, update));
        assertTrue(panel.advanceProductionPage());
        assertNotEquals(first, show(preview.sample, update));
        panel.reset();
        assertFalse(panel.advanceProductionPage());
    }

    @Test void respectsTheAvailableHeightAndNeverUnfoldsOnAnActionChange() {
        for (int height : new int[] {38, 74, 138, 139, 165, 192, 223, 255, 300, 520}) {
            panel.reset();
            var space = new IslandLayout.Slot(10, 140, 210, height);
            for (int i = 0; i < 15; i++) {
                double actual = panel.prepare(preview.sample, preview.details, space, "Notice", "info");
                assertTrue(actual >= 38 && actual <= height, height + " vs " + actual);
                assertEquals(height >= ProductionPanel.MIN_HEIGHT, panel.advanceProductionPage());
            }
        }
        panel.reset();
        show(preview.sample, preview.details);
        assertTrue(panel.click(1170, 156, 0));
        var paused = new RtsSummarySnapshot(preview.sample.title, "Paused", "", "",
                RtsSummarySnapshot.MODE_CRAFTING, true, true, .6);
        assertEquals(38, show(paused, preview.details));
        assertTrue(panel.advanceProductionPage());
        assertTrue(show(paused, preview.details) > 38);
    }
}
