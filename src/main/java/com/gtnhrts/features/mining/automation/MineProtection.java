package com.gtnhrts.features.mining.automation;

import com.gtnhrts.features.survival.WorkSupplies;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.interaction.window.HeadlessContainerHelper;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFalling;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.world.SpawnerAnimals;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 在原地照明或封洞。背包可能同时拾取同种方块，直接看落点是否已封住。 */
public final class MineProtection implements IExecutionStep {
    private static final ForgeDirection[] FACES = {ForgeDirection.UP, ForgeDirection.NORTH, ForgeDirection.SOUTH,
            ForgeDirection.EAST, ForgeDirection.WEST, ForgeDirection.DOWN};
    private final boolean lighting;
    private final Deque<BlockPos3> cells;
    private final int dimension, original;
    private Block expected;
    private int wait, slot, unsupported;
    private String problem = "";
    private BlockPos3 sealed;
    BlockPos3 lastSealed() { return sealed; }
    BlockPos3 unsupportedSite() {
        return expected == null && unsupported > 0 && unsupported >= cells.size() ? cells.peek() : null;
    }
    boolean lighting() { return lighting; }

    private record Tunnel(World world, Set<BlockPos3> trail, net.minecraft.util.AxisAlignedBB player) implements TunnelSafety.Terrain {
        public boolean passage(BlockPos3 p) {
            return trail.contains(p) || trail.contains(p.up()) || trail.contains(p.down())
                    || player.intersectsWith(net.minecraft.util.AxisAlignedBB.getBoundingBox(
                    p.x, p.y, p.z, p.x + 1, p.y + 2, p.z + 1));
        }
        public boolean air(BlockPos3 p) {
            return world.blockExists(p.x, p.y, p.z) && world.isAirBlock(p.x, p.y, p.z);
        }
        public boolean solid(BlockPos3 p) {
            return world.blockExists(p.x, p.y, p.z) && world.getBlock(p.x, p.y, p.z).isNormalCube();
        }
    }

    private MineProtection(Minecraft mc, boolean lighting, List<BlockPos3> cells) {
        this.lighting = lighting;
        this.cells = new ArrayDeque<>(cells);
        dimension = mc.thePlayer.dimension;
        original = mc.thePlayer.inventory.currentItem;
    }

    static MineProtection seal(Minecraft mc, List<BlockPos3> cells) {
        return new MineProtection(mc,false,cells);
    }

    static MineProtection light(Minecraft mc, BlockPos3 pos) {
        return new MineProtection(mc,true,List.of(pos));
    }

    public int blocksNeeded() { return lighting ? 0 : cells.size(); }
    public void protectSeal(Set<BlockPos3> reserved) {
        if (!lighting) reserved.addAll(cells);
    }

    public static boolean supportsLoad(World world, BlockPos3 pos) {
        return world.getBlock(pos.x, pos.y + 1, pos.z) instanceof BlockFalling
                || world.getTileEntity(pos.x, pos.y + 1, pos.z) != null;
    }

    public static boolean liquidRisk(World world, BlockPos3 pos) {
        for (var d : ForgeDirection.VALID_DIRECTIONS) {
            BlockPos3 at = pos.offset(d.offsetX, d.offsetY, d.offsetZ);
            if (!world.blockExists(at.x, at.y, at.z)
                    || world.getBlock(at.x, at.y, at.z).getMaterial().isLiquid()) return true;
        }
        return false;
    }

    /** 传送读秒时被击退会中断。狭窄巷道先挡住头部，再封下半格。 */
    public static MineProtection barricade(Minecraft mc, net.minecraft.entity.EntityLivingBase mob) {
        var p = mc.thePlayer;
        var feet = InputOverrideHandler.getPlayerFeet(p);
        double dx = mob.posX - p.posX, dz = mob.posZ - p.posZ;
        int x = Math.abs(dx) >= Math.abs(dz) ? (int) Math.signum(dx) : 0;
        int z = x == 0 ? (int) Math.signum(dz) : 0;
        var wall = new Tunnel(mc.theWorld, Set.of(), p.boundingBox);
        var at = feet.offset(x, 0, z);
        if (!wall.solid(at.down()) || !wall.solid(at.up(2)) || !wall.air(at.up())
                || !wall.solid(at.offset(-z, 1, x)) || !wall.solid(at.offset(z, 1, -x))
                || !mc.theWorld.checkNoEntityCollision(net.minecraft.util.AxisAlignedBB.getBoundingBox(
                        at.x, at.y, at.z, at.x + 1, at.y + 2, at.z + 1))) return null;
        return new MineProtection(mc, false, wall.air(at) ? List.of(at.up(), at) : List.of(at.up()));
    }

    record Floor(World world, Block stoneTorch) implements MineLighting.Floor {
        public boolean clear(BlockPos3 p) {
            if (!world.blockExists(p.x, p.y, p.z)) return false;
            Block b = world.getBlock(p.x, p.y, p.z);
            return b == Blocks.torch || b == stoneTorch || world.isAirBlock(p.x, p.y, p.z);
        }

        public boolean support(BlockPos3 p) {
            return world.blockExists(p.x, p.y, p.z) && World.doesBlockHaveSolidTopSurface(world, p.x, p.y, p.z);
        }

        public int light(BlockPos3 p) {
            return world.getSavedLightValue(EnumSkyBlock.Block, p.x, p.y, p.z);
        }

        public boolean spawnable(BlockPos3 p) {
            return SpawnerAnimals.canCreatureTypeSpawnAtLocation(EnumCreatureType.monster, world, p.x, p.y, p.z);
        }
    }

    public static MineProtection inspect(Minecraft mc, BlockPos3 target, BlockPos3 ore, Set<BlockPos3> trail) {
        var player = mc.thePlayer;
        var world = mc.theWorld;
        if (!player.onGround || player.isInWater() || player.capabilities.isFlying) return null;
        var feet = InputOverrideHandler.getPlayerFeet(player);
        var tunnel = new Tunnel(world, trail, player.boundingBox);
        var floor = new Floor(world, Block.getBlockFromName("TConstruct:decoration.stonetorch"));
        if (!floor.support(feet.down()) || !floor.clear(feet)) return null;
        var breach = TunnelSafety.breach(tunnel, feet, target);
        if (!breach.isEmpty()) return new MineProtection(mc, false, breach);
        int sun = world.provider.hasNoSky ? 0 : world.getSavedLightValue(EnumSkyBlock.Sky, feet.x, feet.y, feet.z)
                - world.skylightSubtracted;
        if (!TunnelSafety.needsTorch(feet, ore, sun)) return null;
        var site = MineLighting.choose(floor, feet, at -> !at.equals(target) && !at.equals(ore)
                && tunnel.air(at) && tunnel.solid(at.down()) && world.getTileEntity(at.x, at.y - 1, at.z) == null
                && StorageAccessConfig.get().allowsFieldChange(at)
                && InputOverrideHandler.findReachableBlockSideHit(mc, at.down(), ForgeDirection.UP, false) != null);
        return site == null ? null : new MineProtection(mc, true, List.of(site));
    }

    @Override public Status tick(Minecraft mc) {
        sealed = null;
        var player = mc.thePlayer;
        var inv = player.inventory;
        var world = mc.theWorld;
        var input = NavigationEngine.get().input();
        input.stopAll(mc);
        if (dimension != player.dimension || !player.onGround || cells.isEmpty()) {
            return fail(zhEn("没有安全的放置位置", "No safe placement available"));
        }
        var pos = cells.peek();
        var block = world.getBlock(pos.x,pos.y,pos.z);
        if ((expected != null && block == expected) || (!lighting && block.isNormalCube())) {
            expected = null;
            unsupported = 0;
            if (!lighting) sealed = pos;
            cells.remove();
            if (!cells.isEmpty()) return Status.RUNNING;
            cancel(mc);
            return Status.DONE;
        }
        if (expected != null) {
            if (++wait < 4) return Status.RUNNING;
            expected = null;
            if (++unsupported >= cells.size()) return fail(zhEn("无法放置，请检查落点 ", "Check placement at ") + pos);
            cells.addLast(cells.removeFirst());
            return Status.RUNNING;
        }
        if (!world.isAirBlock(pos.x, pos.y, pos.z) || !StorageAccessConfig.get().allowsFieldChange(pos)) {
            if (lighting) unsupported = 1;
            return fail(zhEn("洞口已变化或受保护 ", "Passage changed or protected at ") + pos);
        }
        slot = WorkSupplies.find(inv.mainInventory, lighting ? WorkSupplies::torch : WorkSupplies::filler);
        if (slot < 0) return fail(lighting ? zhEn("火把已用完", "Out of torches")
                : zhEn("缺少封洞方块", "Out of sealing blocks"));
        if (slot >= 9) {
            if (!HeadlessContainerHelper.swapMainInventoryToHotbar(mc, slot, 8))
                return fail(zhEn("切换物品失败", "Could not equip supplies"));
            return Status.RUNNING;
        }
        inv.currentItem = slot;
        mc.playerController.updateController();
        var held = inv.getCurrentItem();
        Block placing = ((ItemBlock) held.getItem()).field_150939_a;
        for (var face : FACES) {
            var support = pos.offset(-face.offsetX, -face.offsetY, -face.offsetZ);
            if (!world.getBlock(support.x, support.y, support.z).isNormalCube()
                    || world.getTileEntity(support.x, support.y, support.z) != null
                    || !placing.canPlaceBlockOnSide(world, pos.x, pos.y, pos.z, face.ordinal())) continue;
            var hit = InputOverrideHandler.findReachableBlockSideHit(mc, support, face, false);
            if (hit == null) continue;
            if (!input.rightClickBlockNow(mc, hit)) continue;
            expected = placing;
            wait = 0;
            return Status.RUNNING;
        }
        if (++unsupported < cells.size()) {
            // 坑口下方没有支撑时，先从洞顶或侧墙补起。
            cells.addLast(cells.removeFirst());
            return Status.RUNNING;
        }
        return fail(zhEn("无法安全放置，请检查支撑面 ", "Cannot place safely. Check support at ") + pos);
    }

    private Status fail(String reason) { problem = reason; return Status.FAILED; }
    @Override public String getStatusText() { return lighting ? zhEn("插火把", "Placing torch") : zhEn("封闭洞口", "Sealing cave"); }
    @Override public String getFailureReason() { return problem; }
    @Override public void cancel(Minecraft mc) {
        if (mc != null && mc.thePlayer != null && mc.playerController != null && mc.thePlayer.inventory.currentItem == slot) {
            mc.thePlayer.inventory.currentItem = original;
            mc.playerController.updateController();
        }
    }
}
