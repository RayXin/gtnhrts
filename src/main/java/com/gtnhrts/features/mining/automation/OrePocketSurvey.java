package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/** 扫描实际方块；仅沿相邻目标矿向预测范围外追踪，整次勘探共用每 tick 的探测预算。 */
final class OrePocketSurvey {
    interface Probe { boolean regularOre(int x, int y, int z); }

    private static final int FOLLOW_MARGIN = 8;
    private final int west, east, north, south, bottom, top;
    private int x, y, z;
    private final Set<BlockPos3> regular = new HashSet<>();
    private final Set<BlockPos3> queued = new HashSet<>();
    private final ArrayDeque<BlockPos3> fringe = new ArrayDeque<>();
    BlockPos3 missing;

    OrePocketSurvey(int west, int east, int north, int south, int bottom, int top) {
        this.west = x = west;
        this.east = east;
        this.north = z = north;
        this.south = south;
        this.bottom = y = Math.max(1, bottom);
        this.top = Math.min(254, top);
    }

    boolean scan(int budget, Probe probe) {
        while (budget-- > 0) {
            if (z < south && west < east && bottom <= top) {
                if (probe.regularOre(x, y, z)) record(new BlockPos3(x, y, z));
                if (++y > top) {
                    y = bottom;
                    if (++x == east) {
                        x = west;
                        z++;
                    }
                }
            } else {
                BlockPos3 p = fringe.pollFirst();
                if (p == null) return true;
                if (probe.regularOre(p.x, p.y, p.z)) record(p);
            }
        }
        return (z >= south || west >= east || bottom > top) && fringe.isEmpty();
    }

    private void record(BlockPos3 ore) {
        regular.add(ore);
        if (inside(ore.x, ore.y, ore.z, -1)) return;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos3 p = ore.offset(dx, dy, dz);
                    if (p.y >= 1 && p.y <= 254 && !inside(p.x, p.y, p.z, 0)
                            && inside(p.x, p.y, p.z, FOLLOW_MARGIN) && queued.add(p)) fringe.addLast(p);
                }
            }
        }
    }

    private boolean inside(int x, int y, int z, int margin) {
        return x >= west - margin && x < east + margin && z >= north - margin && z < south + margin
                && y >= bottom - margin && y <= top + margin;
    }

    int count() { return regular.size(); }

    VeinLayerCursor planRoute(MiningArea predicted) {
        if (regular.isEmpty()) return null;
        int west = predicted.west(), east = predicted.east(), north = predicted.north(), south = predicted.south();
        int top = regular.stream().mapToInt(p -> p.y).max().orElseThrow();
        int bottom = Math.max(1,top-2);
        Set<Integer> bands = new HashSet<>();
        for (var p : regular) bands.add((top - p.y)/3);
        while (bottom > 1 && bands.contains((top-bottom+1)/3)) bottom = Math.max(1,bottom-3);
        for (var p : regular) if (p.y >= bottom) {
            west = Math.min(west,p.x);
            east = Math.max(east,p.x+1);
            north = Math.min(north,p.z);
            south = Math.max(south,p.z+1);
        }
        if (bottom <= predicted.top() && top >= predicted.bottom()) {
            bottom = Math.min(bottom,predicted.bottom());
            top = Math.max(top,predicted.top());
        }
        return new VeinLayerCursor(new MiningArea(west,east,north,south,bottom,top));
    }
}
