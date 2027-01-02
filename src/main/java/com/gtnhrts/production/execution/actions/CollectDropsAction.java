package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.client.RtsI18n;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goal;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.api.Rotation;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.AxisAlignedBB;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiPredicate;

/** 追到掉落物的实际拾取范围，重新检查邻近掉落物。绝不为拾取挖墙、跳坑或下水。 */
public final class CollectDropsAction implements IExecutionStep {
    private final AxisAlignedBB bounds;
    private final boolean mine;
    private final Set<Integer> ignored = new HashSet<>();
    private final BiPredicate<EntityItem,BlockPos3> onPath;
    private BlockPos3 walking, lastFeet;
    private int elapsed, emptyTicks, pickupWait, centering;
    private final ArrayList<EntityItem> blocked = new ArrayList<>();
    private EntityItem approaching;

    public CollectDropsAction(BlockPos3 source, int radius) {
        this(source, radius, false);
    }

    public static CollectDropsAction atMine(BlockPos3 source, int radius) {
        return new CollectDropsAction(source, radius, true);
    }

    public static CollectDropsAction onPath(AxisAlignedBB bounds, BiPredicate<EntityItem,BlockPos3> filter) {
        return new CollectDropsAction(bounds, true, filter);
    }

    private CollectDropsAction(BlockPos3 source, int radius, boolean mine) {
        this(AxisAlignedBB.getBoundingBox(source.x - radius, source.y - (mine ? 4 : 1.5), source.z - radius,
                source.x + radius + 1, source.y + (mine ? 4.5 : 2.5), source.z + radius + 1), mine, null);
    }

    private CollectDropsAction(AxisAlignedBB bounds, boolean mine, BiPredicate<EntityItem,BlockPos3> onPath) {
        this.bounds = bounds;
        this.mine = mine;
        this.onPath = onPath;
    }

    public java.util.List<BlockPos3> blockedDrops() {
        return blocked.stream().filter(drop -> !drop.isDead && !drop.isInWater() && !drop.isBurning())
                .map(CollectDropsAction::position).distinct().toList();
    }

    private static BlockPos3 position(EntityItem drop) {
        return new BlockPos3((int) Math.floor(drop.posX), (int) Math.floor(drop.posY), (int) Math.floor(drop.posZ));
    }

    @Override public Status tick(Minecraft mc) {
        var player = mc.thePlayer;
        var engine = NavigationEngine.get();
        var feet = InputOverrideHandler.getPlayerFeet(player);
        if (centering > 0) engine.input().stopAll(mc);
        // 长巷允许一直走。某一处走不通时跳过那一堆，继续找其余掉落物。
        if (onPath != null) {
            if (!feet.equals(lastFeet)) {
                lastFeet = feet;
                elapsed = 0;
            } else if (elapsed >= 30 && approaching != null) {
                ignored.add(approaching.getEntityId());
                cancel(mc);
                elapsed = 0;
            }
        }
        if ((++elapsed > 120 && onPath == null) || ProductionInventory.freeSlots(mc) == 0) {
            if (mine && approaching != null && elapsed > 120) blocked.add(approaching);
            cancel(mc);
            return Status.DONE;
        }
        EntityItem closest = null;
        double best = Double.MAX_VALUE;
        for (Object obj : mc.theWorld.getEntitiesWithinAABB(EntityItem.class, bounds)) {
            var drop = (EntityItem) obj;
            if (drop.isDead || onPath != null && !onPath.test(drop,position(drop))
                    || ignored.contains(drop.getEntityId()) || drop.delayBeforeCanPickup > 40
                    || drop.posY < feet.y - (mine ? 1 : 3) || drop.posY > feet.y + (mine ? 4.5 : 2.5)
                    || drop.isInWater() || drop.isBurning()) continue;
            var owner = drop.func_145798_i();
            if (owner != null && !owner.equals(player.getCommandSenderName())) continue;
            double distance = drop.getDistanceSqToEntity(player);
            if (distance < best) { best = distance; closest = drop; }
        }
        if (closest == null) {
            if (walking != null) cancel(mc);
            if (onPath != null) return Status.DONE;
            if (elapsed >= 10 && ++emptyTicks >= 4) return Status.DONE;
            return Status.RUNNING;
        }
        emptyTicks = 0;
        if (player.boundingBox.expand(1, .5, 1).intersectsWith(closest.boundingBox)) {
            if (walking != null) cancel(mc);
            centering = 0;
            if (++pickupWait >= (onPath == null ? 28 : 12)) {
                ignored.add(closest.getEntityId());
                pickupWait = 0;
            }
            return Status.RUNNING;
        }
        pickupWait = 0;
        var at = position(closest);
        var reach = player.boundingBox.expand(1, .5, 1);
        // 寻路到达格子边缘时，实际碰撞箱可能还差半格才能拾取。
        double centerX = feet.x + .5 - player.posX, centerZ = feet.z + .5 - player.posZ;
        if (!engine.isBusy() && player.onGround && centering < 16 && centerX * centerX + centerZ * centerZ > .005
                && reach.getOffsetBoundingBox(centerX, 0, centerZ).intersectsWith(closest.boundingBox)
                && InputOverrideHandler.isStandableTile(mc.theWorld, feet.x, feet.y, feet.z)) {
            engine.input().clearAllKeys();
            engine.input().setLookTarget(new Rotation((float) Math.toDegrees(Math.atan2(-centerX, centerZ)), 45), false);
            engine.input().setInput(InputOverrideHandler.Input.SNEAK, true);
            engine.input().setInput(InputOverrideHandler.Input.MOVE_FORWARD, true);
            centering++;
            return Status.RUNNING;
        }
        centering = 0;
        if (!at.equals(walking)) {
            if (mc.theWorld.getBlock(at.x, at.y, at.z).getMaterial().isLiquid()
                    || !mc.theWorld.getBlock(at.x, at.y - 1, at.z).getMaterial().blocksMovement()) {
                if (elapsed > (onPath == null ? 20 : 6)) ignored.add(closest.getEntityId());
                return Status.RUNNING;
            }
            // 低顶或台阶上方的掉落物也可从旁边拾取。使用玩家实际碰撞箱计算拾取范围。
            var goals = new ArrayList<Goal>();
            for (int dy = 0; dy >= -2; dy--) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var stand = at.offset(dx, dy, dz);
                if (stand.y < feet.y - (mine ? 1 : 3) || stand.equals(feet)
                        || !InputOverrideHandler.isStandableTile(mc.theWorld, stand.x, stand.y, stand.z)) continue;
                if (reach.getOffsetBoundingBox(stand.x + .5 - player.posX, stand.y - player.boundingBox.minY,
                        stand.z + .5 - player.posZ).intersectsWith(closest.boundingBox)) goals.add(Goals.block(stand));
            }
            if (goals.isEmpty()) {
                if (mine) blocked.add(closest);
                ignored.add(closest.getEntityId());
                cancel(mc);
                return Status.RUNNING;
            }
            walking = at;
            approaching = closest;
            engine.setGoalAndPath(Goals.composite(goals), false, false, false);
        } else if (!engine.isBusy()) {
            if (mine) blocked.add(closest);
            ignored.add(closest.getEntityId());
            cancel(mc);
        }
        return Status.RUNNING;
    }

    @Override public String getStatusText() { return RtsI18n.zhEn("拾取掉落物", "Collecting drops"); }
    @Override public void cancel(Minecraft mc) {
        NavigationEngine.get().cancel();
        walking = null;
        approaching = null;
    }
}
