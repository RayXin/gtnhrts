package com.gtnhrts.features.mining.automation;

import com.gtnhrts.features.mining.GtnhOreSimulator;
import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.features.mining.VeinSurvey;
import com.gtnhrts.features.mining.math.GtnhOreSimMath.VeinRoll;
import com.gtnhrts.world.BlockPos3;
import gregtech.common.ores.OreManager;
import net.minecraft.block.Block;
import net.minecraft.world.World;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/** 有放矿记录时使用整条矿脉的范围。否则沿相邻区块收集同一矿层，在完整外接矩形内开采。 */
final class VeinOutline {
    enum Cell { STONE, ORE, OTHER_ORE, SOIL, OPEN, BARRIER }
    private final BlockPos3 start;
    private final Set<VeinSurvey.Cell> visited = new HashSet<>();
    private final ArrayDeque<VeinSurvey.Cell> queue = new ArrayDeque<>();
    private int west, east, north, south, bottom, top;
    private MiningArea generated;
    private MiningArea measured;
    private Path directory;
    private String ore;
    private BlockPos3 missing;

    VeinOutline(BlockPos3 start) {
        this.start = start;
        west = east = start.x;
        north = south = start.z;
        bottom = top = start.y;
        enqueue(VeinSurvey.Cell.at(start.x,start.z));
    }

    static MiningArea generated(VeinRoll roll) {
        return new MiningArea(roll.veinWestX,roll.veinEastX,roll.veinNorthZ,roll.veinSouthZ,
                Math.max(1,roll.veinMinY - 1), Math.min(254,roll.veinMinY + 7));
    }

    static MiningArea prediction(World world, BlockPos3 start) {
        var mgr = MiningManager.get();
        if (!mgr.hasSeed()) return null;
        try (var info = OreManager.getOreInfo(world,start.x,start.y,start.z)) {
            if (info == null || info.material == null || info.isSmall || !info.isNatural) return null;
            int id = info.material.getId();
            for (var result : GtnhOreSimulator.findNearestVeins(mgr.getActiveSeed(),world.provider.dimensionId,
                    GtnhOreSimulator.getDimensionName(world),start.x,start.z,4,"",81,world)) {
                var v = result.roll.vein;
                if (v.primaryId != id && v.secondaryId != id && v.betweenId != id && v.sporadicId != id) continue;
                var box = generated(result.roll);
                if (box.contains(start.x,start.y,start.z)) return box;
            }
        }
        return null;
    }

    private void enqueue(VeinSurvey.Cell cell) {
        if (visited.add(cell)) queue.addLast(cell);
    }

    private Predicate<BlockPos3> family;
    boolean scan(World world) {
        if (family == null) {
            generated = prediction(world,start);
            if (generated != null) return true;
            directory = MiningManager.get().veinMeasurements(world.provider.dimensionId);
            var block = world.getBlock(start.x,start.y,start.z);
            ore = Block.blockRegistry.getNameForObject(block) + "@" + world.getBlockMetadata(start.x,start.y,start.z);
            measured = VeinMeasurement.read(directory,start,ore);
            if (measured != null) return true;
            family = VeinSurvey.family(world,start);
        }
        if (!scan(cell -> GtnhOreSimulator.isSurveyChunkLoaded(world,cell.x() << 4,cell.z() << 4),family)) return false;
        new VeinMeasurement(start,ore,area()).save(directory);
        return true;
    }

    // 一次只读一个区块里可能与起点同属九层矿带的高度。
    boolean scan(Predicate<VeinSurvey.Cell> loaded, Predicate<BlockPos3> matches) {
        var cell = queue.getFirst();
        int x0 = cell.x() << 4, z0 = cell.z() << 4;
        if (!loaded.test(cell)) {
            missing = new BlockPos3(x0+8,start.y,z0+8);
            return false;
        }
        missing = null;
        queue.removeFirst();
        boolean found = false;
        for (int y = Math.max(1,start.y-8); y <= Math.min(254,start.y+8); y++)
            for (int x = x0; x < x0+16; x++) for (int z = z0; z < z0+16; z++) {
                if (!matches.test(new BlockPos3(x,y,z))) continue;
                found = true;
                west = Math.min(west,x);
                east = Math.max(east,x);
                north = Math.min(north,z);
                south = Math.max(south,z);
                top = Math.max(top,y);
                bottom = Math.min(bottom,y);
            }
        if (found) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            enqueue(new VeinSurvey.Cell(cell.x()+dx,cell.z()+dz));
        return queue.isEmpty();
    }

    BlockPos3 missing() { return missing; }
    boolean predicted() { return generated != null; }
    MiningArea area() {
        if (generated != null) return generated;
        if (measured != null) return measured;
        if (!queue.isEmpty()) throw new IllegalStateException("survey incomplete");
        return new MiningArea(west,east+1,north,south+1,Math.max(1,top - (top-bottom)/3*3 - 2),top);
    }
}
