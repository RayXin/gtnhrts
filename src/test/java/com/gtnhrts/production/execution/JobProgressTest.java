package com.gtnhrts.production.execution;

import com.gtnhrts.production.execution.actions.StorageFetchAction;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.ProductionQueue;
import com.gtnhrts.production.recipe.ProductionTimeline;
import com.gtnhrts.production.recipe.RecipeStep;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class JobProgressTest {
    private final ItemKey part = ItemKey.of("test:part");

    @Test void nextOrderHonorsTheRequestedRowWithoutMovingOrRemovingOrders() {
        var queue = new ProductionQueue();
        queue.addNewEntryWithPinnedRecipe(part, null, 2, null);
        String current = queue.getEntries().get(0).entryId;
        assertEquals("", TaskManager.QueueDispatchLogic.nextLabel(queue, current, null));
        queue.addNewEntryWithPinnedRecipe(part, null, 4, null);
        queue.addNewEntryWithPinnedRecipe(part, null, 8, null);
        var before = List.copyOf(queue.getEntries());
        assertEquals(TaskReport.amount(part, 8), TaskManager.QueueDispatchLogic.nextLabel(queue, current, before.get(2).entryId));
        assertEquals(TaskReport.amount(part, 4), TaskManager.QueueDispatchLogic.nextLabel(queue, current, "removed"));
        assertEquals(before, queue.getEntries());
    }

    private WorldStation machine(int x) {
        return WorldStation.gtMachine(new BlockPos3(x, 64, 0), "gt.recipe.bender", "Bender " + x, 1, 1, -1);
    }

    private ProductionPlan.PlannedStage step(int i, int station, Integer... deps) {
        var recipe = new RecipeStep("plate" + i, RecipeStep.Kind.GT_MACHINE, "gt.recipe.bender",
                1, -1, 100, List.of(), List.of(), false, part, 10, List.of());
        return new ProductionPlan.PlannedStage(i, recipe, machine(station), 1, 10, Map.of(), List.of(), Set.of(deps));
    }

    @Test void fetchKeepsItsRequestingStageAndPreviewFollowsAvailabilityInsteadOfArrayOrder() {
        var plan = ProductionPlan.ok(part, 10, List.of(step(0, 1), step(1, 2), step(2, 3, 0, 1),
                step(3, 4), step(4, 5), step(5, 1)), Map.of(), Map.of(), null);
        var clock = new JobTiming(6);
        clock.observe(0, 0, machine(1), 1, 1, 2);
        clock.finish(1, 1);
        clock.begin(4, 2);
        var run = new ActiveMachineRun(plan.stages.get(0), 0);
        run.observeActivity(1, 1);
        var fetch = new StorageFetchAction(new BlockPos3(8, 64, 0), Map.of(part, 3)).forStage(4);
        var info = JobProgress.capture(plan, clock.snapshot(plan, 5), Map.of(0, run), Map.of(), 5, -1, fetch, "", false);
        assertEquals(1, info.done());
        assertEquals(5, info.focus());
        assertTrue(info.operation().contains("×3"));
        assertEquals(List.of(4, 3, 6), info.upcoming().stream().map(JobProgress.Stage::number).toList());
        assertEquals("#1", info.upcoming().get(1).dependencies());
        assertEquals(0, info.upcoming().get(0).startAfter());
        assertEquals(info.stages().get(0).time().remaining(), info.upcoming().get(2).startAfter());
        assertEquals(2, info.machines().get(0).stage().time().received());
        assertTrue(info.machines().get(0).active());
        run.observeActivity(0, 6);
        assertTrue(info.machines().get(0).active());
    }

    @Test void allRunningStationsAndPendingStagesSurviveTheSameSample() {
        var stages = new ArrayList<ProductionPlan.PlannedStage>();
        var runs = new LinkedHashMap<Integer, ActiveMachineRun>();
        var clock = new JobTiming(16);
        for (int i = 0; i < 16; i++) {
            var stage = step(i, i);
            stages.add(stage);
            if (i >= 8) continue;
            var actual = machine(100 + i);
            var run = new ActiveMachineRun(stage, actual, 0);
            run.loadedOnce = true;
            run.observeActivity(1, 1);
            runs.put(i, run);
            clock.observe(i, 1, actual, 1, 1, 0);
        }
        var plan = ProductionPlan.ok(part, 10, stages, Map.of(), Map.of(), null);
        var job = JobProgress.capture(plan, clock.snapshot(plan, 1), runs, Map.of(), 1, -1, null, "", true);
        assertEquals(16, job.stages().size());
        assertEquals(8, job.machines().size());
        assertEquals(8, job.upcoming().size());
        assertEquals(0, job.focus());
        assertTrue(job.dispatchPaused());
        assertEquals("Bender 107", job.machines().get(7).name());
        assertTrue(job.machines().get(7).stage().time().estimated());
        assertEquals(0, job.machines().get(7).stage().time().received());
    }

    @Test void parallelControllersExposeDifferentLocationsAndOneSharedReceipt() {
        var stage = step(0, 1);
        var plan = ProductionPlan.ok(part, 10, List.of(stage), Map.of(), Map.of(), null);
        var run = new ActiveMachineRun(stage, 0);
        run.parallel = new MultiblockBatch(stage, List.of(machine(1), machine(2)));
        var timeline = new ProductionTimeline(plan, i -> new ProductionTimeline.Observation(false, 1000, 1000, 6, machine(1), 2));
        var job = JobProgress.capture(plan, timeline, Map.of(0, run), Map.of(), 1000, -1, null, "", false);
        assertEquals(2, job.machines().size());
        var one = job.machines().get(0);
        var two = job.machines().get(1);
        assertTrue(one.shared() && two.shared());
        assertNotEquals(one.position(), two.position());
        assertSame(one.stage(), two.stage());
        assertEquals(6, one.stage().time().received());
        assertEquals(99, one.stage().time().percent());
        assertEquals(0, job.done());
        assertTrue(job.overdue());
    }
}
