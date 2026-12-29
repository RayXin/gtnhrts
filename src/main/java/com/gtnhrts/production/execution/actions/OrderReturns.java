package com.gtnhrts.production.execution.actions;

import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** 配方声明为可重复使用的实物按来源归还，副产物只存本单确认收到且没有继续消耗的部分。 */
public final class OrderReturns {
    private final Set<ItemKey> tools = new LinkedHashSet<>();
    private final Map<ItemKey, Integer> initial = new LinkedHashMap<>();
    private final Map<ItemKey, Integer> extras = new LinkedHashMap<>();
    private final ArrayDeque<Receipt> receipts = new ArrayDeque<>();
    private Map<ItemKey, Integer> requested = Map.of(), carried = Map.of(), priorExtras = Map.of();
    private boolean initialized, finishing;
    private record Receipt(BlockPos3 origin, ItemKey item, int amount) {}
    public record Move(BlockPos3 pos, PutItemAction action) {}

    public OrderReturns(ProductionPlan plan) {
        for (var stage : plan.stages) {
            for (var item : stage.requiredTools) if (eligible(plan, item)) tools.add(item);
            for (var extra : stage.recipe.extraOutputs) {
                if (eligible(plan, extra.item)) initial.put(extra.item, 0);
            }
        }
        tools.forEach(key -> initial.put(key, 0));
    }

    public void include(Minecraft mc, ProductionPlan.PlannedStage stage) {
        for (var tool : stage.requiredTools) {
            tools.add(tool);
            initial.computeIfAbsent(tool, k -> ProductionInventory.countSolidIncludingCursor(mc, k));
        }
        for (var extra : stage.recipe.extraOutputs) if (!extra.item.matches(stage.recipe.primaryOutput))
            initial.computeIfAbsent(extra.item, k -> ProductionInventory.countSolidIncludingCursor(mc, k));
    }

    private static boolean eligible(ProductionPlan plan, ItemKey key) {
        return key != null && !key.isFluid() && !key.isSmelteryFluid() && !key.matches(plan.target);
    }

    private static Map<ItemKey, Integer> outputs(IExecutionStep step) {
        if (step instanceof IExecutionStep.FluidCollector source) return source.getRun().receivedByproducts;
        if (step instanceof ProductionLineAction line) return line.activeRun().lineExtras;
        return Map.of();
    }

    public void begin(Minecraft mc, IExecutionStep step) {
        if (mc == null || mc.thePlayer == null || initial.isEmpty()) return;
        if (!initialized) {
            initial.replaceAll((key, n) -> ProductionInventory.countSolidIncludingCursor(mc, key));
            initialized = true;
        }
        if (step instanceof StorageFetchAction fetch && !tools.isEmpty()) {
            requested = fetch.outstanding();
            var counts = new LinkedHashMap<ItemKey, Integer>();
            for (var key : requested.keySet()) {
                if (tools.stream().anyMatch(key::matches)) counts.put(key, ProductionInventory.countSolidIncludingCursor(mc, key));
            }
            carried = counts;
        }
        priorExtras = Map.copyOf(outputs(step));
    }

    public void finish(Minecraft mc, IExecutionStep step) {
        if (!initialized) return;
        if (step instanceof StorageFetchAction fetch && fetch.getTotalFetchedCount() > 0) {
            var remaining = fetch.outstanding();
            carried.forEach((key, before) -> {
                int gained = ProductionInventory.countSolidIncludingCursor(mc, key) - before;
                int received = Math.min(gained, requested.get(key) - remaining.getOrDefault(key, 0));
                if (received <= 0 || before > 0 || key.isFluid()) return;
                initial.putIfAbsent(key, before);
                receipts.add(new Receipt(fetch.getChestPos(), key, received));
            });
        }
        outputs(step).forEach((key, count) -> {
            int received = count - priorExtras.getOrDefault(key, 0);
            if (received > 0 && initial.containsKey(key) && !tools.contains(key))
                extras.merge(key, received, Math::addExact);
        });
    }

    public Move next(Minecraft mc) {
        if (!finishing) {
            extras.forEach((item, count) -> receipts.add(new Receipt(null, item, count)));
            finishing = true;
        }
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var stations = StationRegistry.get();
        while (!receipts.isEmpty()) {
            var receipt = receipts.remove();
            var key = receipt.item;
            int net = ProductionInventory.countSolidIncludingCursor(mc, key) - initial.get(key);
            int count = Math.min(receipt.amount, net);
            if (count <= 0) continue;
            var pos = receipt.origin == null ? destination(mc, feet) : receipt.origin;
            if (pos == null || !stations.acceptsTerminalDeposit(pos, feet)
                    || stations.isAutomationBufferStorage(mc.theWorld, pos)) continue;
            for (var stack : ProductionInventory.slots(mc.thePlayer.inventory.mainInventory)) {
                if (stack == null || !ItemKeyAdapter.stackMatches(stack, key)) continue;
                int take = Math.min(count, stack.stackSize);
                if (take < count) receipts.addFirst(new Receipt(pos, key, count - take));
                return new Move(pos, PutItemAction.transfer(pos, key, stack, take));
            }
        }
        return null;
    }

    private static BlockPos3 destination(Minecraft mc, BlockPos3 feet) {
        var registry = StationRegistry.get();
        var choices = new ArrayList<StationRegistry.StorageSelector.DepositCandidate>();
        for (var station : registry.getStations()) {
            var pos = station.pos;
            if (station.type != StationType.STORAGE || WorldStation.isZeroWalkVirtualStorage(pos)
                    || !registry.acceptsTerminalDeposit(pos, feet) || registry.isAutomationBufferStorage(mc.theWorld, pos)
                    || com.gtnhrts.compat.UnifiedStorageBridge.isRestrictedNonDepositTile(
                            mc.theWorld.getTileEntity(pos.x, pos.y, pos.z))) continue;
            int free = registry.getKnownFreeSlots(pos);
            if (free > 0 || free < 0 && StorageAccessConfig.get().preferred(pos))
                choices.add(new StationRegistry.StorageSelector.DepositCandidate(pos, Math.max(1, free)));
        }
        return StationRegistry.StorageSelector.selectBestDeposit(choices, feet, 1);
    }
}
