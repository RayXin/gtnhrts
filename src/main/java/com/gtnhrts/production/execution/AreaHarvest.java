package com.gtnhrts.production.execution;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.features.mining.automation.MineProtection;
import com.gtnhrts.navigation.control.InputOverrideHandler.AimHit;
import com.gtnhrts.navigation.world.ToolSet1710;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;

/** 只有任务明确给出允许破坏的方块时才使用范围工具。 */
public final class AreaHarvest {
    private AreaHarvest() {}

    public enum Tool { HAMMER, EXCAVATOR, LUMBER_AXE }

    public static Tool kind(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return null;
        return switch (stack.getItem().getClass().getName()) {
            case "tconstruct.items.tools.Hammer" -> Tool.HAMMER;
            case "tconstruct.items.tools.Excavator" -> Tool.EXCAVATOR;
            case "tconstruct.items.tools.LumberAxe" -> Tool.LUMBER_AXE;
            default -> null;
        };
    }

    public record Scope(Tool tool, Predicate<BlockPos3> allowed, Predicate<BlockPos3> counts, int limit,
                        Predicate<BlockPos3> affected) {
        public Scope(Tool tool, Predicate<BlockPos3> allowed, Predicate<BlockPos3> counts, int limit) {
            this(tool, allowed, counts, limit, p -> true);
        }

        public Scope(Tool tool, Predicate<BlockPos3> allowed) {
            this(tool, allowed, p -> true, Integer.MAX_VALUE);
        }
    }

    public record Strike(int side, List<BlockPos3> blocks, List<BlockPos3> targets) {}

    static List<BlockPos3> plane(BlockPos3 center, int side, float yaw, int width, int height) {
        boolean facingZ = ((int) Math.floor(yaw / 90.0 + .5) & 1) == 0;
        var result = new ArrayList<BlockPos3>();
        for (int i = -width; i <= width; i++) for (int j = -height; j <= height; j++) {
            result.add(switch (side) {
                case 0, 1 -> facingZ ? center.offset(i, 0, j) : center.offset(j, 0, i);
                case 2, 3 -> center.offset(i, j, 0);
                case 4, 5 -> center.offset(0, j, i);
                default -> throw new IllegalArgumentException("side");
            });
        }
        return result;
    }

    public static Strike check(Minecraft mc, BlockPos3 center, AimHit aim, ItemStack stack, Scope scope) {
        if (scope == null || kind(stack) != scope.tool || aim == null || aim.hit == null
                || mc.thePlayer.isSneaking() || mc.thePlayer.capabilities.isCreativeMode
                || !stack.hasTagCompound() || ToolSet1710.isBrokenOrNearBreaking(stack)) return null;
        var tag = stack.getTagCompound().getCompoundTag("InfiTool");
        int remaining = tag.getInteger("TotalDurability") - tag.getInteger("Damage") - RtsConfig.toolMinDurability;
        int side = aim.hit.sideHit;
        if (side < 0 || side > 5 || remaining < 1) return null;
        var world = mc.theWorld;
        List<BlockPos3> cells;
        if (scope.tool == Tool.LUMBER_AXE) {
            cells = tree(world, center, Math.min(remaining, 128));
            if (cells.isEmpty()) return null;
        } else {
            int width = tag.getBoolean("Width++") ? 2 : 1;
            int height = tag.getBoolean("Height++") ? 2 : 1;
            cells = plane(center, side, aim.rotation.yaw, width, height);
        }
        var blocks = new ArrayList<BlockPos3>();
        var targets = new ArrayList<BlockPos3>();
        for (var p : cells) {
            if (!world.blockExists(p.x, p.y, p.z)) return null;
            if (world.isAirBlock(p.x, p.y, p.z)) continue;
            if (!scope.allowed.test(p)) return null;
            // 同一断面里匠魂不会连带挖掉的异质方块留给下一件工具。
            if (!scope.affected.test(p)) continue;
            if (!safe(mc, p, stack, cells) || blocks.size() >= remaining) return null;
            blocks.add(p);
            if (scope.counts.test(p)) targets.add(p);
        }
        // 探巷的落锤点可以是夹石，采矿配额只计算命中的目标矿。
        if (!blocks.contains(center) || targets.size() > scope.limit) return null;
        return new Strike(side, List.copyOf(blocks), List.copyOf(targets));
    }

    private static boolean safe(Minecraft mc, BlockPos3 p, ItemStack stack, List<BlockPos3> cells) {
        var world = mc.theWorld;
        var b = world.getBlock(p.x, p.y, p.z);
        if (world.getTileEntity(p.x, p.y, p.z) != null || b.getMaterial().isLiquid()
                || !StorageAccessConfig.get().allowsFieldChange(p) || MineProtection.liquidRisk(world, p)
                || !ToolSet1710.canStackHarvestBlock(b, world.getBlockMetadata(p.x, p.y, p.z), stack)) return false;
        var box = mc.thePlayer.boundingBox;
        if (p.y == (int) Math.floor(box.minY) - 1 && p.x + 1 > box.minX && p.x < box.maxX
                && p.z + 1 > box.minZ && p.z < box.maxZ) return false;
        // 同一铲内的上层砂砾也会逐格校验。采面外承重的格子仍留给单格处理。
        if (MineProtection.supportsLoad(world, p)
                && (kind(stack) != Tool.EXCAVATOR || !cells.contains(p.up()))) return false;
        for (var d : ForgeDirection.VALID_DIRECTIONS) {
            var n = p.offset(d.offsetX, d.offsetY, d.offsetZ);
            var next = world.getBlock(n.x, n.y, n.z);
            if (next == Blocks.torch) {
                int supportSide = switch (world.getBlockMetadata(n.x,n.y,n.z)) {
                    case 1 -> 5;
                    case 2 -> 4;
                    case 3 -> 3;
                    case 4 -> 2;
                    default -> 1;
                };
                if (d.ordinal() == supportSide) return false;
            }
            if (next == Blocks.ladder || next == Blocks.wall_sign
                    || next == Blocks.redstone_torch || next == Blocks.lever || next == Blocks.rail) return false;
        }
        return true;
    }

    // 匠魂从树根向同层和上一层的八邻域扩展。每个可能被任选为树顶的点都要满足树冠条件，
    // 否则伐木斧会改用立方体挖掘，连旁边的木结构也可能被砍掉。
    private static List<BlockPos3> tree(World w, BlockPos3 root, int limit) {
        var todo = new ArrayDeque<BlockPos3>();
        var seen = new HashSet<BlockPos3>();
        var wood = new ArrayList<BlockPos3>();
        todo.add(root);
        int top = root.y;
        while (!todo.isEmpty()) {
            var p = todo.remove();
            if (!seen.add(p)) continue;
            if (!w.blockExists(p.x, p.y, p.z)) return List.of();
            if (!w.getBlock(p.x, p.y, p.z).isWood(w, p.x, p.y, p.z)) continue;
            if (wood.size() >= limit) return List.of();
            wood.add(p);
            top = Math.max(top, p.y);
            for (int y = 0; y <= 1; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                todo.add(p.offset(x, y, z));
        }
        for (var p : wood) if (p.y == top) {
            int leaves = 0;
            for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                var n = p.offset(x, y, z);
                if (w.getBlock(n.x, n.y, n.z).isLeaves(w, n.x, n.y, n.z)) leaves++;
            }
            if (leaves < 5) return List.of();
        }
        return wood;
    }
}
