package com.gtnhrts.production.execution.actions;

import com.gtnhrts.features.survival.WorkSupplies;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.recipe.InGameRecipeSource.WaterContainer;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** Ender IO 2×2 蓄水库。再生槽满后才向独立的取水槽产水。 */
public final class ReservoirStartAction implements IExecutionStep {
    private final BlockPos3 origin;
    private final TileEntity controller;
    private int previous, empty, full, elapsed, waiting;
    private boolean walking, started;
    private String error = "";

    public ReservoirStartAction(Minecraft mc, BlockPos3 origin) {
        this.origin = origin;
        controller = controller(mc, origin);
    }

    public static boolean matches(Minecraft mc, BlockPos3 pos) {
        var block = mc.theWorld.getBlock(pos.x, pos.y, pos.z);
        return "EnderIO:blockReservoir".equals(Block.blockRegistry.getNameForObject(block));
    }

    private static TileEntity controller(Minecraft mc, BlockPos3 origin) {
        var access = StorageAccessConfig.get();
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++) {
            var p = origin.offset(x, 0, z);
            if (!matches(mc, p) || !access.canPutDirectly(p) || !access.isStationPermitted(p, feet)) return null;
        }
        return mc.theWorld.getTileEntity(origin.x + 1, origin.y, origin.z + 1);
    }

    private static int amount(NBTTagCompound data, String key) {
        var tank = data.getCompoundTag(key);
        return "water".equals(tank.getString("FluidName")) ? tank.getInteger("Amount") : -1;
    }

    static int buckets(int millibuckets) {
        return millibuckets == 0 ? 2 : millibuckets == 1000 ? 1 : millibuckets == 2000 ? 0 : -1;
    }

    public int required(Minecraft mc) {
        if (controller == null || controller != controller(mc, origin)) return -1;
        var sync = new NBTTagCompound();
        controller.writeToNBT(sync);
        return buckets(amount(sync, "regenTank"));
    }

    @Override public Status tick(Minecraft mc) {
        if (++elapsed > 600) return fail(zhEn("蓄水库未确认产水", "No confirmed reservoir output"));
        int remaining = required(mc);
        if (remaining < 0) return fail(zhEn("蓄水库结构或权限已改变", "Reservoir or access changed"));
        var bucket = WaterContainer.BUCKET;
        if (waiting > 0) {
            if (previous != remaining + 1 || ProductionInventory.countSolidIncludingCursor(mc, bucket.empty) != empty + 1
                    || ProductionInventory.countSolidIncludingCursor(mc, bucket.filled) != full - 1) {
                if (++waiting > 100) return fail(zhEn("未确认注水和空桶，已停止", "Fill and empty bucket unconfirmed"));
                return Status.RUNNING;
            }
            waiting = 0;
        }
        if (remaining == 0) {
            var sync = new NBTTagCompound();
            controller.writeToNBT(sync);
            started = amount(sync, "tank") >= 1000;
            return started ? Status.DONE : Status.RUNNING;
        }
        var engine = NavigationEngine.get();
        var aim = InputOverrideHandler.findReachableBlockHit(mc, origin);
        if (aim == null) {
            if (walking && engine.isBusy()) return Status.RUNNING;
            var stand = InputOverrideHandler.findBestLineOfSightStandPos(mc, origin, true);
            if (walking || stand == null) return fail(zhEn("无法接近蓄水库", "Cannot reach reservoir"));
            engine.setGoalAndPath(Goals.block(stand), false, false, false);
            walking = true;
            return Status.RUNNING;
        }
        if (walking) {
            engine.cancel();
            walking = false;
        }
        var inv = mc.thePlayer.inventory;
        int slot = WorkSupplies.find(inv.mainInventory, s -> ItemKeyAdapter.stackMatches(s, bucket.filled));
        if (slot < 0 || inv.getItemStack() != null) return fail(zhEn("请检查水桶或光标", "Check water buckets and cursor"));
        if (slot >= 9) {
            if (!HeadlessContainerHelper.swapMainInventoryToHotbar(mc, slot, 8))
                return fail(zhEn("无法切换水桶", "Cannot select water bucket"));
            return Status.RUNNING;
        }
        inv.currentItem = slot;
        mc.playerController.updateController();
        previous = remaining;
        empty = ProductionInventory.countSolidIncludingCursor(mc, bucket.empty);
        full = ProductionInventory.countSolidIncludingCursor(mc, bucket.filled);
        engine.input().faceInteraction(mc.thePlayer, aim.rotation);
        HeadlessContainerHelper.markAutoNonGuiInteraction(800L);
        WaterFillAction.useReservoir(mc, origin, aim.hit.sideHit, inv.getCurrentItem(), aim.hit.hitVec);
        waiting = 1;
        return Status.RUNNING;
    }

    private Status fail(String why) { error = why; return Status.FAILED; }
    @Override public String getFailureReason() { return error; }
    @Override public String getStatusText() {
        return started ? zhEn("蓄水库已产水", "Reservoir producing water") : zhEn("启动蓄水库 ", "Starting reservoir ") + origin;
    }
    @Override public void cancel(Minecraft mc) { if (walking) NavigationEngine.get().cancel(); }
}
