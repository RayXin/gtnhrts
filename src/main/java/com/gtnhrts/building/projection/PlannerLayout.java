package com.gtnhrts.building.projection;

import com.gtnhrts.compat.GtnhPlannerCompat.PlannerLineSnapshot;
import com.gtnhrts.world.BlockPos3;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 压缩图纸的空白像素，保留节点行列关系。重复设备沿 Z 排列，给布线和操作留出空位。 */
public final class PlannerLayout {
    private PlannerLayout() {}

    /** 相邻的压缩机直接把空气单元送入反应釜。反应釜输出面留给后续设备。 */
    public static void linkAirCells(List<GhostProjection> batch) {
        if (batch.size() != 2 || !batch.get(0).pos.offset(1, 0, 0).equals(batch.get(1).pos)
                || batch.get(1).setup == null || batch.get(1).setup.circuit != 1)
            throw new IllegalArgumentException(zhEn("请检查压缩机和反应釜的顺序", "Check compressor and reactor order"));
        batch.get(0).setup = new BlueprintSetup(-1, false, true, true, null,
                ForgeDirection.EAST, List.of(), List.of());
    }

    public static List<GhostProjection> arrange(PlannerLineSnapshot line, BlockPos3 origin, int spacing,
                                                World world, ForgeDirection facing) {
        if (line == null || line.isEmpty()) throw new IllegalArgumentException(zhEn("Planner 中没有可建造的机器", "No buildable machines in Planner"));
        if (spacing < 1 || spacing > 8 || facing == null || facing == ForgeDirection.UNKNOWN || facing.offsetY != 0)
            throw new IllegalArgumentException(zhEn("请指定水平朝向和 1 至 8 格间距", "Choose a horizontal facing and spacing of 1 to 8"));
        List<Integer> columns = line.layout.stream().map(m -> m.layoutX).distinct().sorted().toList();
        List<Integer> rows = line.layout.stream().map(m -> m.layoutY).distinct().sorted().toList();
        List<GhostProjection> batch = new ArrayList<>();
        Set<BlockPos3> occupied = new HashSet<>();
        int count = 0, dimension = world.provider.dimensionId;
        int rotation = MultiblockStructureExtractor.rotation(facing);
        for (var machine : line.layout) {
            if (machine.itemKey == null || machine.machineStack == null)
                throw new IllegalArgumentException(zhEn("请提供完整的多方块蓝图 ", "A complete structure blueprint is required for ") + machine.displayName);
            if (machine.requiredCount > 256 - count)
                throw new IllegalArgumentException(zhEn("请把产线拆分为不超过 256 台的区域", "Split the layout into areas of up to 256 machines"));
            count += machine.requiredCount;
            var structure = machine.multiblock || MultiblockStructureExtractor.isConstructable(machine.machineStack)
                    ? MultiblockStructureExtractor.completeStructure(machine.machineStack, world) : null;
            if (structure != null && machine.circuitNumber > 0)
                throw new IllegalArgumentException(zhEn("请先核对多方块机器的电路位置 ", "Check the circuit location for ") + machine.displayName);
            if ((long) machine.requiredCount * (structure == null ? 1 : structure.blocks.size()) > 4096 - batch.size())
                throw new IllegalArgumentException(zhEn("布局超过 4096 格，请分区建造", "Split the layout into areas of up to 4096 blocks"));
            int x = columns.indexOf(machine.layoutX) * spacing;
            int z = rows.indexOf(machine.layoutY) * spacing;
            for (int i = 0; i < machine.requiredCount; i++) {
                var p = origin.offset(x, 0, z);
                if (structure != null) {
                    p = p.up(structure.recommendedLiftY());
                    String label = MultiblockStructureExtractor.multiblockGroupPrefix() + line.planName;
                    var parts = structure.projections(p, rotation, label, dimension);
                    while (parts.stream().anyMatch(g -> occupied.contains(g.pos))) {
                        p = p.offset(0, 0, spacing);
                        if (origin.distSq(p) > 96 * 96)
                            throw new IllegalArgumentException(zhEn("布局过长，请分区建造", "Split the long layout into smaller areas"));
                        parts = structure.projections(p, rotation, label, dimension);
                    }
                    parts.forEach(g -> occupied.add(g.pos));
                    batch.addAll(parts);
                    z = p.z - origin.z + spacing;
                    continue;
                }
                while (!occupied.add(p)) p = p.offset(0, 0, spacing);
                GhostProjection projection = new GhostProjection(p, machine.itemKey, machine.machineStack,
                        facing, line.planName, dimension);
                if (machine.circuitNumber > 0)
                    projection.setup = new BlueprintSetup(machine.circuitNumber, false, false, null, null,
                            facing.getOpposite(), List.of(), List.of());
                batch.add(projection);
            }
        }
        return batch;
    }
}
