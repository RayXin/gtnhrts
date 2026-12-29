package com.gtnhrts.ai;

import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 按可见物品种类分页，空位置也占一条。只接收仓储权限和网络去重已生效的快照。 */
record StoragePage(int locations, int nextOffset, List<Box> boxes) {
    record Box(BlockPos3 pos, int types, List<Map.Entry<ItemKey, Integer>> items) {}

    static StoragePage read(Map<BlockPos3, Map<ItemKey, Integer>> snapshot,
                            BlockPos3 feet, int radius, int offset, int limit) {
        var positions = snapshot.keySet().stream()
                .filter(p -> !WorldStation.isZeroWalkVirtualStorage(p) && p.distSq(feet) <= radius * radius)
                .sorted(Comparator.comparingDouble((BlockPos3 p) -> p.distSq(feet))
                        .thenComparingInt(p -> p.x).thenComparingInt(p -> p.y).thenComparingInt(p -> p.z))
                .toList();
        var boxes = new ArrayList<Box>();
        int skip = offset, left = limit;
        for (var pos : positions) {
            var stock = snapshot.get(pos);
            int rows = Math.max(1, stock.size());
            if (skip >= rows) {
                skip -= rows;
                continue;
            }
            if (left == 0) return new StoragePage(positions.size(), offset + limit, boxes);
            var items = stock.entrySet().stream().sorted(Map.Entry.comparingByKey(
                    Comparator.comparing((ItemKey k) -> k.registryId).thenComparingInt(k -> k.meta)))
                    .skip(skip).limit(left).toList();
            boxes.add(new Box(pos, stock.size(), items));
            if (rows - skip > left) return new StoragePage(positions.size(), offset + limit, boxes);
            left -= rows - skip;
            skip = 0;
        }
        return new StoragePage(positions.size(), -1, boxes);
    }
}
