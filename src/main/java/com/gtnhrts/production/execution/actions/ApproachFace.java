package com.gtnhrts.production.execution.actions;

import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

/** 在原目标的可见面停下，寻路不拆块、不搭桥。 */
public final class ApproachFace implements IExecutionStep {
    private final BlockPos3 pos;
    private final ForgeDirection side;
    private final Block block;
    private final int meta;
    private final TileEntity tile;
    private boolean walking;
    private int ticks;
    private InputOverrideHandler.AimHit aim;
    private String failure="";

    public ApproachFace(Minecraft mc, BlockPos3 pos, ForgeDirection side) {
        this.pos=pos;
        this.side=side;
        block=mc.theWorld.getBlock(pos.x,pos.y,pos.z);
        meta=mc.theWorld.getBlockMetadata(pos.x,pos.y,pos.z);
        tile=mc.theWorld.getTileEntity(pos.x,pos.y,pos.z);
    }

    public boolean unchanged(Minecraft mc) {
        var world=mc.theWorld;
        return world.blockExists(pos.x,pos.y,pos.z) && world.getBlock(pos.x,pos.y,pos.z)==block
                && world.getBlockMetadata(pos.x,pos.y,pos.z)==meta && world.getTileEntity(pos.x,pos.y,pos.z)==tile;
    }

    @Override public Status tick(Minecraft mc) {
        if (!unchanged(mc)) return fail("目标已变化");
        var nav=NavigationEngine.get();
        aim=InputOverrideHandler.findReachableBlockSideHit(mc,pos,side,false);
        if (aim!=null) {
            cancel(mc);
            nav.input().faceInteraction(mc.thePlayer,aim.rotation);
            InputOverrideHandler.syncPlayerPosAndLookPacket(mc,aim.rotation);
            return Status.DONE;
        }
        if (++ticks>600 || walking && !nav.isBusy()) return fail("无法靠近指定面");
        if (!walking) {
            var stand=InputOverrideHandler.findBestLineOfSightStandPosForSide(mc,pos,side,false,false);
            if (stand==null) return fail("找不到无遮挡的站位");
            nav.setGoalAndPath(Goals.block(stand),false,false,false);
            walking=true;
        }
        return Status.RUNNING;
    }

    public InputOverrideHandler.AimHit aim() { return aim; }
    private Status fail(String message) { failure=message; return Status.FAILED; }
    @Override public String getFailureReason() { return failure; }
    @Override public void cancel(Minecraft mc) { if (walking) NavigationEngine.get().cancel(); walking=false; }
    @Override public String getStatusText() {
        return aim==null?"靠近 "+pos:"已瞄准 "+pos+" "+ForgeDirection.getOrientation(aim.hit.sideHit);
    }
}
