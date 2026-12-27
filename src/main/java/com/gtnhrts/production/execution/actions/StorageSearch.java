package com.gtnhrts.production.execution.actions;

import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** 索引只保留物品种类。按实物核对电量或液量后，即使没取到也要换个箱子找。 */
public final class StorageSearch {
    private final Map<ItemKey, Set<BlockPos3>> visited = new HashMap<>();
    private final Predicate<ItemStack> candidate, verify;

    public StorageSearch(Predicate<ItemStack> candidate, Predicate<ItemStack> verify) {
        this.candidate = candidate;
        this.verify = verify;
    }

    public StorageFetchAction inWorkspace(Minecraft mc, int amount) {
        return next(mc, InputOverrideHandler.getPlayerFeet(mc.thePlayer), true, amount);
    }

    public StorageFetchAction nearby(Minecraft mc, BlockPos3 center, int amount) {
        return next(mc, center, false, amount);
    }

    private StorageFetchAction next(Minecraft mc, BlockPos3 center, boolean workspace, int amount) {
        var registry = StationRegistry.get();
        int radius = workspace ? 64 : 16;
        for (var store : registry.getFetchSnapshot(visited).entrySet()) {
            var pos = store.getKey();
            if (pos.distSq(center) > radius * radius && !(workspace && WorldStation.isZeroWalkVirtualStorage(pos))
                    || registry.isAutomationBufferStorage(mc.theWorld, pos)) continue;
            for (var entry : store.getValue().entrySet()) {
                var key = entry.getKey();
                if (entry.getValue() <= 0 || key.isFluid()) continue;
                var sample = ItemKeyAdapter.toStack(key);
                if (sample == null || !candidate.test(sample)
                        || !visited.computeIfAbsent(key, ignored -> new HashSet<>()).add(pos)) continue;
                var action = new StorageFetchAction(pos, Map.of(key, Math.min(entry.getValue(), amount)));
                return verify == null ? action : action.onlyMatching(verify);
            }
        }
        return null;
    }
}
