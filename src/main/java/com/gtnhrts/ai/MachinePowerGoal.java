package com.gtnhrts.ai;

import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.actions.BoilerStartAction;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.MachinePowerAction;
import com.gtnhrts.production.execution.actions.ReservoirStartAction;
import com.gtnhrts.production.execution.gui.MachineBattery;
import com.gtnhrts.production.recipe.InGameRecipeSource.WaterContainer;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;

import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 轮到这一步时才检查机器。前一步可能刚完成摆放。 */
final class MachinePowerGoal implements GoalRunner.Goal {
    private final BlockPos3 pos;
    private final int count;
    private IExecutionStep action;
    private BoilerStartAction inspection;
    private GoalRunner.Supply requestedBattery;
    private boolean fetched;

    MachinePowerGoal(BlockPos3 pos, int count) {
        this.pos = pos;
        this.count = count;
    }

    @Override public void advance(Minecraft mc, GoalRunner runner) {
        if (action instanceof MachinePowerAction power && power.needsBattery()) {
            if (fetched) {
                runner.finish(zhEn("电池无法装入，请核对机器电压和电池槽", "Check machine tier and battery slot"));
                return;
            }
            if (requestedBattery == null) {
                requestedBattery = new GoalRunner.Supply(zhEn("同电压的已充电电池", "Charged battery of the same tier"),
                        s -> MachineBattery.compatible(s, power.tier()), s -> MachineBattery.charged(s, power.tier(), 1), 1);
            }
            int slots = (power.depleted() ? 1 : 0) + (requestedBattery.held(mc) == 0 ? 1 : 0);
            if (!runner.makeRoom(mc, slots) || !runner.fetch(mc, requestedBattery)) return;
            fetched = true;
        } else if (action != null || inspection != null && inspection.supply() == BoilerStartAction.Supply.NONE) {
            runner.complete((action != null ? action : inspection).getStatusText());
            return;
        }
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        if (feet.distSq(pos) > 64 * 64) {
            runner.finish(zhEn("请靠近公共机器", "Move closer to the public machine"));
            return;
        }
        var registry = StationRegistry.get();
        if (!fetched && ReservoirStartAction.matches(mc, pos)) {
            var reservoir = new ReservoirStartAction(mc, pos);
            int missing = reservoir.required(mc);
            if (count != 1 || missing < 0) {
                runner.finish(zhEn("请指定完整公共蓄水库的西北角，不填数量", "Use the northwest corner of a complete public reservoir without a count"));
                return;
            }
            if (missing > 0 && (!runner.consent(mc, zhEn("给蓄水库注水 ", "Prime the reservoir at ") + pos + " × " + missing)
                    || !runner.supply(mc, need(WaterContainer.BUCKET.filled, missing)))) return;
            action = reservoir;
        } else if (!fetched && BoilerStartAction.available(mc, pos)) {
            if (inspection == null) {
                inspection = BoilerStartAction.inspect(pos);
                if (!TaskManager.get().startOperation(inspection.getStatusText(), inspection))
                    runner.finish(TaskManager.get().getLastNotice());
                return;
            }
            if (!runner.consent(mc, zhEn("为小型燃煤锅炉补水并加入煤或木炭 ", "Fill the small boiler and use coal or charcoal ")
                    + "×" + count + " " + pos)
                    || runner.checkingStorage()) return;
            var fuel = runner.choose(mc, List.of(need(ItemKey.of("minecraft:coal"), count), need(ItemKey.of("minecraft:coal", 1), count)));
            if (!runner.supply(mc, fuel)) return;
            ItemKey water = null;
            if (inspection.supply() == BoilerStartAction.Supply.WATER_AND_FUEL) {
                water = water(mc, runner);
                if (water == null) return;
            }
            action = new BoilerStartAction(pos, water, fuel.key(), count);
        } else {
            if (inspection != null || count != 1) {
                runner.finish(zhEn("只有公共小型燃煤锅炉可指定燃料数量", "Only a public Small Coal Boiler accepts a fuel count"));
                return;
            }
            registry.scanAroundPlayer();
            var station = registry.getStationAt(pos);
            if (station == null || station.type != StationType.GT_SINGLEBLOCK
                    || !StorageAccessConfig.get().isPublicStationPermitted(station, feet)) {
                runner.finish(zhEn("请选择公共 GT 单方块机器", "Select a public GT single block machine"));
                return;
            }
            action = new MachinePowerAction(station);
        }
        if (!TaskManager.get().startOperation(action.getStatusText(), action)) runner.finish(TaskManager.get().getLastNotice());
    }

    private ItemKey water(Minecraft mc, GoalRunner runner) {
        var registry = StationRegistry.get();
        var buckets = List.of(WaterContainer.CLAY_BUCKET, WaterContainer.BUCKET, WaterContainer.CELL);
        var full = runner.choose(mc, buckets.stream().map(b -> need(b.filled, 1)).toList());
        var stock = registry.collectAvailableStock(mc.thePlayer);
        if (full.count(stock) < 1) {
            if (registry.getStations().stream().noneMatch(s -> s.type == StationType.WATER_SOURCE)) {
                runner.finish(zhEn("附近没有可取水的水源，请备一桶水或蓄水池", "Provide a water bucket or an accessible reservoir"));
                return null;
            }
            for (var bucket : buckets) {
                if (need(bucket.empty, 1).count(stock) > 0) {
                    full = need(bucket.filled, 1);
                    break;
                }
            }
        }
        return runner.supply(mc, full) ? full.key() : null;
    }

    private static GoalRunner.Need need(ItemKey key, int amount) {
        return new GoalRunner.Need(ItemKeyAdapter.fromStack(ItemKeyAdapter.toStack(key)), "", amount, false);
    }
}
