package com.gtnhrts.features.mining.automation;

import com.gtnhrts.features.mining.GtnhOreSimulator;
import com.gtnhrts.navigation.command.MiningRequest;
import com.gtnhrts.navigation.command.ScoutScan;
import com.gtnhrts.world.BlockPos3;
import gregtech.common.ores.OreManager;
import net.minecraft.block.Block;
import net.minecraft.block.BlockOre;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 复用 #find 的分帧扫描。GT 矿物按材料区分，跳过小矿和人工放置的矿石。 */
final class MiningTargets {
    private final ScoutScan scan;
    private final ArrayDeque<BlockPos3> candidates = new ArrayDeque<>();
    private final Set<BlockPos3> skipped;
    private boolean refill;

    MiningTargets(MiningRequest request, BlockPos3 feet, Set<BlockPos3> skipped) {
        this.skipped = skipped;
        var materials = new ArrayList<String>();
        var blocks = new ArrayList<String>();
        for (String name : request.names()) {
            if (name.startsWith("ore:")) {
                if (name.length() == 4) throw new IllegalArgumentException("ore:Coal");
                materials.add(name.substring(4));
            } else blocks.add(name);
        }
        boolean anyOre = request.vein() && request.names().isEmpty();
        scan = ScoutScan.mining(blocks,feet,anyOre || !materials.isEmpty()
                ? (b,m) -> ore(b,m,materials) : null,p -> !skipped.contains(p));
    }

    private static boolean ore(Block b, int meta, List<String> names) {
        if (b == null || b == Blocks.air || b == Blocks.stone || b == Blocks.dirt || b == Blocks.gravel
                || b == Blocks.netherrack || b == Blocks.end_stone || b == Blocks.bedrock) return false;
        if (names.isEmpty() && (b instanceof BlockOre || b == Blocks.redstone_ore || b == Blocks.lit_redstone_ore
                || b == Blocks.quartz_ore)) return true;
        try (var info = OreManager.getOreInfo(b,meta)) {
            if (info == null || info.material == null || !info.isNatural || info.isSmall) return false;
            if (names.isEmpty()) return true;
            for (var name : names)
                if (name.equalsIgnoreCase(info.material.getInternalName())
                        || name.equalsIgnoreCase(GtnhOreSimulator.materialDisplayName(info.material))) return true;
            return false;
        }
    }

    boolean matches(World w, BlockPos3 p) {
        return MiningSafety.loaded(w,p) && scan.matches(w.getBlock(p.x,p.y,p.z),w.getBlockMetadata(p.x,p.y,p.z));
    }

    boolean ready(Minecraft mc, BlockPos3 feet) {
        while (!candidates.isEmpty() && (skipped.contains(candidates.peek()) || !matches(mc.theWorld,candidates.peek())))
            candidates.remove();
        if (!candidates.isEmpty()) return true;
        if (refill) {
            scan.restart(feet);
            refill = false;
        }
        scan.advance(mc.theWorld, mc.thePlayer);
        if (!scan.complete()) return false;
        candidates.addAll(scan.candidates());
        refill = true;
        return true;
    }

    BlockPos3 next() { return candidates.poll(); }
}
