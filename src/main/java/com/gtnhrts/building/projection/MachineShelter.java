package com.gtnhrts.building.projection;

import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.MetaTileEntity;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** GT5U 除正上方外，还会检查四个侧面的降雨高度。 */
final class MachineShelter {
    private MachineShelter() {}

    static boolean exposed(BlockPos3 p, ToIntFunction<BlockPos3> rainHeight) {
        if (rainHeight.applyAsInt(p) < p.y + 2) return true;
        for (var face : ForgeDirection.VALID_DIRECTIONS) {
            if (face.offsetY == 0 && rainHeight.applyAsInt(p.offset(face.offsetX, 0, face.offsetZ)) < p.y + 1)
                return true;
        }
        return false;
    }

    static boolean needed(World w, GhostProjection g) {
        if (w.provider.hasNoSky || !"gregtech:gt.blockmachines".equals(g.itemKey.registryId)) return false;
        int id = g.itemKey.meta;
        // BaseMetaTileEntity 仅在机器有 EU 储能时检查淋雨。焦炉也继承了返回 true 的 willExplodeInRain。
        if (id <= 0 || id >= GregTechAPI.METATILEENTITIES.length
                || !(GregTechAPI.METATILEENTITIES[id] instanceof MetaTileEntity machine)
                || !machine.willExplodeInRain() || machine.maxEUStore() <= 0) return false;
        var biome = w.getBiomeGenForCoords(g.pos.x, g.pos.z);
        return biome.rainfall > 0 && (biome.canSpawnLightningBolt() || biome.getEnableSnow())
                && exposed(g.pos, p -> w.getPrecipitationHeight(p.x, p.z));
    }

    static List<GhostProjection> design(World w, List<GhostProjection> machines) {
        Set<BlockPos3> occupied = new HashSet<>();
        Set<BlockPos3> roof = new LinkedHashSet<>();
        for (var g : machines) {
            occupied.add(g.pos);
            if (!needed(w, g)) continue;
            for (var face : ForgeDirection.VALID_DIRECTIONS) if (face.offsetY == 0)
                occupied.add(g.pos.offset(face.offsetX, 0, face.offsetZ));
        }
        for (var g : machines) {
            if (!needed(w, g)) continue;
            boolean supported = false;
            List<BlockPos3> span = new ArrayList<>();
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                var p = g.pos.offset(x, 3, z);
                if (!w.blockExists(p.x, p.y, p.z)) throw new IllegalArgumentException(zhEn("雨棚位置未加载 ", "Shelter area not loaded at ") + p);
                if (roof.contains(p) || w.getBlock(p.x, p.y, p.z).isNormalCube()) supported = true;
                else span.add(p);
            }
            if (!supported) {
                var corner = span.stream().filter(p -> !occupied.contains(p.down(3))
                        && w.getBlock(p.x, p.y - 4, p.z).isNormalCube()
                        && w.getTileEntity(p.x, p.y - 4, p.z) == null
                        && w.isAirBlock(p.x, p.y - 3, p.z) && w.isAirBlock(p.x, p.y - 2, p.z)
                        && w.isAirBlock(p.x, p.y - 1, p.z)).findFirst().orElseThrow(() ->
                        new IllegalArgumentException(zhEn("没有安全的雨棚支点，请更换位置 ", "No safe roof support near ") + g.pos));
                for (int i = 3; i >= 1; i--) roof.add(corner.down(i));
            }
            roof.addAll(span);
        }
        if (roof.isEmpty()) return List.of();
        var stone = new ItemStack(Blocks.cobblestone);
        var key = ItemKeyAdapter.fromStack(stone);
        return roof.stream().map(p -> new GhostProjection(p, key, stone, ForgeDirection.UNKNOWN,
                zhEn("机器雨棚", "Machine shelter"), w.provider.dimensionId)).toList();
    }
}
