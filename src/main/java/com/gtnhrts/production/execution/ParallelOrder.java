package com.gtnhrts.production.execution;

import com.gtnhrts.api.ui.UiActionResult;
import com.gtnhrts.production.lines.ProductionLineStore;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.RecipeStep;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 等主线出料时借用空闲工位。加急单复用同一调度器、占用表和收料凭据。 */
public final class ParallelOrder {
    private ParallelOrder() {}

    public static boolean eligible(ProductionPlan.PlannedStage stage) {
        if (stage == null || stage.expectedOutputCount < 1 || stage.expectedOutputCount > 64) return false;
        var recipe = stage.recipe;
        if (recipe.outputChance != 10000 || recipe.hasChancedInputs() || recipe.producesFluid()
                || !solid(recipe.primaryOutput) || !stage.consumedInputs.keySet().stream().allMatch(ParallelOrder::solid))
            return false;
        if (recipe.isCraftingRecipe()) return stage.station == null || stage.station.type == StationType.CRAFTING_STATION;
        return stage.station != null && (recipe.kind == RecipeStep.Kind.GT_MACHINE || recipe.kind == RecipeStep.Kind.SMELTING
                || recipe.kind == RecipeStep.Kind.ENDER_IO)
                && stage.station.type != StationType.GT_MULTIBLOCK && stage.station.type != StationType.PRODUCTION_LINE;
    }

    private static boolean solid(ItemKey key) {
        return key != null && !key.isFluid() && !key.isSmelteryFluid();
    }

    static boolean spare(WorldStation station, BlockPos3 feet, World world) {
        if (station == null || station.type == StationType.PRODUCTION_LINE || station.type == StationType.GT_MULTIBLOCK)
            return false;
        var pos = station.pos;
        if (world == null || !world.blockExists(pos.x,pos.y,pos.z) || ProductionLineStore.get().machineLine(pos) != null
                || !StorageAccessConfig.get().isPublicStationPermitted(station,feet)) return false;
        var live = StationRegistry.get().getStationAt(pos);
        return live != null && live.type == station.type && live.metaTileId == station.metaTileId
                && !MachineDispatch.running(live, world);
    }

    static boolean conflicts(ProductionPlan.PlannedStage candidate, ItemKey reserved) {
        var r = candidate.recipe;
        return reserved.matches(r.primaryOutput) || candidate.consumedInputs.keySet().stream().anyMatch(reserved::matches)
                || candidate.requiredTools.stream().anyMatch(reserved::matches)
                || r.extraOutputs.stream().anyMatch(out -> reserved.matches(out.item));
    }

    static boolean stocked(ProductionPlan.PlannedStage stage, Map<ItemKey,Integer> stock) {
        var left = new LinkedHashMap<>(stock);
        var required = new LinkedHashMap<>(stage.consumedInputs);
        for (var tool : stage.requiredTools) required.merge(tool,1,Integer::sum);
        for (var item : required.entrySet()) {
            int need = item.getValue();
            for (var stack : left.entrySet()) {
                if (!stack.getKey().matches(item.getKey())) continue;
                int take = Math.min(stack.getValue(),need);
                need -= take;
                stack.setValue(stack.getValue()-take);
                if (need == 0) break;
            }
            if (need > 0) return false;
        }
        return true;
    }

    static long requiredTicks(ProductionPlan.PlannedStage stage, BlockPos3 feet, BlockPos3 back) {
        BlockPos3 pos = stage.station == null ? feet : stage.station.pos;
        double walk = Math.sqrt(feet.distSq(pos)) + Math.sqrt(pos.distSq(back));
        int travel = ProductionJob.TravelAwareDispatchPolicy.estimateRoundTripWalkTicks(walk/2);
        return travel + Math.max(20L,stage.estimatedDurationTicks()) + 60L;
    }

    static ProductionPlan.PlannedStage at(ProductionPlan.PlannedStage stage, int index) {
        return new ProductionPlan.PlannedStage(index,stage.recipe,stage.station,stage.batches,
                stage.expectedOutputCount,stage.consumedInputs,stage.requiredTools);
    }

    static ProductionPlan append(ProductionPlan plan, ProductionPlan.PlannedStage stage) {
        var stages = new ArrayList<>(plan.stages);
        stages.add(at(stage,stages.size()));
        var used = new LinkedHashMap<>(plan.baseResourcesUsed);
        stage.consumedInputs.forEach((k,n) -> used.merge(k,n,Math::addExact));
        return ProductionPlan.ok(plan.target,plan.targetCount,stages,used,plan.initialStockSnapshot,
                plan.rootTree,plan.fluidCellBootstrapStageIndex);
    }

    public static UiActionResult start(ProductionPlan.PlannedStage stage) {
        var job = TaskManager.get().waitingOrder();
        if (job == null) return UiActionResult.fail(zhEn("主线需要先完成投料","Wait for the main order to finish loading"));
        if (!eligible(stage)) return UiActionResult.fail(zhEn("请选择最多 64 件的固定产量工序","Select a fixed-output step of up to 64 items"));
        return job.addParallel(Minecraft.getMinecraft(),stage);
    }
}
