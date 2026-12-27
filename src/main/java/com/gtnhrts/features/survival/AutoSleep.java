package com.gtnhrts.features.survival;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.client.AutoInputGuard;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goal;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.PriorityQueue;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 只在主世界空闲时使用附近的空床，走不到时再试下一张。 */
public final class AutoSleep implements IExecutionStep {
    private final ArrayDeque<BlockPos3> beds = new ArrayDeque<>();
    private Goal goal;
    private int walked, waiting;

    private static boolean night(Minecraft mc) {
        var p = mc.thePlayer;
        long time = Math.floorMod(mc.theWorld.getWorldTime(), 24000L);
        return RtsConfig.autoSleep && p.dimension == 0 && mc.theWorld.provider.canRespawnHere()
                && time >= 12542 && time < 23460 && !p.isDead && !p.isPlayerSleeping()
                && !p.isRiding() && !p.capabilities.isFlying && mc.currentScreen == null
                && p.openContainer == p.inventoryContainer && p.inventory.getItemStack() == null
                && !AutoInputGuard.movementKeysDown(mc) && !FieldCare.emergency(mc);
    }

    private static boolean free(Minecraft mc, BlockPos3 at) {
        var w = mc.theWorld;
        if (!w.blockExists(at.x, at.y, at.z) || w.getBlock(at.x, at.y, at.z) != Blocks.bed) return false;
        int meta = w.getBlockMetadata(at.x, at.y, at.z);
        return (meta & 12) == 8 && StorageAccessConfig.get().allowsFieldChange(at);
    }

    public static AutoSleep nearby(Minecraft mc) {
        if (mc.thePlayer.ticksExisted % 100 != 0 || !night(mc) || !mc.thePlayer.onGround
                || NavigationEngine.get().isBusy()) return null;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var sorted = new PriorityQueue<BlockPos3>(Comparator.comparingDouble(feet::distSq));
        for (int x = -16; x <= 16; x++) for (int z = -16; z <= 16; z++) for (int y = -4; y <= 4; y++) {
            var at = feet.offset(x, y, z);
            if (free(mc, at)) sorted.add(at);
        }
        if (sorted.isEmpty()) return null;
        var action = new AutoSleep();
        while (!sorted.isEmpty()) action.beds.add(sorted.remove());
        return action;
    }

    @Override public Status tick(Minecraft mc) {
        if (!night(mc)) {
            cancel(mc);
            return Status.DONE;
        }
        var engine = NavigationEngine.get();
        if (waiting > 0 && --waiting > 0) return Status.RUNNING;
        if (beds.isEmpty()) return Status.DONE;
        var at = beds.peek();
        if (free(mc, at)) {
            var hit = InputOverrideHandler.findReachableBlockHit(mc, at);
            if (hit != null && InputOverrideHandler.getPlayerFeet(mc.thePlayer).distSq(at) <= 4) {
                cancel(mc);
                beds.remove();
                if (InputOverrideHandler.rightClickBlockWithSneak(mc, mc.thePlayer.getHeldItem(), hit, false))
                    waiting = 40;
                return Status.RUNNING;
            }
            if (goal == null) {
                goal = Goals.near(at, 1);
                engine.setGoalAndPath(goal, false, false, false);
                walked = 0;
                return Status.RUNNING;
            }
            if (engine.ownsGoal(goal) && engine.isBusy() && ++walked <= 300) return Status.RUNNING;
        }
        cancel(mc);
        beds.remove();
        return Status.RUNNING;
    }

    @Override public void cancel(Minecraft mc) {
        if (NavigationEngine.get().ownsGoal(goal)) NavigationEngine.get().cancel();
        goal = null;
    }

    @Override public String getStatusText() {
        return waiting > 0 ? zhEn("等待入睡", "Waiting for sleep") : zhEn("寻找空床", "Looking for a free bed");
    }
}
