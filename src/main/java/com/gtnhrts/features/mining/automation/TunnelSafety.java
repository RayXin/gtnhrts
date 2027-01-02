package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 从有顶巷道识别通入宽洞或落差的开口。沿墙补齐侧面，在进入正面洞穴前封住最窄处。 */
final class TunnelSafety {
    interface Terrain {
        boolean air(BlockPos3 pos);
        boolean solid(BlockPos3 pos);
        default boolean structure(BlockPos3 pos) { return false; }
        default boolean torch(BlockPos3 pos) { return false; }
        default boolean passage(BlockPos3 pos) { return false; }
        default boolean open(BlockPos3 pos) { return air(pos) && air(pos.up()); }
    }

    /** 重进矿区时，沿已有火把找回同一排的平底直巷。只认三格宽内的空位，不跨过断崖或实墙。 */
    static List<BlockPos3> litPassage(Terrain world, MiningArea row) {
        if (row.top() <= row.bottom()) return List.of();
        int z = (row.north() + row.south()) >> 1;
        var passage = new ArrayList<BlockPos3>();
        var segment = new ArrayList<BlockPos3>();
        boolean lit = false;
        for (int x = row.west(); x < row.east(); x++) {
            var center = new BlockPos3(x,row.bottom(),z);
            if (!world.solid(center.down()) || !world.solid(new BlockPos3(x,row.top()+1,z))
                    || !(world.air(center) || world.torch(center)) || !world.air(center.up())) {
                if (lit) passage.addAll(segment);
                segment.clear();
                lit = false;
                continue;
            }
            for (int side = row.north(); side < row.south(); side++) {
                if (!world.solid(new BlockPos3(x,row.bottom()-1,side))
                        || !world.solid(new BlockPos3(x,row.top()+1,side))) continue;
                for (int y = row.bottom(); y <= row.top(); y++) {
                    var cell = new BlockPos3(x,y,side);
                    if (world.torch(cell)) lit = true;
                    else if (world.air(cell)) segment.add(cell);
                }
            }
        }
        if (lit) passage.addAll(segment);
        return passage;
    }

    // 天然空洞内没有可挖的方块，仍要沿同一断面检查地面、顶板和两侧。
    static List<BlockPos3> includeOpenCells(Terrain world, MiningArea row, List<BlockPos3> cleared) {
        var face = new ArrayList<>(cleared);
        for (int i=0; i<face.size(); i++) {
            var p = face.get(i);
            if (!row.contains(p.x,p.y,p.z)) continue;
            for (var d : DIRECTIONS) {
                if (d[0] != 0) continue;
                var next = p.offset(0,d[1],d[2]);
                if (row.contains(next.x,next.y,next.z) && !face.contains(next) && world.air(next)) face.add(next);
            }
        }
        return face;
    }

    // 检查整个锤面新露出的侧壁、地板和顶板。已有道路和同一锤挖开的空间不封。
    static List<BlockPos3> openings(Terrain world, List<BlockPos3> cleared) {
        var holes = new java.util.LinkedHashSet<BlockPos3>();
        for (var at : cleared) {
            for (int[] step : DIRECTIONS) {
                var next = at.offset(step[0],step[1],step[2]);
                if (!world.air(next) || world.passage(next) || cleared.contains(next)) continue;
                var beyond = next.offset(step[0],step[1],step[2]);
                if (world.passage(beyond) || cleared.contains(beyond)) continue;
                if (world.air(beyond) || world.structure(beyond) || world.open(next) || world.open(next.down()))
                    holes.add(next);
            }
        }
        return List.copyOf(holes);
    }

    private static final int[][] DIRECTIONS = {{0,1,0},{0,-1,0},{0,0,1},{1,0,0},{0,0,-1},{-1,0,0}};
    private static final int[][] SIDES = {{0,1},{1,0},{0,-1},{-1,0}};

    /** 白天走地表可以借天光，到矿点或进入暗处后必须有自己的火把。 */
    static boolean needsTorch(BlockPos3 feet, BlockPos3 ore, int daylight) {
        return daylight < 11 || ore != null && feet.distSq(ore) <= 25;
    }

    static List<BlockPos3> breach(Terrain world, BlockPos3 feet, BlockPos3 next) {
        if (!world.solid(feet.down()) || !roof(world, feet)) return List.of();
        for (int[] side : SIDES) {
            int dx = side[0], dz = side[1];
            BlockPos3 mouth = feet.offset(dx, 0, dz);
            if (!world.open(mouth) || world.passage(mouth)) continue;
            boolean lateral = world.open(feet.offset(dz, 0, -dx)) || world.open(feet.offset(-dz, 0, dx));
            boolean behind = world.open(feet.offset(-dx, 0, -dz));
            var deep = mouth.offset(dx, 0, dz);
            boolean cavern = chamber(world, deep, dx, dz);
            if (!lateral && behind) {
                boolean cliff = !world.solid(mouth.down()) && !world.solid(mouth.down(2));
                if (!world.passage(deep) && (cliff || cavern)) return wall(world, List.of(mouth), dx, dz);
                continue;
            }
            if (!lateral || behind && wider(world, mouth, dx, dz) || (behind || mouth.equals(next)) && !cavern) continue;
            int first = 0, last = 0;
            while (first > -4 && world.open(mouth.offset((first - 1) * dz, 0, -(first - 1) * dx))) first--;
            while (last < 4 && world.open(mouth.offset((last + 1) * dz, 0, -(last + 1) * dx))) last++;
            boolean cave = cavern;
            List<BlockPos3> column = new ArrayList<>();
            for (int i = first; i <= last; i++) {
                BlockPos3 at = mouth.offset(i * dz, 0, -i * dx);
                var beyond = at.offset(dx, 0, dz);
                if (world.passage(beyond)) { cave = false; break; }
                if (world.open(beyond) && (world.air(beyond.up(2)) || !world.solid(beyond.down())
                        || i == first && world.open(beyond.offset(-dz, 0, dx))
                        || i == last && world.open(beyond.offset(dz, 0, -dx)))) cave = true;
                column.add(at);
            }
            if (!cave || column.stream().anyMatch(world::passage)) continue;
            column.sort(Comparator.comparingDouble(feet::distSq));
            return wall(world, column, dx, dz);
        }
        return List.of();
    }

    /** 低矮洞穴至少连续两排变宽，单排横向贯通可能只是交叉巷道。 */
    private static boolean chamber(Terrain world, BlockPos3 p, int dx, int dz) {
        if (!world.open(p) || !wider(world, p, dx, dz)) return false;
        var far = p.offset(dx, 0, dz);
        return world.air(p.up(2)) || !world.solid(p.down()) || world.open(far) && wider(world, far, dx, dz);
    }

    private static boolean wider(Terrain world, BlockPos3 p, int dx, int dz) {
        return world.open(p.offset(-dz, 0, dx)) || world.open(p.offset(dz, 0, -dx));
    }

    private static List<BlockPos3> wall(Terrain world, List<BlockPos3> columns, int dx, int dz) {
        List<BlockPos3> seal = new ArrayList<>();
        for (var at : columns) {
            seal.add(at);
            seal.add(at.up());
            // 只补到巷道顶。顶板外侧的空格已经隔断，站在里面无法点击。
            for (int i = 2; i < 4 && world.air(at.up(i)) && !world.solid(at.offset(-dx, i, -dz)); i++)
                seal.add(at.up(i));
        }
        return seal;
    }

    private static boolean roof(Terrain world, BlockPos3 feet) {
        return world.solid(feet.up(2)) || world.solid(feet.up(3)) || world.solid(feet.up(4));
    }
}
