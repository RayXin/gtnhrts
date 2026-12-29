package com.gtnhrts.production.execution.actions;

import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.GtnhToolMatcher;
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
    private final boolean preferTinkers;

    public StorageSearch(Predicate<ItemStack> candidate, Predicate<ItemStack> verify) {
        this(candidate, verify, false);
    }

    private StorageSearch(Predicate<ItemStack> candidate, Predicate<ItemStack> verify, boolean preferTinkers) {
        this.candidate = candidate;
        this.verify = verify;
        this.preferTinkers = preferTinkers;
    }

    public static StorageSearch forTool(Predicate<ItemStack> matches) {
        // 仓储索引里的匠魂材料签名没有当前耐久，开箱后要核对实物。
        return new StorageSearch(matches, matches.and(GtnhToolMatcher::readyForWork), true);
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
        BlockPos3 firstPos = null;
        ItemKey firstKey = null;
        int firstAmount = 0;
        for (var store : registry.getFetchSnapshot(visited).entrySet()) {
            var pos = store.getKey();
            if (pos.distSq(center) > radius * radius && !(workspace && WorldStation.isZeroWalkVirtualStorage(pos))
                    || registry.isAutomationBufferStorage(mc.theWorld, pos)) continue;
            for (var entry : store.getValue().entrySet()) {
                var key = entry.getKey();
                if (entry.getValue() <= 0 || key.isFluid()) continue;
                var sample = ItemKeyAdapter.toStack(key);
                if (sample == null || !candidate.test(sample) || visited.getOrDefault(key, Set.of()).contains(pos))
                    continue;
                if (!preferTinkers || GtnhToolMatcher.isTinkersTool(sample))
                    return take(pos, key, Math.min(entry.getValue(), amount));
                if (firstKey == null) {
                    firstPos = pos;
                    firstKey = key;
                    firstAmount = Math.min(entry.getValue(), amount);
                }
            }
        }
        return firstKey == null ? null : take(firstPos, firstKey, firstAmount);
    }

    private StorageFetchAction take(BlockPos3 pos, ItemKey key, int count) {
        visited.computeIfAbsent(key, ignored -> new HashSet<>()).add(pos);
        var action = new StorageFetchAction(pos, Map.of(key, count));
        return verify == null ? action : action.onlyMatching(verify);
    }
}
