package com.gtnhrts.production.recipe;

import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 将一张订单表按指定周期重复。各工序先匹配已有工位，余下负荷按计划中同档机器补齐。 */
public final class LineSizing {
    private LineSizing() {}

    public record Load(RecipeStep recipe, WorldStation model, long batches, int required, int add,
                       List<BlockPos3> matched, long buffer, long power, long steam, double utilization,
                       boolean provisional) {
        public double perMinute() {
            return 1200d * recipe.primaryOutputCount * recipe.outputChance / 10000
                    / WorldStation.estimateDurationTicksOn(model,recipe,1);
        }
    }

    private record Key(String id, ItemKey output, int circuit, int tier, String machine, boolean steam) {}
    private static final class Operation {
        final RecipeStep recipe;
        final WorldStation station;
        final List<WorldStation> choices;
        long batches;
        boolean provisional;
        Operation(RecipeStep r, WorldStation s, List<WorldStation> stations) {
            recipe = r;
            station = s;
            choices = stations.stream().filter(x -> accepts(x,r,s))
                    .sorted(Comparator.comparingInt((WorldStation x) -> x.configuredCircuit == r.requiredCircuit ? 0 : 1)
                            .thenComparingInt(x -> WorldStation.estimateDurationTicksOn(x,r,1))).toList();
        }
    }

    static List<Load> estimate(List<ProductionPlan> plans, List<WorldStation> stations, int minutes) {
        var operations = new LinkedHashMap<Key,Operation>();
        for (var plan : plans) {
            if (plan.success) {
                for (var stage : plan.stages) add(operations,stage.recipe,stage.station,stage.batches,stations,false);
            } else if (plan.rootTree != null) {
                var stack = new java.util.ArrayDeque<RecipeTreeNode>();
                stack.push(plan.rootTree);
                while (!stack.isEmpty()) {
                    var n = stack.pop();
                    add(operations,n.recipe,n.station,n.batches,stations,true);
                    stack.addAll(n.children);
                }
            }
        }
        long period = 1200L * minutes;
        var free = new HashMap<BlockPos3,Long>();
        var power = new HashMap<BlockPos3,Long>();
        var steam = new HashMap<BlockPos3,Long>();
        var result = new ArrayList<Load>();
        var ordered = new ArrayList<>(operations.values());
        ordered.sort(Comparator.comparingInt(o -> o.choices.size()));
        for (var op : ordered) {
            var r = op.recipe;
            double left = op.batches, existing = 0;
            long eu = 0, vapor = 0;
            Set<BlockPos3> assigned = new LinkedHashSet<>();
            var visited = new java.util.HashSet<BlockPos3>();
            for (var s : op.choices) {
                if (!visited.add(s.pos)) continue;
                int ticks = WorldStation.estimateDurationTicksOn(s,r,1);
                long remaining = free.getOrDefault(s.pos,period);
                existing += (double)remaining/ticks;
                long use = Math.min((long)Math.ceil(left*ticks-1e-8),remaining);
                if (use <= 0) continue;
                // 连续生产允许一批跨过统计周期的边界。
                free.put(s.pos,remaining-use);
                left -= (double)use/ticks;
                assigned.add(s.pos);
                eu += increase(power,s,watts(s,r));
                vapor += increase(steam,s,steam(s,r));
            }
            int duration = WorldStation.estimateDurationTicksOn(op.station,r,1);
            long need = op.batches*duration;
            int required = ceil(need,period);
            int more = ceil((long)Math.ceil(Math.max(0,left*duration-1e-8)),period);
            long buffer = Math.max(1,(op.batches*30 + 60L*minutes-1)/(60L*minutes));
            result.add(new Load(r,op.station,op.batches,required,more,List.copyOf(assigned),
                    buffer * r.primaryOutputCount,eu+more*watts(op.station,r),vapor+more*steam(op.station,r),
                    existing == 0 ? Double.POSITIVE_INFINITY : op.batches/existing,op.provisional));
        }
        result.sort(Comparator.comparingDouble(Load::utilization).reversed().thenComparing(Comparator.comparingInt(Load::add).reversed()));
        return List.copyOf(result);
    }

    private static int ceil(long count, long period) {
        return count <= 0 ? 0 : (int)Math.min(Integer.MAX_VALUE,1+(count-1)/period);
    }

    private static long increase(Map<BlockPos3,Long> map, WorldStation s, long rate) {
        long before = map.getOrDefault(s.pos,0L);
        if (rate <= before) return 0;
        map.put(s.pos,rate);
        return rate-before;
    }

    private static void add(Map<Key,Operation> jobs, RecipeStep r, WorldStation s, int batches,
                            List<WorldStation> stations, boolean provisional) {
        if (r == null || !r.isMachineRecipe() || batches < 1 || r.primaryOutputCount <= 0) return;
        var key = new Key(r.recipeId,r.primaryOutput,r.requiredCircuit,s==null?r.minTier:s.tier,r.machineId,isSteam(s));
        var op = jobs.computeIfAbsent(key,k -> new Operation(r,s,stations));
        op.batches += batches;
        op.provisional |= provisional;
    }

    private static boolean accepts(WorldStation s, RecipeStep r, WorldStation model) {
        if (s == model) return true;
        if (model != null && (s.tier != model.tier || isSteam(s) != isSteam(model))) return false;
        return s.supportsMachine(r.machineId,r.minTier,r.requiredHeat,r.requiresCleanroom)
                && s.supportsCircuit(r.requiredCircuit) && s.setup.allows(r)
                && StageMetrics.machineSlots(r).fits(s,r);
    }

    private static boolean isSteam(WorldStation s) {
        return s != null && (s.isBronzeSteam() || s.isHighPressureSteam() || s.isSteamMultiblock());
    }

    static long watts(WorldStation s, RecipeStep r) {
        if (isSteam(s)) return 0;
        long base = r.kind == RecipeStep.Kind.SMELTING && s != null && s.isElectricFurnace() ? 4 : Math.max(0,r.baseEUt());
        int clocks = s == null ? 0 : Math.max(0,Math.min(4,s.tier-Math.max(1,r.minTier)));
        return base << (2*clocks);
    }

    private static long steam(WorldStation s, RecipeStep r) {
        return isSteam(s) ? (long)Math.ceil((double)r.steamPerBatch()/WorldStation.estimateDurationTicksOn(s,r,1)) : 0;
    }
}
