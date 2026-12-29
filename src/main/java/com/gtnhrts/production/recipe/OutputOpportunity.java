package com.gtnhrts.production.recipe;

import com.gtnhrts.world.WorldStation;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 当一条更快的同机路线只缺一种料时，先找可能已经产出这份材料的机器。 */
public record OutputOpportunity(ItemKey item, int missing, int ticks) {
    public static List<OutputOpportunity> find(ProductionPlan plan, IRecipeSource recipes, Set<ItemKey> checked) {
        if (!plan.success || plan.stages.isEmpty()) return List.of();
        var last = plan.stages.get(plan.stages.size()-1);
        if (!last.recipe.isMachineRecipe() || !last.recipe.primaryOutput.matches(plan.target)
                || last.station == null || last.station.setup.circuit() >= 0) return List.of();
        return recipes.enabledProductionRecipes(plan.target).stream()
                .map(r -> alternative(plan,r,last)).filter(a -> a != null && !checked.contains(a.item))
                .distinct().sorted(Comparator.comparingInt(OutputOpportunity::ticks)).toList();
    }

    private static OutputOpportunity alternative(ProductionPlan plan, RecipeStep r, ProductionPlan.PlannedStage last) {
        WorldStation s = last.station;
        if (r == last.recipe || !r.isMachineRecipe() || r.isRecycle || r.hasChancedInputs() || r.outputChance < 10000
                || !r.machineId.equals(last.recipe.machineId) || r.primaryOutputCount <= 0
                || !r.primaryOutput.matches(plan.target) || !s.setup.allows(r)
                || !s.supportsMachine(r.machineId,r.minTier,r.requiredHeat,r.requiresCleanroom)
                || !s.supportsCircuit(r.requiredCircuit) || !StageMetrics.machineSlots(r).fits(s,r)) return null;
        int batches = 1 + (plan.targetCount - 1) / r.primaryOutputCount;
        int ticks = WorldStation.estimateDurationTicksOn(s,r,batches);
        if (ticks >= last.estimatedDurationTicks()) return null;
        Map<ItemKey,Integer> stock = new HashMap<>(plan.initialStockSnapshot);
        OutputOpportunity gap = null;
        for (var input : IngredientSpec.allocationOrder(r.inputs)) {
            if (input.isProgrammedCircuit) continue;
            long remaining = (long)input.count * (input.nonConsumed ? 1 : batches);
            for (var entry : stock.entrySet()) {
                if (!input.accepts(entry.getKey())) continue;
                int take = (int)Math.min(remaining,entry.getValue());
                if (!input.nonConsumed) entry.setValue(entry.getValue()-take);
                remaining -= take;
                if (remaining <= 0) break;
            }
            if (remaining <= 0) continue;
            var key = input.displayAlternative();
            if (gap != null || input.nonConsumed || key == null || key.isFluid() || remaining > 64) return null;
            gap = new OutputOpportunity(key,(int)remaining,ticks);
        }
        return gap;
    }
}
