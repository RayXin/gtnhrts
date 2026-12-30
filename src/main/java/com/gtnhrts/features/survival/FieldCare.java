package com.gtnhrts.features.survival;

import com.gtnhrts.features.mining.automation.MineProtection;
import com.gtnhrts.features.mining.automation.ObservedVeinAction;
import com.gtnhrts.features.mining.automation.OreMiningController;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.GtnhToolMatcher;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.monster.EntityPigZombie;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.EntityLivingBase;

/** 普通采集和 OreSim 共用同一套补给、照明及撤离逻辑。 */
public final class FieldCare {
    private IExecutionStep active;
    private int nextInspection;
    private BlockPos3 inspectedFeet, inspectedFocus;
    private boolean inspectedAir, daylight;
    private final java.util.LinkedHashSet<BlockPos3> trail = new java.util.LinkedHashSet<>();
    private Object session;

    public boolean busy() { return active != null; }
    public boolean travelling() { return active instanceof SupplyTrip; }
    public boolean retreatIfUnprotected(Minecraft mc) {
        if (!(active instanceof MineProtection)) return false;
        active.cancel(mc);
        active = SupplyTrip.retreat(mc, active.getFailureReason());
        return true;
    }
    public void chat(String message) { if (active instanceof SupplyTrip trip) trip.onMessage(message); }

    public IExecutionStep required(Minecraft mc, FieldAction work, OreMiningController miner) {
        if (active instanceof SupplyTrip) return active;
        Object task = work != null ? work : miner.isActive() ? miner : null;
        if (session != task) {
            session = task;
            trail.clear();
            inspectedFeet = null;
            nextInspection = 0;
        }
        if (task == null || work != null && !work.canPause()) return null;
        var p = mc.thePlayer;
        if (p.isDead || !p.onGround || p.capabilities.isCreativeMode || p.isInWater()) {
            if (active != null) cancel(mc);
            return null;
        }
        var type = work == null ? WorkSupplies.MINING : work.supplies();
        if (type == WorkSupplies.MINING && trail.add(InputOverrideHandler.getPlayerFeet(p))) {
            if (trail.size() > 128) trail.remove(trail.iterator().next());
            nextInspection = 0;
        }
        var focus = work == null ? miner.getMiningTarget() : work.focus();
        boolean evacuate = emergency(mc);
        if (active != null) {
            if (!evacuate) return active;
            active.cancel(mc);
        }
        var block = (type == WorkSupplies.MINING || type == WorkSupplies.EARTHWORK) && focus != null
                && mc.theWorld.blockExists(focus.x, focus.y, focus.z)
                ? GtnhToolMatcher.inspectBlockRequirement(mc.theWorld, focus) : null;
        var required = work == null ? WorkSupplies.veinTool(block, p.inventory.mainInventory)
                : type.requiredTool(work.toolId(), block, p.inventory.mainInventory);
        if (evacuate || type.missing(p.inventory.mainInventory, p.getFoodStats().getFoodLevel(), required) != null) {
            active = new SupplyTrip(mc, type, required, evacuate);
        } else if (type == WorkSupplies.MINING && --nextInspection <= 0) {
            nextInspection = 3;
            var next = NavigationEngine.get().getNextWaypoint();
            if (next == null) next = focus;
            // 刚打出的 3×3 工作面仍要进入拾取掉落物，不能把自己挖开的通道当成天然洞口封住。
            boolean opened = work instanceof ObservedVeinAction vein ? trail.addAll(vein.clearedArea(mc.theWorld))
                    : work == null && trail.addAll(miner.clearedArea(mc.theWorld));
            while (trail.size() > 128) trail.remove(trail.iterator().next());
            var feet = InputOverrideHandler.getPlayerFeet(p);
            boolean air = focus != null && mc.theWorld.isAirBlock(focus.x, focus.y, focus.z);
            boolean day = mc.theWorld.isDaytime();
            if (!opened && feet.equals(inspectedFeet) && java.util.Objects.equals(focus, inspectedFocus)
                    && inspectedAir == air && day == daylight) return null;
            inspectedFeet = feet;
            inspectedFocus = focus;
            inspectedAir = air;
            daylight = day;
            var protection = MineProtection.inspect(mc, next, focus, trail);
            if (protection != null && work instanceof ObservedVeinAction vein) vein.preserve(protection);
            if (protection != null && work == null) miner.preserve(protection);
            active = protection;
            if (protection != null && protection.blocksNeeded() > WorkSupplies.blocks(p.inventory.mainInventory))
                active = SupplyTrip.restockBlocks(mc, required, protection.blocksNeeded());
        }
        if (active != null) {
            if (work != null) work.pause(mc);
            else miner.pauseForSupplies(mc);
        }
        return active;
    }

    public static boolean emergency(Minecraft mc) {
        return mc.thePlayer.getHealth() <= 6 || hostile(mc) != null;
    }

    static EntityLivingBase hostile(Minecraft mc) {
        var player = mc.thePlayer;
        EntityLivingBase closest = null;
        double distance = 144;
        for (Object candidate : mc.theWorld.getEntitiesWithinAABBExcludingEntity(player, player.boundingBox.expand(12, 6, 12))) {
            if (!(candidate instanceof IMob) || !(candidate instanceof EntityLivingBase mob)
                    || !mob.isEntityAlive() || player.getDistanceSqToEntity(mob) > distance || !player.canEntityBeSeen(mob)) continue;
            if (mob instanceof EntityPigZombie pig && pig.getEntityToAttack() != player
                    || mob instanceof EntityEnderman ender && !ender.isScreaming()) continue;
            distance = player.getDistanceSqToEntity(mob);
            closest = mob;
        }
        return closest;
    }

    public void finish() {
        inspectedFeet = null;
        active = null;
        nextInspection = 0;
    }

    public void cancel(Minecraft mc) {
        if (active != null) active.cancel(mc);
        session = null;
        trail.clear();
        finish();
    }
}
