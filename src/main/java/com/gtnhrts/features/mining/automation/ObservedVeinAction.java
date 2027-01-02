package com.gtnhrts.features.mining.automation;

import com.gtnhrts.production.execution.AreaHarvest;
import gregtech.api.enums.StoneType;
import gregtech.common.ores.OreManager;
import com.gtnhrts.features.survival.FieldAction;
import com.gtnhrts.features.survival.WorkSupplies;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.actions.CollectDropsAction;
import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.block.BlockOre;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.LinkedHashSet;
import java.util.Set;
import static com.gtnhrts.client.RtsI18n.zhEn;

/** 从已加载的露头沿相邻矿石推进。只清理阻挡开采或拾取的天然岩石。 */
public final class ObservedVeinAction implements FieldAction {
    private static final int CONFIRM_TICKS = 10;
    private final int limit;
    private BlockPos3 start;
    private final java.util.ArrayDeque<BlockPos3> alternatives = new java.util.ArrayDeque<>();
    private final OreQuota quota;
    private final Set<BlockPos3> seen = new LinkedHashSet<>(), pending = new LinkedHashSet<>();
    private final Set<BlockPos3> obstructed = new LinkedHashSet<>();
    private final Set<BlockPos3> sealed = new java.util.HashSet<>();
    private BlockPos3 target;
    private MineBlockAction breaking;
    private java.util.List<BlockPos3> cleared = java.util.List.of();

    public java.util.List<BlockPos3> clearedArea(World world) {
        return breaking == null ? cleared : breaking.clearedArea(world);
    }
    private boolean headroom;
    private CollectDropsAction pickup;
    private BlockPos3 dropSource;
    private BlockPos3 waitingDrop;
    private boolean finalSweep;
    private int mined, skipped, ticks, clearances, stranded, confirmTicks;
    private String problem = "";

    private ObservedVeinAction(BlockPos3 start, int limit, OreQuota quota) {
        if (start == null || limit < 1 || limit > 4096) throw new IllegalArgumentException("vein");
        this.quota = quota;
        this.limit = limit;
        this.start = start;
        seen.add(start);
        pending.add(start);
    }

    public void preserve(MineProtection protection) { protection.protectSeal(sealed); }

    static boolean ore(World world, BlockPos3 pos) {
        if (!world.blockExists(pos.x, pos.y, pos.z)) return false;
        return ore(world.getBlock(pos.x,pos.y,pos.z), world.getBlockMetadata(pos.x,pos.y,pos.z));
    }

    static boolean ore(Block block, int meta) {
        if (block instanceof BlockOre || block == Blocks.redstone_ore || block == Blocks.lit_redstone_ore
                || block == Blocks.quartz_ore) return true;
        try (var info = OreManager.getOreInfo(block,meta)) {
            return info != null && info.material != null && info.isNatural;
        }
    }

    private static boolean exposed(World world, BlockPos3 pos) {
        for (var d : ForgeDirection.VALID_DIRECTIONS) {
            var n = pos.offset(d.offsetX, d.offsetY, d.offsetZ);
            if (world.blockExists(n.x, n.y, n.z) && world.isAirBlock(n.x, n.y, n.z)) return true;
        }
        return false;
    }

    public static ObservedVeinAction find(Minecraft mc, BlockPos3 requested, int limit) {
        return find(mc, requested, limit, null);
    }

    public static ObservedVeinAction gather(Minecraft mc, BlockPos3 start, int limit, ItemKey item, boolean smelt, int count) {
        var quota = new OreQuota(item, smelt, count);
        quota.enough(mc.thePlayer.inventory.mainInventory);
        return find(mc, start, limit, quota);
    }

    private static ObservedVeinAction find(Minecraft mc, BlockPos3 requested, int limit, OreQuota quota) {
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var world = mc.theWorld;
        if (requested != null) return feet.distSq(requested) <= 32 * 32 && ore(world, requested)
                && exposed(world, requested) ? new ObservedVeinAction(requested, limit, quota) : null;
        var candidates = new java.util.ArrayList<BlockPos3>();
        for (int dx = -12; dx <= 12; dx++) for (int dz = -12; dz <= 12; dz++) for (int dy = -6; dy <= 6; dy++) {
            var at = feet.offset(dx, dy, dz);
            if (feet.distSq(at) <= 144 && ore(world, at) && exposed(world, at) && !unsafe(world, feet, at))
                candidates.add(at);
        }
        candidates.sort(java.util.Comparator.comparingDouble(feet::distSq));
        if (quota != null) candidates.removeIf(at -> !quota.matches(world, at));
        if (candidates.isEmpty()) return null;
        var first = candidates.get(0);
        for (var at : candidates) {
            if (feet.distSq(at) > 36) break;
            if (InputOverrideHandler.findReachableBlockHit(mc, at) != null) {
                first = at;
                break;
            }
        }
        var vein = new ObservedVeinAction(first, limit, quota);
        candidates.remove(first);
        candidates.stream().limit(11).forEach(vein.alternatives::add);
        return vein;
    }

    private static boolean unsafe(World world, BlockPos3 feet, BlockPos3 pos) {
        return feet.down().equals(pos) || MineProtection.liquidRisk(world, pos)
                || !StorageAccessConfig.get().allowsFieldChange(pos)
                || pos.y < feet.y - 1 || pos.y < feet.y && !world.getBlock(pos.x, pos.y - 1, pos.z).isNormalCube()
                || MineProtection.supportsLoad(world, pos);
    }

    private boolean rock(World w, BlockPos3 p) {
        return !sealed.contains(p) && hostRock(w, p);
    }

    static boolean hostRock(World w, BlockPos3 p) {
        var b = w.getBlock(p.x, p.y, p.z);
        if (w.getTileEntity(p.x, p.y, p.z) != null) return false;
        return hostRock(b, w.getBlockMetadata(p.x, p.y, p.z));
    }

    static boolean hostRock(Block b, int meta) {
        if (b == Blocks.stone || b == Blocks.netherrack || b == Blocks.end_stone) return true;
        if (meta == 0 && "BiomesOPlenty:ashStone".equals(Block.blockRegistry.getNameForObject(b))) return true;
        return !(b instanceof BlockOre) && b.getMaterial() == Material.rock && StoneType.findStoneType(b,meta) != null;
    }

    private BlockPos3 sideWall(Minecraft mc, BlockPos3 feet, BlockPos3 ore) {
        var world = mc.theWorld;
        var hit = world.rayTraceBlocks(InputOverrideHandler.getEyePosition(mc.thePlayer),
                net.minecraft.util.Vec3.createVectorHelper(ore.x + .5, ore.y + .5, ore.z + .5), true);
        if (hit == null) return null;
        var wall = new BlockPos3(hit.blockX, hit.blockY, hit.blockZ);
        if (!VeinRoute.sideWall(feet, ore, wall) || !rock(world, wall) || unsafe(world, feet, wall)
                || obstructed.contains(wall) || world.getBlock(wall.x, wall.y + 1, wall.z) == Blocks.torch
                || InputOverrideHandler.findReachableBlockHit(mc, wall) == null) return null;
        return wall;
    }

    // 隔墙两边必须分别是挖过的矿格和还在的矿石。保留隔开其他空腔的墙。
    private boolean connects(World world, BlockPos3 wall, BlockPos3 feet) {
        if (wall.y < feet.y || !rock(world, wall)) return false;
        boolean from = false, to = false;
        for (var d : ForgeDirection.VALID_DIRECTIONS) {
            var pos = wall.offset(d.offsetX, d.offsetY, d.offsetZ);
            if (world.isAirBlock(pos.x, pos.y, pos.z)) {
                if (!seen.contains(pos) || pending.contains(pos)) return false;
                from = true;
            } else if (d.offsetY == 0 && pending.contains(pos) && ore(world, pos)
                    && !unsafe(world, feet, pos) && !exposed(world, pos)) {
                to = true;
            } else if (!world.getBlock(pos.x, pos.y, pos.z).isNormalCube()) return false;
        }
        return from && to;
    }

    private static boolean hasDrop(World w, BlockPos3 p) {
        var box = net.minecraft.util.AxisAlignedBB.getBoundingBox(p.x, p.y, p.z, p.x + 1, p.y + 1, p.z + 1);
        return !w.getEntitiesWithinAABB(net.minecraft.entity.item.EntityItem.class, box).isEmpty();
    }

    private boolean lowCeiling(World w, BlockPos3 p, BlockPos3 feet) {
        return rock(w, p) && w.isAirBlock(p.x, p.y - 1, p.z)
                && (w.getBlock(p.x, p.y - 2, p.z).isNormalCube()
                || w.isAirBlock(p.x, p.y - 2, p.z) && w.getBlock(p.x, p.y - 3, p.z).isNormalCube())
                && w.getBlock(p.x, p.y + 1, p.z).isNormalCube()
                && w.getTileEntity(p.x, p.y + 1, p.z) == null;
    }

    private BlockPos3 pickupStep(Minecraft mc, BlockPos3 feet, BlockPos3 drop) {
        var world = mc.theWorld;
        java.util.function.Predicate<BlockPos3> clear = p -> !obstructed.contains(p) && rock(world, p)
                && !unsafe(world, feet, p) && world.getBlock(p.x, p.y + 1, p.z) != Blocks.torch;
        java.util.function.Predicate<BlockPos3> reachable = p -> InputOverrideHandler.findReachableBlockHit(mc, p) != null;
        if (drop.y > feet.y + 1 && clear.test(drop.down()) && reachable.test(drop.down())) return drop.down();
        var near = VeinRoute.pickupAccess(feet, drop, p -> world.getBlock(p.x, p.y, p.z).isNormalCube(),
                p -> world.isAirBlock(p.x, p.y, p.z) || world.getBlock(p.x, p.y, p.z) == Blocks.torch, clear, reachable);
        if (near != null) return near;
        return VeinRoute.clearance(feet, drop, p -> lowCeiling(world, p, feet) && clear.test(p) && reachable.test(p));
    }

    private boolean stillValid(World world, BlockPos3 feet) {
        if (unsafe(world, feet, target)) return false;
        if (!headroom) return ore(world, target);
        if (waitingDrop != null) return rock(world, target) && hasDrop(world, waitingDrop);
        return lowCeiling(world, target, feet) || connects(world, target, feet)
                || rock(world, target) && pending.stream().anyMatch(p -> VeinRoute.sideWall(feet, p, target)
                && ore(world, p) && exposed(world, p) && !unsafe(world, feet, p));
    }

    private void expand(World world, BlockPos3 center) {
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
            BlockPos3 at = center.offset(x, y, z);
            if (!seen.contains(at) && start.distSq(at) <= 64 * 64 && ore(world, at)) {
                seen.add(at);
                pending.add(at);
            }
        }
    }

    @Override public Status tick(Minecraft mc) {
        var world = mc.theWorld;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        if (mc.thePlayer.isInWater() || mc.thePlayer.isBurning()
                || mc.thePlayer.capabilities.isCreativeMode) return fail(zhEn("请在安全的生存模式落脚点挖矿", "Mining requires safe footing in survival mode"));
        if (pickup != null) {
            if (pickup.tick(mc) == Status.RUNNING) return Status.RUNNING;
            var blocked = pickup.blockedDrops();
            pickup = null;
            if (finalSweep) stranded = blocked.size();
            if (clearances < (finalSweep ? 8 : 3)) for (var drop : blocked) {
                var open = pickupStep(mc, feet, drop);
                if (open == null) continue;
                clearances++;
                waitingDrop = drop;
                begin(mc, new VeinRoute.Step(open, true));
                return Status.RUNNING;
            }
            dropSource = null;
        }
        if (breaking == null) {
            if (finalSweep) return Status.DONE;
            if (mined >= limit || pending.isEmpty() || quota != null && quota.enough(mc.thePlayer.inventory.mainInventory))
                return finishAt(feet);
            var exposed = pending.stream().filter(p -> !obstructed.contains(p) && ore(world, p)
                    && exposed(world, p) && !unsafe(world, feet, p)).toList();
            var next = VeinRoute.next(feet, exposed,
                    p -> InputOverrideHandler.findReachableBlockHit(mc, p) != null,
                    p -> lowCeiling(world, p, feet) && !unsafe(world, feet, p) && !obstructed.contains(p));
            if (next != null && !next.headroom()) {
                var wall = sideWall(mc, feet, next.pos());
                if (wall != null && InputOverrideHandler.findReachableBlockHit(mc, next.pos()) == null)
                    next = new VeinRoute.Step(wall, true);
            }
            if (next == null && mined > 0) {
                next = VeinRoute.corner(feet, pending, p -> !obstructed.contains(p) && !unsafe(world, feet, p)
                        && connects(world, p, feet) && InputOverrideHandler.findReachableBlockHit(mc, p) != null);
            }
            if (next == null) {
                skipped += pending.size();
                if (mined == 0 && !alternatives.isEmpty()) {
                    pending.clear();
                    start = alternatives.remove();
                    pending.add(start);
                    seen.add(start);
                    target = null;
                    return Status.RUNNING;
                }
                return finishAt(feet);
            }
            begin(mc, next);
        }
        if (!world.blockExists(target.x, target.y, target.z)) return fail(zhEn("目标区块已卸载", "Target chunk unloaded"));
        if (!world.isAirBlock(target.x, target.y, target.z) && !stillValid(world, feet)) return skip(mc);
        if (++ticks > 600) return fail(zhEn("采矿超时 ", "Timed out mining ") + target);
        if (confirmTicks == 0) {
            var status = breaking.tick(mc);
            if (status == Status.FAILED) return breaking.unreachable() ? skip(mc) : fail(breaking.getFailureReason());
            if (status == Status.RUNNING) return Status.RUNNING;
        }
        // 客户端破块动画完成后，服务端仍可能先回传原矿。只等方块同步，期间不再挥镐。
        if (world.isAirBlock(target.x, target.y, target.z)) complete(world);
        else if (++confirmTicks >= CONFIRM_TICKS) {
            if (mined == 0 && !alternatives.isEmpty()) return skip(mc);
            return fail(zhEn("服务器未确认采矿 ", "Mining unconfirmed at ") + target);
        }
        return Status.RUNNING;
    }

    private Status finishAt(BlockPos3 feet) {
        // 补料单还可以拾回上次的掉落物并回家，复查库存后再决定是否换矿点。
        if (mined == 0 && quota == null) return fail(zhEn("没有能安全接近的矿石", "No exposed ore is accessible"));
        finalSweep = true;
        target = null;
        clearances = 0;
        dropSource = feet;
        pickup = CollectDropsAction.atMine(feet, 5);
        return Status.RUNNING;
    }

    private void begin(Minecraft mc, VeinRoute.Step step) {
        target = step.pos();
        headroom = step.headroom();
        breaking = new MineBlockAction(target, false, true).preserveTerrain().requireMatchedTool();
        if (!headroom) {
            World world = mc.theWorld;
            breaking.inArea(new AreaHarvest.Scope(AreaHarvest.Tool.HAMMER, p ->
                    start.distSq(p) <= 64 * 64 && !sealed.contains(p)
                            && !unsafe(world, InputOverrideHandler.getPlayerFeet(mc.thePlayer), p)
                            && (ore(world, p) || rock(world, p)), p -> ore(world, p), limit - mined));
        }
        ticks = confirmTicks = 0;
    }

    private void complete(World world) {
        cleared = breaking.clearedArea(world);
        if (!headroom) {
            dropSource = target;
            clearances = 0;
            for (BlockPos3 p : breaking.targets()) {
                if (!world.isAirBlock(p.x, p.y, p.z)) continue;
                pending.remove(p);
                expand(world, p);
                mined++;
            }
        }
        waitingDrop = null;
        if (dropSource != null) pickup = CollectDropsAction.atMine(dropSource, finalSweep ? 5 : 2);
        obstructed.clear();
        breaking = null;
    }

    private Status skip(Minecraft mc) {
        if (breaking != null) breaking.cancel(mc);
        obstructed.add(target);
        waitingDrop = null;
        dropSource = null;
        breaking = null;
        return Status.RUNNING;
    }

    @Override public WorkSupplies supplies() { return WorkSupplies.MINING; }
    @Override public BlockPos3 focus() { return target == null ? start : target; }
    @Override public boolean betweenSteps() { return breaking == null && pickup == null; }

    @Override public void pause(Minecraft mc) {
        if (quota != null) quota.enough(mc.thePlayer.inventory.mainInventory);
        if (pickup != null) {
            pickup.cancel(mc);
            pickup = CollectDropsAction.atMine(dropSource, finalSweep ? 5 : 2);
        }
        if (breaking != null && confirmTicks == 0) {
            breaking.cancel(mc);
            if (mc.theWorld.blockExists(target.x, target.y, target.z)
                    && mc.theWorld.isAirBlock(target.x, target.y, target.z)) complete(mc.theWorld);
            else if (waitingDrop != null) {
                waitingDrop = null;
                pickup = CollectDropsAction.atMine(dropSource, finalSweep ? 5 : 2);
            }
            breaking = null;
        }
        NavigationEngine.get().cancel();
    }

    @Override public void cancel(Minecraft mc) {
        if (breaking != null) breaking.cancel(mc);
        if (pickup != null) pickup.cancel(mc);
        NavigationEngine.get().cancel();
    }
    @Override public String getStatusText() {
        return zhEn("已采矿 ", "Mined ") + mined + zhEn(" 块，跳过 ", " blocks, skipped ") + skipped
                + (stranded == 0 ? "" : zhEn("，未能拾取的地点 ", ", uncollected locations ") + stranded);
    }
    @Override public String getFailureReason() { return problem; }
    private Status fail(String reason) { problem = reason; return Status.FAILED; }
}
