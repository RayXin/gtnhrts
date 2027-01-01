package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** 在相通的巷道里选一个能照亮最多暗格的落点。火把亮度 14，走六格后仍有 8。 */
final class MineLighting {
    static final int SAFE_LIGHT = 8;
    private static final int RANGE = 14 - SAFE_LIGHT;
    private static final int[][] SIDES = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};

    interface Floor {
        boolean clear(BlockPos3 pos);
        boolean support(BlockPos3 pos);
        boolean spawnable(BlockPos3 pos);
        int light(BlockPos3 pos);
    }

    private record Site(BlockPos3 pos, int coverage, int distance) {}

    static BlockPos3 choose(Floor floor, BlockPos3 feet, Predicate<BlockPos3> reachable) {
        return choose(floor,feet,reachable,p -> true);
    }

    static BlockPos3 choose(Floor floor, BlockPos3 feet, Predicate<BlockPos3> reachable,
                            Predicate<BlockPos3> workArea) {
        var area = connected(floor, feet);
        var dark = new ArrayList<BlockPos3>();
        var lights = new HashMap<BlockPos3, Integer>();
        for (var p : area.keySet()) {
            int light = floor.light(p);
            lights.put(p, light);
            if (light < SAFE_LIGHT && workArea.test(p) && floor.spawnable(p)) dark.add(p);
        }
        if (dark.isEmpty()) return null;

        // 光只沿连通的空气格传播，拐角处不能用穿墙的直线距离估算。
        var air = new HashSet<>(area.keySet());
        for (var p : area.keySet()) air.add(p.up());
        // 远处刚出现暗格时，先向前走到可以把火把放在明暗交界的位置。
        boolean near = dark.stream().anyMatch(p -> area.get(p) <= 3);
        var sites = new ArrayList<Site>();
        for (var p : area.keySet()) {
            if (!workArea.test(p) || feet.distSq(p) > 25 || !near && lights.get(p) > SAFE_LIGHT) continue;
            var distances = lightPaths(air, p);
            int coverage = 0, distance = 0;
            for (var cell : dark) {
                Integer d = distances.get(cell);
                if (d == null) continue;
                coverage++;
                distance += d;
            }
            if (coverage > 0) sites.add(new Site(p, coverage, distance));
        }
        // 覆盖数相同时，优先贴近暗端，减少和已有火把的重叠。
        sites.sort(Comparator.comparingInt(Site::coverage).reversed()
                .thenComparingInt(site -> lights.get(site.pos)).thenComparingInt(Site::distance));
        for (var site : sites) if (reachable.test(site.pos)) return site.pos;
        return null;
    }

    private static Map<BlockPos3, Integer> lightPaths(Set<BlockPos3> air, BlockPos3 origin) {
        var distances = new HashMap<BlockPos3, Integer>();
        var queue = new ArrayDeque<BlockPos3>();
        distances.put(origin, 0);
        queue.add(origin);
        while (!queue.isEmpty()) {
            var p = queue.removeFirst();
            int step = distances.get(p) + 1;
            if (step > RANGE) continue;
            for (int d = 0; d < 6; d++) {
                var q = d < 4 ? p.offset(SIDES[d][0], 0, SIDES[d][1]) : d == 4 ? p.up() : p.down();
                if (air.contains(q) && distances.putIfAbsent(q, step) == null) queue.addLast(q);
            }
        }
        return distances;
    }

    private static Map<BlockPos3, Integer> connected(Floor floor, BlockPos3 feet) {
        var seen = new LinkedHashMap<BlockPos3, Integer>();
        var pending = new ArrayDeque<BlockPos3>();
        seen.put(feet, 0);
        pending.add(feet);
        while (!pending.isEmpty()) {
            var p = pending.removeFirst();
            int step = seen.get(p) + 1;
            if (step > RANGE) continue;
            for (var side : SIDES) {
                var at = p.offset(side[0], 0, side[1]);
                if (seen.containsKey(at)) continue;
                if (!floor.clear(at)) {
                    if (!floor.clear(p.up(2))) continue;
                    at = at.up();
                } else if (!floor.support(at.down())) {
                    if (!floor.clear(at.up())) continue;
                    at = at.down();
                }
                if (seen.containsKey(at) || !floor.support(at.down()) || !floor.clear(at) || !floor.clear(at.up())) continue;
                seen.put(at, step);
                pending.addLast(at);
            }
        }
        return seen;
    }
}
