package com.gtnhrts.production.recipe;

import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.MachineSurvey;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** 预计产量和上次看到的出料只作提示，未取回的部分不进生产库存。 */
public record WorkshopStock(Map<ItemKey, Integer> bag, Map<ItemKey, Integer> available,
                            Map<ItemKey, Integer> running, Map<ItemKey, Integer> outputs) {
    public record Counts(int held, int stored, int running, int output) {}

    public static WorkshopStock current(Minecraft mc) {
        var registry = StationRegistry.get();
        var stations = registry.getStations();
        Map<ItemKey,Integer> working = new HashMap<>();
        Set<BlockPos3> busy = new HashSet<>();
        var job = TaskManager.get().getActiveJob();
        if (job != null) {
            for (var run : job.getRunningRunsSnapshot()) {
                if (run.assignedStation != null) busy.add(run.assignedStation.pos);
                int pending = run.stage.expectedOutputCount - run.collectedOutput;
                if (pending > 0) working.merge(run.stage.recipe.primaryOutput,pending,Integer::sum);
            }
        }
        return new WorkshopStock(registry.collectPlayerInventoryStock(mc.thePlayer),
                registry.collectAvailableStock(mc.thePlayer),working,observed(stations,busy));
    }

    static Map<ItemKey,Integer> observed(List<WorldStation> stations, Set<BlockPos3> busy) {
        var result = new HashMap<ItemKey, Integer>();
        var seen = new HashSet<BlockPos3>();
        for (var station : stations) {
            if (!seen.add(station.pos) || busy.contains(station.pos)) continue;
            var reading = MachineSurvey.last(station);
            if (reading == null) continue;
            reading.outputs().forEach((key, count) -> result.merge(key, count, Integer::sum));
            for (var tank : reading.tanks()) {
                if (!tank.input() && tank.drainable() && tank.fluid() != null && tank.amount() > 0)
                    result.merge(tank.fluid(),tank.amount(),Integer::sum);
            }
        }
        return result;
    }

    public static int count(Map<ItemKey,Integer> stock, Predicate<ItemKey> accepts) {
        long n = 0;
        for (var entry : stock.entrySet()) if (accepts.test(entry.getKey())) n += entry.getValue();
        return (int)Math.min(n,Integer.MAX_VALUE);
    }

    public Counts amounts(Predicate<ItemKey> accepts) {
        int held = count(bag,accepts);
        return new Counts(held,Math.max(0,count(available,accepts)-held),count(running,accepts),count(outputs,accepts));
    }
}
