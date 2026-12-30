package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** 从最上面的矿层向四边探掘。探巷末端用于确认边界，下面各层只采矿脉所在的矩形。 */
record VeinOutline(MiningArea ore, List<Face> pilot) {
    record Face(BlockPos3 center, boolean alongX) {}
    enum Cell { STONE, ORE, OTHER_ORE, SOIL, OPEN, BARRIER }

    static VeinOutline measure(Set<BlockPos3> targets, BlockPos3 feet, Function<BlockPos3, Cell> sample) {
        int top = targets.stream().mapToInt(p -> p.y).max().orElseThrow();
        Set<Integer> bands = new HashSet<>();
        for (var p : targets) bands.add((top - p.y) / 3);
        int bottom = Math.max(1, top - 2);
        while (bottom > 1 && bands.contains((top - bottom + 1) / 3)) bottom = Math.max(1, bottom - 3);

        var start = targets.stream().filter(p -> p.y == top)
                .min(Comparator.comparingDouble((BlockPos3 p) -> p.distSq(feet))
                        .thenComparingInt(p -> p.z).thenComparingInt(p -> p.x)).orElseThrow();
        var origin = start.down(top > 1 ? 1 : 0);
        var probes = new ArrayList<Face>();
        var edges = new HashSet<BlockPos3>();
        for (var p : targets) if (p.y >= bottom) edges.add(p);
        for (int[] dir : new int[][]{{0, 1}, {0, -1}, {1, 0}, {-1, 0}}) {
            int dx = dir[0], dz = dir[1];
            int stone = 0;
            for (int step = 1; stone < 3; step++) {
                var center = origin.offset(step * dx, 0, step * dz);
                boolean allStone = true, solid = false, blocked = false;
                for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
                    var p = center.offset(i * dz, j, i * dx);
                    var cell = sample.apply(p);
                    if (cell == Cell.ORE) edges.add(p);
                    if (cell == Cell.BARRIER) blocked = true;
                    if (cell != Cell.STONE) allStone = false;
                    if (cell != Cell.OPEN) solid = true;
                }
                if (blocked || !solid) break;
                probes.add(new Face(center, dx != 0));
                stone = allStone ? stone + 1 : 0;
            }
        }
        int west = edges.stream().mapToInt(p -> p.x).min().orElseThrow();
        int east = edges.stream().mapToInt(p -> p.x).max().orElseThrow() + 1;
        int north = edges.stream().mapToInt(p -> p.z).min().orElseThrow();
        int south = edges.stream().mapToInt(p -> p.z).max().orElseThrow() + 1;
        return new VeinOutline(new MiningArea(west, east, north, south, bottom, top), List.copyOf(probes));
    }
}
