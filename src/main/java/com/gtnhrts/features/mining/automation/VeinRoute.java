package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;

import java.util.Collection;
import java.util.Comparator;
import java.util.function.Predicate;

/** 先开采人能直接碰到的上层矿石，最后才动脚边的地面。 */
final class VeinRoute {
    private VeinRoute() {}

    record Step(BlockPos3 pos, boolean headroom) {}

    /** 从旧巷道重新开工时，只允许移开紧贴露头、挡住视线的单格侧壁。 */
    static boolean sideWall(BlockPos3 feet, BlockPos3 ore, BlockPos3 wall) {
        return wall.y == ore.y && wall.y >= feet.y && wall.y <= feet.y + 3
                && wall.distSq(ore) == 1 && feet.distSq(wall) < feet.distSq(ore)
                && feet.up().distSq(ore) <= 25;
    }

    static Step next(BlockPos3 feet, Collection<BlockPos3> exposed,
                     Predicate<BlockPos3> reachable, Predicate<BlockPos3> canClear) {
        var ordered = exposed.stream().sorted(Comparator
                .<BlockPos3, Boolean>comparing(p -> p.y < feet.y)
                .thenComparingDouble(p -> feet.up().distSq(p))).toList();
        if (ordered.isEmpty()) return null;
        for (var p : ordered) {
            if (p.distSq(feet) > 49 || !reachable.test(p)) continue;
            // 先给下一级台阶留出落脚和回跳的净高，避免掉落物卡在矮洞里。
            if (p.y == feet.y - 1 && canClear.test(p.up(2)) && reachable.test(p.up(2)))
                return new Step(p.up(2), true);
            return new Step(p, false);
        }

        // 露头与玩家之间恰好少一格净高时，才考虑打通这一格。保留巷道封口。
        for (var ore : ordered) {
            if (Math.abs(ore.y - feet.y) > 1 || ore.distSq(feet) > 13) continue;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (Math.abs(dx) + Math.abs(dz) != 1) continue;
                var next = feet.offset(dx, 0, dz);
                if (next.distSq(ore) >= feet.distSq(ore) || next.distSq(ore) > 5) continue;
                if (canClear.test(next.up()) && reachable.test(next.up())) return new Step(next.up(), true);
            }
        }
        return new Step(ordered.get(0), false);
    }

    /** 两块矿只在棱上相接时，尝试从侧面清掉夹在中间的一格。 */
    static Step corner(BlockPos3 feet, Collection<BlockPos3> hidden, Predicate<BlockPos3> canOpen) {
        for (var ore : hidden) {
            if (ore.y < feet.y || ore.y > feet.y + 2 || ore.distSq(feet) > 25) continue;
            for (int axis : new int[]{-1, 1}) {
                var wall = ore.offset(axis, 0, 0);
                if (canOpen.test(wall)) return new Step(wall, true);
                wall = ore.offset(0, 0, axis);
                if (canOpen.test(wall)) return new Step(wall, true);
            }
        }
        return null;
    }

    /** 拾取范围内找一个有实心地面、只需清理一列天然岩石的站位。先开上半格。 */
    static BlockPos3 pickupAccess(BlockPos3 feet, BlockPos3 drop, Predicate<BlockPos3> floor,
                                 Predicate<BlockPos3> open, Predicate<BlockPos3> rock, Predicate<BlockPos3> reachable) {
        BlockPos3 best = null;
        double score = Double.POSITIVE_INFINITY;
        for (int dy = 0; dy >= -2; dy--) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var stand = drop.offset(dx, dy, dz);
            if (Math.abs(stand.y - feet.y) > 1 || stand.distSq(feet) > 20 || !floor.test(stand.down())) continue;
            boolean head = !open.test(stand.up()), foot = !open.test(stand);
            if (!head && !foot || head && !rock.test(stand.up()) || foot && !rock.test(stand)) continue;
            var first = head ? stand.up() : stand;
            double cost = (head && foot ? 30 : 0) + stand.distSq(feet) + 2 * Math.abs(stand.y - feet.y);
            if (cost < score && reachable.test(first)) {
                best = first;
                score = cost;
            }
        }
        return best;
    }

    static BlockPos3 clearance(BlockPos3 feet, BlockPos3 drop, Predicate<BlockPos3> clear) {
        if (drop.y > feet.y && clear.test(feet.up(2))) return feet.up(2);
        int level = drop.y > feet.y ? 2 : 1;
        for (int offset = 1; offset <= 2; offset++) {
            int dx = Integer.signum(drop.x - feet.x) * offset;
            int dz = Integer.signum(drop.z - feet.z) * offset;
            for (var p : java.util.List.of(feet.offset(dx, level, 0), feet.offset(0, level, dz))) {
                if (p.distSq(drop) < feet.up(level).distSq(drop) && clear.test(p)) return p;
            }
        }
        return null;
    }
}
